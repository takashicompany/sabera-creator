package glass.sabase.pluginmaker.app

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** ふつうの zip の道具（圧縮あり）で作った zip も読める。展開すると大きくなる zip は断る */
class PluginPackageDeflateTest {
    private fun zip(vararg e: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> e.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.encodeToByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun deflateのzipを読める() {
        val z = zip(
            "sabera-plugin.json" to """{"format":"sabera-plugin","formatVersion":1,"name":"手作り"}""",
            "files/" to "",
            "files/index.html" to "<p>" + "あ".repeat(1000) + "</p>",
        )
        val c = assertIs<PluginPackage.ReadResult.Ok>(PluginPackage.read(z)).content
        assertEquals("手作り", c.name)
        assertEquals(1, c.files.size)
    }

    @Test
    fun 大きな圧縮ありのzipも読める() {
        val z = zip(
            "sabera-plugin.json" to """{"format":"sabera-plugin","formatVersion":1,"name":"x"}""",
            "files/index.html" to "a".repeat(20 * 1024 * 1024),
        )
        val c = assertIs<PluginPackage.ReadResult.Ok>(PluginPackage.read(z)).content
        assertEquals(20L * 1024 * 1024, c.totalBytes)
    }
}
