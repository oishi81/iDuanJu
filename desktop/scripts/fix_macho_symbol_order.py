#!/usr/bin/env python3
"""Sort the external defined symbols of gen_snapshot's Mach-O AOT snapshot.

Flutter 3.44+ 的 macOS/iOS AOT 快照改由 gen_snapshot 直接写 Mach-O
(--snapshot_kind=app-aot-macho-dylib)，它不生成 exports trie，并且把
LC_DYSYMTAB 里的 4 个外部符号按「地址顺序」排列：

    _kDartVmSnapshotInstructions
    _kDartIsolateSnapshotInstructions
    _kDartVmSnapshotData
    _kDartIsolateSnapshotData

macOS 12 之前的 dyld（dyld-733 / dyld-832 等，即 Catalina、Big Sur）只认
LC_DYLD_INFO 的 export trie，不认识 macOS 12 才有的 LC_DYLD_EXPORTS_TRIE；
没有可用的 export trie 时走 classic loader，dlsym 对外部符号表做**二分查找**
（它把「没有 TOC 的 dylib」当成可执行文件处理），而二分查找要求这张表按名字
排序。按上面的顺序，
_kDartIsolateSnapshotData 查不到 → 引擎报
"Isolate snapshot invalid" → 随后空指针崩溃（KERN_INVALID_ADDRESS 0x6b8）。

本脚本把这 4 个 nlist_64 条目原地按名字排序，不改文件大小 / 段偏移 /
字符串表 / LC_UUID，因此 dSYM 仍然匹配。修改后必须重新签名。

安全的理由（脚本会逐项校验，不符合即报错不写盘）：
  * 只动 iextdefsym..iextdefsym+nextdefsym 这一段 16 字节条目；
  * nlocalsym / nundefsym / ntoc / nmodtab / nextrefsyms / nindirectsyms /
    nextrel / nlocrel 全为 0，所以没有别的地方按索引引用符号表。

用法:
    fix_macho_symbol_order.py <App> [<App> ...]
    fix_macho_symbol_order.py --check <App> [<App> ...]
"""

import struct
import sys

MH_MAGIC_64 = 0xFEEDFACF
FAT_MAGIC = 0xCAFEBABE
FAT_MAGIC_64 = 0xCAFEBABF
LC_SYMTAB = 0x2
LC_DYSYMTAB = 0xB
EXPORT_TRIE_CMDS = (0x22, 0x80000022, 0x80000033)  # LC_DYLD_INFO / _ONLY / LC_DYLD_EXPORTS_TRIE
NLIST_SIZE = 16
N_STAB = 0xE0

DYSYMTAB_FIELDS = (
    "ilocalsym", "nlocalsym",
    "iextdefsym", "nextdefsym",
    "iundefsym", "nundefsym",
    "tocoff", "ntoc",
    "modtaboff", "nmodtab",
    "extrefsymoff", "nextrefsyms",
    "indirectsymoff", "nindirectsyms",
    "extreloff", "nextrel",
    "locreloff", "nlocrel",
)
# 这些字段若是非 0，说明有东西按索引引用符号表，重排就不安全了。
INDEX_BEARING = (
    "nlocalsym", "nundefsym", "ntoc", "nmodtab",
    "nextrefsyms", "nindirectsyms", "nextrel", "nlocrel",
)


class MachOError(Exception):
    pass


def slice_ranges(data):
    if len(data) < 8:
        raise MachOError("file too short to be Mach-O")
    (magic,) = struct.unpack_from(">I", data, 0)
    if magic in (FAT_MAGIC, FAT_MAGIC_64):
        (count,) = struct.unpack_from(">I", data, 4)
        wide = magic == FAT_MAGIC_64
        step = 32 if wide else 20
        out = []
        for i in range(count):
            base = 8 + i * step
            if base + step > len(data):
                raise MachOError("truncated fat header")
            if wide:
                offset, size = struct.unpack_from(">QQ", data, base + 8)
            else:
                offset, size = struct.unpack_from(">II", data, base + 8)
            if offset + size > len(data):
                raise MachOError("fat slice past end of file")
            out.append((offset, size))
        return out
    if struct.unpack_from("<I", data, 0)[0] == MH_MAGIC_64:
        return [(0, len(data))]
    raise MachOError("not a 64-bit little-endian Mach-O or fat image")


def load_commands(data, base, end):
    if base + 32 > end:
        raise MachOError("truncated mach header")
    if struct.unpack_from("<I", data, base)[0] != MH_MAGIC_64:
        raise MachOError("slice is not 64-bit little-endian Mach-O")
    (ncmds,) = struct.unpack_from("<I", data, base + 16)
    off = base + 32
    for _ in range(ncmds):
        if off + 8 > end:
            raise MachOError("truncated load command")
        cmd, cmdsize = struct.unpack_from("<II", data, off)
        if cmdsize < 8 or off + cmdsize > end:
            raise MachOError("bad load command size")
        yield cmd, off, cmdsize
        off += cmdsize


