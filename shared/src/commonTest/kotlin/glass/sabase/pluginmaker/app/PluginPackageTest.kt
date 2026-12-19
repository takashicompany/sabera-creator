package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.app.PluginPackage.ReadResult
import glass.sabase.pluginmaker.project.FileContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PluginPackageTest {
    private val manifestOk = """{"format":"sabera-plugin","formatVersion":1,"name":"カウンター","description":"数える"}"""

    private fun zip(vararg e: Pair<String, String>) = ZipWriter.write(e.map { it.first to it.second.encodeToByteArray() })

    private fun bad(z: ByteArray): String = assertIs<ReadResult.Bad>(PluginPackage.read(z)).reason

    @Test
    fun 書いて読める() {
        val z = PluginPackage.write("カウンター", "数える", mapOf("index.html" to "<p>こんにちは</p>", "js/app.js" to "let n=0"))
        val c = assertIs<ReadResult.Ok>(PluginPackage.read(z)).content
        assertEquals("カウンター", c.name)
        assertEquals("数える", c.description)
        assertEquals(mapOf("index.html" to "<p>こんにちは</p>", "js/app.js" to "let n=0"), c.files)
        assertEquals("カウンター.sabera-plugin.zip", PluginPackage.fileName("カウンター"))
        assertEquals("a_b.sabera-plugin.zip", PluginPackage.fileName("a/b"))
        assertEquals("tap counter.sabera-plugin.zip", PluginPackage.fileName("tap counter…"))
    }

    @Test
    fun 利用者が付けられる一番長い名前も_zip_を通って変わらない() {
        val name = "名".repeat(glass.sabase.pluginmaker.PluginMakerService.MAX_NAME_LENGTH)
        val z = PluginPackage.write(name, "", mapOf("index.html" to "x"))
        assertEquals(name, assertIs<ReadResult.Ok>(PluginPackage.read(z)).content.name)
    }

    @Test
    fun 画像などの文字でないファイルもそのまま通る() {
        val png = ByteArray(5000) { (it * 13 + 7).toByte() }
        val z = ZipWriter.write(
            listOf(
                "sabera-plugin.json" to manifestOk.encodeToByteArray(),
                "files/index.html" to "<img src=\"img/a.png\">".encodeToByteArray(),
                "files/img/a.png" to png,
                "files/snd/a.mp3" to byteArrayOf(1, 2, 3),
                "files/font/a.woff2" to byteArrayOf(4, 5),
                "files/sjis.txt" to byteArrayOf(0x82.toByte(), 0xA0.toByte()),
            ),
        )
        val c = assertIs<ReadResult.Ok>(PluginPackage.read(z)).content
        assertTrue(FileContent.isBinary(c.files["img/a.png"]!!))
        assertTrue(png.contentEquals(FileContent.bytes(c.files["img/a.png"]!!)))
        assertTrue(FileContent.isBinary(c.files["sjis.txt"]!!), "UTF-8 でない文字のファイルは文字でないファイルとして持つ")
        assertEquals("<img src=\"img/a.png\">", c.files["index.html"])
        assertEquals((5000 + 3 + 2 + 2 + "<img src=\"img/a.png\">".length).toLong(), c.totalBytes)
        // 共有し直しても同じバイト列
        val again = assertIs<ReadResult.Ok>(PluginPackage.read(PluginPackage.write(c.name, c.description, c.files))).content
        assertTrue(png.contentEquals(FileContent.bytes(again.files["img/a.png"]!!)))
        assertEquals(c.files, again.files)
    }

    @Test
    fun 危ないパスは断る() {
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files//a.js" to "x")).contains("使えない場所"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files/../../evil.html" to "x")).contains("使えない場所"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "/etc/evil.html" to "x")).contains("使えない場所"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files\\..\\a.js" to "x")).contains("使えない場所"))
    }

    @Test
    fun 形式の違うものは断る() {
        assertTrue(bad(zip("files/index.html" to "x")).contains("sabera-plugin.json"))
        assertTrue(bad(zip("sabera-plugin.json" to """{"format":"other","formatVersion":1}""", "files/index.html" to "x")).contains("形式"))
        assertTrue(bad(zip("sabera-plugin.json" to """{"format":"sabera-plugin","formatVersion":9}""", "files/index.html" to "x")).contains("新しい形式"))
        assertTrue(bad(zip("sabera-plugin.json" to "{not json", "files/index.html" to "x")).contains("書き方"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/app.js" to "x")).contains("入口"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files/run.exe" to "MZ")).contains("使えない種類"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files/a.so" to "x")).contains("使えない種類"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files/a.apk" to "x")).contains("使えない種類"))
        assertTrue(bad(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", "files/classes.dex" to "x")).contains("使えない種類"))
    }

    @Test
    fun 壊れたzipは断る() {
        assertTrue(bad("これは zip ではない".encodeToByteArray()).contains("zip"))
        val z = PluginPackage.write("a", "", mapOf("index.html" to "hello"))
        assertIs<ReadResult.Bad>(PluginPackage.read(z.copyOf(z.size - 10)))
        // 中身を書き換える（CRC が合わない）
        val broken = z.copyOf()
        val i = broken.indexOfFirst { it == 'h'.code.toByte() }
        broken[i] = 'j'.code.toByte()
        assertTrue(bad(broken).contains("壊れて"))
    }

    @Test
    fun 大きさと数の上限は無い() {
        val many = (0..250).map { "files/f$it.js" to "x" }.toTypedArray()
        val c = assertIs<ReadResult.Ok>(PluginPackage.read(zip("sabera-plugin.json" to manifestOk, "files/index.html" to "x", *many))).content
        assertEquals(252, c.files.size)
        val big = ByteArray(12 * 1024 * 1024) { (it % 253).toByte() }
        val z = ZipWriter.write(listOf("sabera-plugin.json" to manifestOk.encodeToByteArray(), "files/index.html" to "x".encodeToByteArray(), "files/big.png" to big))
        val c2 = assertIs<ReadResult.Ok>(PluginPackage.read(z)).content
        assertEquals(12L * 1024 * 1024 + 1, c2.totalBytes)
        assertTrue(big.contentEquals(FileContent.bytes(c2.files["big.png"]!!)))
    }

    @Test
    fun 同じ名前には番号を付ける() {
        assertEquals("a", PluginTransfer.uniqueName("a", listOf("b")))
        assertEquals("a (2)", PluginTransfer.uniqueName("a", listOf("a")))
        assertEquals("a (3)", PluginTransfer.uniqueName("a", listOf("a", "a (2)")))
    }
}
