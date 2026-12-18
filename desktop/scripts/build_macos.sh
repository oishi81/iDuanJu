#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# Homebrew lives at /opt/homebrew on Apple Silicon and /usr/local on Intel.
# Detect the actual prefix instead of hardcoding the Apple Silicon one, so the
# same script works on both runners and on a local Intel Mac.
if [[ -x /opt/homebrew/bin/brew ]]; then
  export PATH="/opt/homebrew/bin:$PATH"
elif [[ -x /usr/local/bin/brew ]]; then
  export PATH="/usr/local/bin:$PATH"
fi

HOST_ARCH="$(uname -m)"

# Fail fast when a native dylib only carries the opposite architecture. This is
# the classic symptom of reusing an arm64-only libmpv/idj_core on an Intel Mac.
# Universal (x86_64 + arm64) binaries contain the host slice and pass.
assert_host_arch() {
  local dylib="$1"
  local label="$2"
  local archs
  archs="$(lipo -archs "$dylib" 2>/dev/null || true)"
  if [[ -z "$archs" ]]; then
    echo "WARNING: cannot read architectures from ${label} (${dylib}); skipping check" >&2
    return 0
  fi
  if [[ " ${archs} " != *" ${HOST_ARCH} "* ]]; then
    echo "ERROR: ${label} (${dylib}) has archs [${archs}] but this build needs '${HOST_ARCH}'." >&2
    echo "       Use an Intel/x86_64 or universal (x86_64+arm64) build of the native library." >&2
    exit 1
  fi
  echo "       ${label}: ${archs} (host ${HOST_ARCH}) OK"
}