def symtab(data, base, end):
    for cmd, off, _ in load_commands(data, base, end):
        if cmd == LC_SYMTAB:
            symoff, nsyms, stroff, strsize = struct.unpack_from("<IIII", data, off + 8)
            return base + symoff, nsyms, base + stroff, strsize
    raise MachOError("no LC_SYMTAB")


def dysymtab(data, base, end):
    for cmd, off, _ in load_commands(data, base, end):
        if cmd == LC_DYSYMTAB:
            vals = struct.unpack_from("<18I", data, off + 8)
            return dict(zip(DYSYMTAB_FIELDS, vals))
    raise MachOError("no LC_DYSYMTAB")


def has_legacy_export_info(data, base, end):
    """老 dyld（dyld-733 / dyld-832，即 macOS 10.15 / 11.x）只认 LC_DYLD_INFO(_ONLY)
    里的 export trie；它不认识 macOS 12 才有的 LC_DYLD_EXPORTS_TRIE，会退化成
    对 LC_DYSYMTAB 外部符号表做二分查找。所以只有 LC_DYLD_INFO 带非 0 export
    时才认为老系统不需要排序。"""
    for cmd, off, _ in load_commands(data, base, end):
        if cmd in (0x22, 0x80000022):  # LC_DYLD_INFO / LC_DYLD_INFO_ONLY
            export_size = struct.unpack_from("<I", data, off + 48)[0]
            if export_size:
                return True
    return False


def name_of(data, stroff, strsize, n_strx):
    if n_strx >= strsize:
        raise MachOError("n_strx past end of string table")
    start = stroff + n_strx
    z = data.find(b"\0", start, stroff + strsize)
    if z < 0:
        raise MachOError("unterminated symbol name")
    return bytes(data[start:z])


def sort_slice(data, base, end, check_only):
    """返回改动过的切片数（0/1）。不改动 data 当 check_only。"""
    if has_legacy_export_info(data, base, end):
        # 老 dyld 能直接读 LC_DYLD_INFO 的 export trie，不依赖符号表顺序。
        return 0
    symoff, nsyms, stroff, strsize = symtab(data, base, end)
    dy = dysymtab(data, base, end)
    bad = [f for f in INDEX_BEARING if dy[f]]
    if bad:
        raise MachOError("refusing: symbol indices referenced by " + ", ".join(bad))
    first, count = dy["iextdefsym"], dy["nextdefsym"]
    if count == 0:
        return 0
    if first + count > nsyms:
        raise MachOError("external symbol range exceeds symbol table")
    if symoff + nsyms * NLIST_SIZE > len(data):
        raise MachOError("symbol table past end of file")
    if stroff + strsize > len(data):
        raise MachOError("string table past end of file")

    entries = []
    for i in range(count):
        off = symoff + (first + i) * NLIST_SIZE
        raw = bytes(data[off:off + NLIST_SIZE])
        (n_strx,) = struct.unpack_from("<I", raw, 0)
        if raw[4] & N_STAB:
            raise MachOError("debug symbol inside external defined range")
        entries.append((name_of(data, stroff, strsize, n_strx), raw))

    ordered = sorted(entries, key=lambda e: e[0])
    if ordered == entries:
        return 0
    if check_only:
        before = ", ".join(n.decode("utf-8", "replace") for n, _ in entries)
        print("UNSORTED: " + before)
        return 1
    for i, (_, raw) in enumerate(ordered):
        off = symoff + (first + i) * NLIST_SIZE
        data[off:off + NLIST_SIZE] = raw
    return 1


def report(path, data):
    for base, size in slice_ranges(data):
        names = [
            name_of(data, symtab(data, base, base + size)[2],
                    symtab(data, base, base + size)[3],
                    struct.unpack_from("<I", data, symtab(data, base, base + size)[0] + i * NLIST_SIZE)[0]).decode("utf-8", "replace")
            for i in range(dysymtab(data, base, base + size)["nextdefsym"])
        ]
        print(f"  {path} slice@{base}: {', '.join(names)}")


def main(argv):
    args = argv[1:]
    check_only = "--check" in args
    paths = [a for a in args if a != "--check"]
    if not paths:
        print(__doc__)
        return 2
    rc = 0
    for path in paths:
        data = bytearray(open(path, "rb").read())
        try:
            changed = 0
            for base, size in slice_ranges(data):
                changed += sort_slice(data, base, base + size, check_only)
        except MachOError as e:
            print(f"ERROR: {path}: {e}", file=sys.stderr)
            rc = 1
            continue
        if check_only:
            if changed:
                print(f"FAIL: {path} has unsorted external symbols")
                rc = 1
            else:
                print(f"OK: {path} external symbols sorted (or LC_DYLD_INFO export trie present)")
            continue
        if changed:
            with open(path, "wb") as f:
                f.write(data)
            print(f"patched: {path}")
        else:
            print(f"unchanged: {path}")
        report(path, data)
    return rc


if __name__ == "__main__":
    sys.exit(main(sys.argv))
