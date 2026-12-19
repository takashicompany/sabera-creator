package glass.sabase.pluginmaker.app

import glass.sabase.bridge.GlassEvent
import glass.sabase.pluginmaker.BuiltInKeys
import glass.sabase.pluginmaker.PluginMakerService
import glass.sabase.pluginmaker.PluginPublisher
import glass.sabase.pluginmaker.agent.ClaudeApi
import glass.sabase.pluginmaker.agent.KeyCheck
import glass.sabase.pluginmaker.agent.StreamEvent
import glass.sabase.pluginmaker.app.glasses.GlassesDisplay
import glass.sabase.bridge.VisibleCanvas
import glass.sabase.pluginmaker.keys.KeyStore
import glass.sabase.pluginmaker.project.ProjectRepository
import glass.sabase.pluginmaker.testrun.RecordingGlassCommands
import glass.sabase.pluginmaker.voice.SpeechRecognizer
import glass.sabase.pluginmaker.voice.SpeechSession
import glass.sabase.pluginmaker.voice.VoiceInput
import glass.sabase.runtime.GlassLink
import glass.sabase.runtime.GlassLinkStatus
import glass.sabase.runtime.SabaseHost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GlassesDisplayTest {
    private class Link : GlassLink {
        override val status = MutableStateFlow(GlassLinkStatus(null, connected = false, paused = false))
    }

    private class Keys : KeyStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?): Boolean {
            if (value == null) map.remove(key) else map[key] = value
            return true
        }
        override fun clear() = map.clear()
        override val insecure = false
    }

    /** ファイルを 1 つ書いて終わる Claude */
    private class OneShotClaude : ClaudeApi {
        var n = 0
        override suspend fun checkKey(): KeyCheck = KeyCheck.Ok
        override suspend fun createMessage(request: JsonObject, onEvent: (StreamEvent) -> Unit): JsonObject {
            val content = if (n++ == 0) {
                JsonArray(listOf(buildJsonObject {
                    put("type", "tool_use"); put("id", "t1"); put("name", "str_replace_based_edit_tool")
                    putJsonObject("input") { put("command", "create"); put("path", "index.html"); put("file_text", "<p>x</p>") }
                }))
            } else {
                JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", "タップで数が増えるカウンターです。") }))
            }
            return buildJsonObject {
                put("id", "m$n"); put("type", "message"); put("role", "assistant"); put("model", request["model"]!!)
                put("content", content); put("stop_reason", if (n == 1) "tool_use" else "end_turn")
                putJsonObject("usage") { put("input_tokens", 10); put("output_tokens", 10) }
            }
        }
    }

    private class Recognizer : SpeechRecognizer {
        val gate = CompletableDeferred<Unit>()
        val sessions = mutableListOf<Session>()
        override suspend fun open(scope: CoroutineScope, language: String, listener: SpeechRecognizer.Listener): SpeechSession {
            gate.await()
            listener.onText("カウンターを作って", "")
            return Session().also { sessions += it }
        }
    }

    private class Session : SpeechSession {
        var closed = false
        override fun send(pcm: ByteArray) = Unit
        override suspend fun finish(timeoutMs: Long): String {
            closed = true
            return "カウンターを作って"
        }
        override fun close() {
            closed = true
        }
    }

    private class Env(test: TestScope, speechKey: Boolean = false) {
        val fs = FakeFileSystem()
        val link = Link()
        var t = 1000L
        val host = SabaseHost("test", fs, "/data".toPath(), link, null, emptyList(), test.backgroundScope, { t++ })
        val recognizer = Recognizer()
        val launched = mutableListOf<String>()
        val svc = PluginMakerService(
            ProjectRepository(fs, "/data/ext/pm".toPath(), UnconfinedTestDispatcher(test.testScheduler)) { t++ },
            object : PluginPublisher {
                override fun publish(id: String, title: String, files: Map<String, String>, description: String) {
                    host.store.save(id, title, files.mapValues { it.value.encodeToByteArray() })
                }
                override fun unpublish(id: String) {
                    host.store.delete(id)
                }
            },
            Keys(),
            { _, _, _ -> "result: no errors, no limit problems" },
            { OneShotClaude() },
            { KeyCheck.Ok },
            BuiltInKeys(claude = "k"),
            test.backgroundScope,
            { t++ },
        )
        val voice = VoiceInput(host.glasses, GlassesDisplay.OWNER, test.backgroundScope, { if (speechKey) recognizer else null })
        val urls = MutableStateFlow(emptyList<UrlPlugin>())
        val launchedUrls = mutableListOf<String>()
        val ui = GlassesDisplay(host, svc, voice, urls, { id -> launchedUrls += id; true }) { id ->
            launched += id
            true
        }
        val glasses = RecordingGlassCommands()

        init {
            host.start()
            ui.start()
            link.status.value = GlassLinkStatus(glasses, connected = true, paused = false)
        }

        fun screen() = glasses.model.describe()
        fun tap(t: String) = ui.onEvent(GlassEvent("gesture", buildJsonObject { put("type", t) }))
        fun micCalls() = glasses.drainCalls().filter { it.contains("Mic") }
    }

    @Test
    fun listMenuVoiceLaunchAndBack() = runTest(UnconfinedTestDispatcher()) {
        val env = Env(this)
        advanceUntilIdle()
        assertTrue(env.screen().contains("▶ ＋ New"), env.screen())

        // 作る（スマホから）。グラスの一覧に出る
        val p = env.svc.createProject("カウンター")
        env.svc.send(p.id, "カウンター")
        advanceUntilIdle()
        assertTrue(env.screen().contains("カウンター"))

        // タップで次、長押しでメニュー
        env.tap("SINGLE_TAP")
        assertTrue(env.screen().contains("▶ カウンター"), env.screen())
        env.tap("HOLD")
        assertTrue(env.ui.screen is GlassesDisplay.Screen.Menu)
        assertTrue(env.screen().contains("▶ 声で指示する"))

        // 声: Speechmatics のキーが無いと案内を出す
        env.tap("HOLD")
        env.tap("SINGLE_TAP")
        assertTrue(env.screen().contains("声で頼むには Speechmatics"), env.screen())
        env.tap("DOUBLE_TAP")
        assertTrue(env.ui.screen is GlassesDisplay.Screen.Menu)

        // 起動する: アプリがプラグインを開く
        env.tap("SINGLE_TAP")
        assertTrue(env.screen().contains("▶ 起動する"))
        env.tap("HOLD")
        assertEquals(listOf(p.id), env.launched)

        env.tap("DOUBLE_TAP")
        assertTrue(env.ui.screen is GlassesDisplay.Screen.Projects)

        // SABERA の上限に触れていない（190 バイト・id・ページの決まり）
        assertEquals(emptyList(), env.glasses.model.violations)
    }

    @Test
    fun urlPluginsAreListedAndLaunchOnly() = runTest(UnconfinedTestDispatcher()) {
        val env = Env(this)
        advanceUntilIdle()
        env.urls.value = listOf(UrlPlugin("u1", "見本ページ", "https://example.com/", 1L))
        advanceUntilIdle()
        assertTrue(env.screen().contains("見本ページ"), env.screen())
        env.tap("SINGLE_TAP")
        assertTrue(env.screen().contains("▶ 見本ページ"), env.screen())
        env.tap("HOLD")
        assertTrue(env.ui.screen is GlassesDisplay.Screen.UrlMenu)
        assertTrue(env.screen().contains("▶ 起動する"), env.screen())
        assertTrue(!env.screen().contains("声で指示"), env.screen())
        env.tap("DOUBLE_TAP")
        assertTrue(env.screen().contains("▶ 見本ページ"), env.screen())
        env.tap("HOLD")
        env.tap("HOLD")
        assertEquals(listOf("u1"), env.launchedUrls)
        assertEquals(emptyList(), env.glasses.model.violations)
    }

    @Test
    fun voiceStopsWhenGoingBackWhileConnecting() = runTest(UnconfinedTestDispatcher()) {
        val env = Env(this, speechKey = true)
        advanceUntilIdle()
        env.tap("HOLD") // ＋ New → 声
        env.tap("SINGLE_TAP") // 聞き始める
        assertTrue(env.screen().contains("つないでいます"), env.screen())
        env.tap("DOUBLE_TAP") // 戻る
        env.recognizer.gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(env.ui.screen is GlassesDisplay.Screen.Projects)
        assertEquals(emptyList(), env.micCalls(), "マイクは開かない")
        assertTrue(env.recognizer.sessions.single().closed)
    }

    @Test
    fun voiceSendsTheRequest() = runTest(UnconfinedTestDispatcher()) {
        val env = Env(this, speechKey = true)
        env.recognizer.gate.complete(Unit)
        advanceUntilIdle()
        env.tap("HOLD")
        env.tap("SINGLE_TAP")
        assertTrue(env.screen().contains("カウンターを作って"), env.screen())
        assertEquals(listOf("startMicStreaming"), env.micCalls())
        env.tap("HOLD") // 送る
        advanceUntilIdle()
        assertEquals(listOf("stopMicStreaming"), env.micCalls())
        assertTrue(env.ui.screen is GlassesDisplay.Screen.Progress)
        val p = env.svc.repo.projects.value.single()
        assertEquals("カウンターを作って", p.chat.first().text)
    }

    @Test
    fun longTextsAreCut() {
        val s = "あ".repeat(100)
        val c = GlassesDisplay.cut(s)
        assertTrue(c.encodeToByteArray().size <= GlassesDisplay.MAX_TEXT_BYTES)
        assertTrue(c.endsWith("…"))
        assertEquals("abc", GlassesDisplay.cut("abc"))
        // 1 行（幅 576、全角 20 字）に収める。2 行目に折り返して次の行に重ならないように
        assertEquals("あ".repeat(19) + "…", c)
        assertEquals("あ".repeat(20), GlassesDisplay.cut("あ".repeat(20)))
        assertTrue(GlassesDisplay.textWidth(GlassesDisplay.cut("W".repeat(60))) <= 576)
        assertEquals(listOf("あ".repeat(20), "あ".repeat(5)), GlassesDisplay.wrapToWidth("あ".repeat(25)))
    }

    @Test
    fun everythingStaysInTheVisibleArea() {
        // 見える範囲（グラスの設定で変わる）の中に置く。箱は y + 高さ + 8 まで描かれる。行どうしも重ならない
        for (h in listOf(360, 330, 250, 200, 130)) {
            val v = VisibleCanvas(0, 0, 576, h, "settings")
            val l = GlassesDisplay.layoutFor(v)
            val ids = (if (l.heading) 0 else 1)..(l.rows + 1)
            val ys = ids.map { l.y(it) }
            for (y in ys) assertTrue(y >= 0 && y + GlassesDisplay.BOX_HEIGHT + 8 <= h - 1, "h=$h y=$y")
            ys.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 38 + 8, "h=$h $a -> $b") }
            assertTrue(l.rows >= 1)
        }
        // 360 なら 5 行で行の間隔 52（元の配置に近い広さ）、330 なら 5 行で 47
        assertEquals(5, GlassesDisplay.layoutFor(VisibleCanvas(0, 0, 576, 360, "settings")).rows)
        assertEquals(52, GlassesDisplay.layoutFor(VisibleCanvas(0, 0, 576, 360, "settings")).pitch)
        assertEquals(47, GlassesDisplay.layoutFor(VisibleCanvas(0, 0, 576, 330, "settings")).pitch)
        // 上・左が見えないときは、見える範囲の左上から置く
        val l = GlassesDisplay.layoutFor(VisibleCanvas(10, 20, 560, 300, "settings"))
        assertEquals(10, l.x)
        assertEquals(20, l.y(0))
    }

    @Test
    fun followsTheGlassSettings() = runTest(UnconfinedTestDispatcher()) {
        // 設定を読めないとき（試験用のつながり）は 576×330 に収める置き方
        val env = Env(this)
        advanceUntilIdle()
        assertEquals(GlassesDisplay.layoutFor(GlassesDisplay.FALLBACK_VISIBLE), env.ui.layout)
        assertTrue(env.glasses.drainCalls().any { it.contains("@0,${env.ui.layout.hintY} ") && it.contains("タップ:次") })
    }

    @Test
    fun longProjectNamesStayOnOneLine() = runTest(UnconfinedTestDispatcher()) {
        val env = Env(this)
        advanceUntilIdle()
        env.svc.createProject("とても長いプラグインの名前がここに入りますとても長い")
        advanceUntilIdle()
        val texts = env.glasses.drainCalls().joinToString("\n")
        assertTrue(texts.contains("　とても長いプラグインの名前がここに入…"), texts)
    }
}
