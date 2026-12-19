package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.app.UrlPluginRules.Checked
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UrlPluginTest {
    private fun ok(u: String, local: Boolean = false) = assertIs<Checked.Ok>(UrlPluginRules.check(u, local))
    private fun bad(u: String, local: Boolean = false) = assertIs<Checked.Bad>(UrlPluginRules.check(u, local))

    @Test
    fun httpsだけ使える() {
        assertEquals("https://example.com/", ok("https://Example.com").url)
        assertEquals("https://example.com/a?b=1", ok("example.com/a?b=1").url)
        assertEquals("example.com", ok("https://example.com:8443/x").host)
        assertTrue(bad("http://example.com/").reason.contains("https"))
        bad("ftp://example.com/")
        bad("javascript:alert(1)")
        bad("file:///sdcard/a.html")
        bad("https://user:pw@example.com/")
        bad("https://exa mple.com/")
        bad("")
        bad("https://example.com:99999/")
    }

    @Test
    fun localhostはデバッグ版だけ() {
        bad("http://localhost:8790/")
        bad("http://127.0.0.1:8790/")
        assertEquals("http://localhost:8790/", ok("http://localhost:8790/", local = true).url)
        ok("http://127.0.0.1:8790/a.html", local = true)
        bad("http://10.0.2.2:8790/", local = true)
        bad("http://localhost.evil.com/", local = true)
    }

    @Test
    fun sabaseの出どころは使えない() {
        bad("https://sabase-s-abc.invalid/")
        bad("https://SABASE-b-x.INVALID/index.html")
    }

    @Test
    fun 一覧は保存されて読み直せる() {
        val fs = FakeFileSystem()
        val f = "/data/plugin-maker-app/url-plugins.json".toPath()
        val r = UrlPluginRepository(fs, f) { 1L }
        val a = r.add("A", "https://a.example/")
        r.add("B", "https://b.example/")
        r.update(a.id, "A2", "https://a2.example/")
        val r2 = UrlPluginRepository(fs, f) { 2L }
        assertEquals(listOf("A2", "B"), r2.plugins.value.map { it.name })
        assertEquals("https://a2.example/", r2.get(a.id)?.url)
        r2.remove(a.id)
        assertEquals(listOf("B"), UrlPluginRepository(fs, f) { 3L }.plugins.value.map { it.name })
    }

    @Test
    fun 題名を取り出す() {
        assertEquals("Hello & World", titleOf("<html><head><TITLE>\n Hello &amp; World </TITLE>"))
        assertNull(titleOf("<html><body>no title</body>"))
    }
}