MAKE_DMG=0
OUT_DIR="$ROOT/dist"
VERSION_LABEL=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dmg)
      MAKE_DMG=1
      shift
      if [[ $# -gt 0 && "$1" != --* ]]; then
        OUT_DIR="$1"
        shift
      fi
      if [[ $# -gt 0 && "$1" != --* ]]; then
        VERSION_LABEL="$1"
        shift
      fi
      ;;
    --out)
      OUT_DIR="$2"
      shift 2
      ;;
    --version)
      VERSION_LABEL="$2"
      shift 2
      ;;
    *)
      shift
      ;;
  esac
done

if [[ -z "$VERSION_LABEL" ]]; then
  VERSION_LABEL="$(awk '/^version:/{print $2; exit}' "$ROOT/pubspec.yaml" | cut -d+ -f1)"
  VERSION_LABEL="${VERSION_LABEL:-1.0.0}"
fi
VERSION_LABEL="${VERSION_LABEL#v}"

echo "==> [1/3] Building Rust idj_core (release) on ${HOST_ARCH}..."
(cd "$ROOT/rust" && cargo build --locked --release)

echo "==> [2/3] Staging libidj_core.dylib for macOS..."
mkdir -p "$ROOT/macos/Frameworks"
cp "$ROOT/rust/target/release/libidj_core.dylib" "$ROOT/macos/Frameworks/libidj_core.dylib"
assert_host_arch "$ROOT/rust/target/release/libidj_core.dylib" "libidj_core.dylib"

echo "==> [3/3] Building Flutter macOS desktop app..."
(cd "$ROOT" && flutter pub get && flutter build macos --release)

APP_BUNDLE="$ROOT/build/macos/Build/Products/Release/iduanju_desktop.app"
if [[ ! -d "$APP_BUNDLE" ]]; then
  echo "ERROR: Expected app bundle not found at $APP_BUNDLE" >&2
  exit 1
fi

# Verify every native binary bundled by Flutter (notably libmpv from
# media_kit_libs_macos_video) contains a slice for this architecture. Some
# frameworks (e.g. *.framework/Versions/A/Foo) are Mach-O binaries without a
# `.dylib` suffix, so `.framework` contents are checked too and non-Mach-O
# resources (plists, headers) are skipped.
while IFS= read -r -d '' _bin; do
  if file -b "$_bin" | grep -q 'Mach-O'; then
    assert_host_arch "$_bin" "$(basename "$_bin")"
  fi
done < <(find "$APP_BUNDLE/Contents" \( -type f -o -type L \) \( -name '*.dylib' -o -path '*.framework/*' \) -print0)

# macOS 10.15/11.x 的经典 dyld 在没有 exports trie 时对外部符号表做二分查找，要求符号按名字排序。
# Flutter 3.44 起 AOT 快照改由 gen_snapshot 直接写 Mach-O（无 exports trie，4 个 kDart* 符号按地址顺序），
# 导致 macOS 10.15/11.7 上 kDartIsolateSnapshotData 查不到 → "Isolate snapshot invalid" → 启动即
# SIGSEGV(0x6b8)。这里把外部符号表按名字排序后再重签（脚本会校验镜像形状，不符合就报错不写盘）。
if [[ "$HOST_ARCH" == "x86_64" ]]; then
  for app_bin in \
    "$APP_BUNDLE/Contents/Frameworks/App.framework/Versions/A/App" \
    "$APP_BUNDLE/Contents/Frameworks/App.framework/App"; do
    if [[ -f "$app_bin" ]]; then
      python3 "$ROOT/scripts/fix_macho_symbol_order.py" "$app_bin"
      python3 "$ROOT/scripts/fix_macho_symbol_order.py" --check "$app_bin"
    fi
  done
fi

mkdir -p "$APP_BUNDLE/Contents/Frameworks"
cp "$ROOT/rust/target/release/libidj_core.dylib" "$APP_BUNDLE/Contents/Frameworks/libidj_core.dylib"
install_name_tool -id "@rpath/libidj_core.dylib" "$APP_BUNDLE/Contents/Frameworks/libidj_core.dylib" || true
codesign --force --sign - "$APP_BUNDLE/Contents/Frameworks/libidj_core.dylib" || true
# App.framework 里的 App 被上面的符号排序脚本改写过，先重签它再 --deep 签整个 bundle。
if [[ -d "$APP_BUNDLE/Contents/Frameworks/App.framework" ]]; then
  codesign --force --sign - "$APP_BUNDLE/Contents/Frameworks/App.framework" || true
fi
codesign --force --deep --sign - "$APP_BUNDLE" || true
echo "==> Built macOS bundle cleanly: $APP_BUNDLE"

if [[ "$MAKE_DMG" -eq 1 ]]; then
  # uname -m yields x86_64 on Intel and arm64 on Apple Silicon, so the artifact
  # name automatically distinguishes the two builds.
  ARCH="$(uname -m)"
  mkdir -p "$OUT_DIR"
  STAGE_DIR="$(mktemp -d)"
  trap 'rm -rf "$STAGE_DIR"' EXIT

  # Present cleanly as `i短剧.app` inside the DMG with drag-to-Applications shortcut
  cp -R "$APP_BUNDLE" "$STAGE_DIR/i短剧.app"
  ln -s /Applications "$STAGE_DIR/Applications"

  DMG_NAME="iDuanJu-${VERSION_LABEL}-macos-${ARCH}.dmg"
  DMG_PATH="$OUT_DIR/$DMG_NAME"
  rm -f "$DMG_PATH"

  echo "==> [4/4] Creating compressed macOS DMG: $DMG_PATH ..."
  for attempt in 1 2 3; do
    if hdiutil create \
      -volname "i短剧 ${VERSION_LABEL}" \
      -srcfolder "$STAGE_DIR" \
      -ov \
      -format UDZO \
      "$DMG_PATH"; then
      break
    fi
    if [[ "$attempt" -eq 3 ]]; then
      echo "ERROR: hdiutil create failed after 3 attempts" >&2
      exit 1
    fi
    sleep $((attempt * 5))
  done

  (cd "$OUT_DIR" && shasum -a 256 "$DMG_NAME" > "${DMG_NAME}.sha256")
  echo "==> Created DMG cleanly: $DMG_PATH ($(du -h "$DMG_PATH" | awk '{print $1}'))"
fi
