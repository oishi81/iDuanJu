package app.iduanju.tvbox

import app.iduanju.tvbox.runtime.JarRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JarSandboxTest {

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun pureDexJarPassesNativeBinaryInspection() {
        val cleanJar = zipOf(
            "classes.dex" to ByteArray(64) { 1 },
            "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\n".toByteArray(),
            "assets/config.json" to """{"ok":true}""".toByteArray(),
        )
        assertTrue(JarRuntime.detectNativeBinaries(cleanJar).isEmpty())
    }

    @Test
    fun jarWithSoOrElfBinariesIsDetectedAndBlocked() {
        val elf = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()) + ByteArray(32)
        val dirtyJar = zipOf(
            "classes.dex" to ByteArray(64) { 1 },
            "lib/arm64-v8a/libgo.so" to elf,
            "assets/helper_bin" to elf,
        )
        val hits = JarRuntime.detectNativeBinaries(dirtyJar)
        assertEquals(listOf("libgo.so", "helper_bin"), hits)
    }
}
