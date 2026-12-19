package glass.sabase.pluginmaker.app.glasses

import app.jigglass.glass.CommandManager
import glass.sabase.bridge.GlassCommands
import glass.sabase.bridge.GlassEvent
import glass.sabase.bridge.GlassSettings
import glass.sabase.bridge.VisibleCanvas
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.PluginMakerService
import glass.sabase.pluginmaker.agent.Agent
import glass.sabase.pluginmaker.app.AppNav
import glass.sabase.pluginmaker.app.AppScreen
import glass.sabase.pluginmaker.app.UrlPlugin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import glass.sabase.pluginmaker.project.Project
import glass.sabase.pluginmaker.voice.VoiceInput
import glass.sabase.runtime.GlassOwner
import glass.sabase.runtime.SabaseHost
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * SABERA Creator のグラスの表示（プラグインが動いていないとき）。アプリが持つ。
 *   一覧（＋ New と作ったプラグイン）→ プラグインのメニュー（声で指示・起動・止める・進み具合）
 *   → 声で指示 → 進み具合 → 起動
 * 操作: タップ = 次の項目 / 一時停止・続けて話す、長押し = 決定・送る・起動、2 回タップ = 戻る（いつでも）
 *
 * グラスは sabase の口（host.glasses）に [OWNER] の名前で使うと宣言して使う。プラグインが動いているあいだは
 * プラグインが使い、終わるとこちらに戻る（戻ったら描き直す）。声は sabase-plugin-maker の VoiceInput を使う。
 */
class GlassesDisplay internal constructor(
    private val host: SabaseHost,
    private val service: PluginMakerService,
    private val voice: VoiceInput,
    private val urlPlugins: StateFlow<List<UrlPlugin>> = MutableStateFlow(emptyList()),
    private val urlLauncher: (id: String) -> Boolean = { false },
    private val launcher: (projectId: String) -> Boolean,
) {
    constructor(pm: PluginMaker, nav: AppNav) :
        this(pm.host, pm.service, pm.voiceInput(OWNER), nav.urls.plugins, { nav.launchUrl(it) }, { nav.launch(it) })

    sealed interface Screen {
        data class Projects(val cursor: Int = 0) : Screen
        data class Menu(val projectId: String, val cursor: Int = 0) : Screen
        /** URL のプラグインのメニュー（「起動する」だけ） */
        data class UrlMenu(val id: String) : Screen
        /** projectId が null なら新しく作る。error は送れなかったときの理由 */
        data class Voice(val projectId: String?, val error: String? = null, val sending: Boolean = false) : Screen
        data class Progress(val projectId: String) : Screen
    }

    var screen: Screen = Screen.Projects()
        private set

    /** 場面が変わったとき（一覧でカーソルが動いただけのときは呼ばない）。スマホの画面を合わせるのに使う */
    var onSceneChanged: ((Screen) -> Unit)? = null

    /** 作っている最中のプラグイン（前に見たとき）。新しく作り始めたら、そのメニューを進み具合に替える */
    private var lastLive: Set<String> = emptySet()

    private var lastFrame: List<String>? = null

    /** 今の置き方（グラスの設定から決めた見える範囲に合わせる） */
    var layout: Layout = layoutFor(FALLBACK_VISIBLE)
        private set

    fun start() {
        val g = host.glasses
        g.claim(OWNER)
        host.scope.launch {
            combine(g.owner, g.connected) { o, c -> o == GlassOwner.Extension(OWNER) && c }.collect { mine ->
                lastFrame = null
                if (mine) {
                    render()
                    // つないだとき（つなぎ直したときも）グラスの設定を読み、見える範囲に合わせて置き直す
                    host.scope.launch { readVisibleCanvas() }
                }
            }
        }
        host.scope.launch { g.events(OWNER).collect { onEvent(it) } }
        host.scope.launch {
            service.live.collect { live ->
                val started = live.keys - lastLive
                lastLive = live.keys
                val s = screen
                if (s is Screen.Menu && s.projectId in started) go(Screen.Progress(s.projectId)) else render()
            }
        }
        host.scope.launch { service.repo.projects.collect { render() } }
        host.scope.launch { urlPlugins.collect { render() } }
        host.scope.launch { voice.state.collect { render() } }
    }

    private fun commands(): GlassCommands? = host.glasses.commands(OWNER)

    private suspend fun readVisibleCanvas() {
        val c = commands() ?: return
        val settings = runCatching { c.readSettings() }.getOrNull()
        val v = GlassSettings.visibleCanvas(settings).takeIf { it.source == "settings" } ?: FALLBACK_VISIBLE
        val next = layoutFor(v)
        if (next != layout) {
            layout = next
            lastFrame = null
            render()
        }
    }

    // ---- 入力 ----

    internal fun onEvent(e: GlassEvent) {
        when (e.name) {
            "gesture" -> when (e.data["type"]?.jsonPrimitive?.contentOrNull) {
                "SINGLE_TAP" -> tap()
                "HOLD" -> hold()
                "DOUBLE_TAP" -> back()
            }
        }
    }

    private fun projects(): List<Project> = service.repo.projects.value

    private fun urls(): List<UrlPlugin> = urlPlugins.value

    private fun menuItems(p: Project): List<Pair<String, () -> Unit>> = buildList {
        val running = service.live.value.containsKey(p.id)
        if (running) add("進み具合を見る" to { go(Screen.Progress(p.id)) })
        if (!running) add("声で指示する" to { go(Screen.Voice(p.id)) })
        if (p.publishedVersion != null) add("起動する" to { launch(p.id) })
        if (running) add("止める" to { service.stop(p.id) })
    }

    private fun tap() {
        when (val s = screen) {
            is Screen.Projects -> go(s.copy(cursor = (s.cursor + 1) % (projects().size + urls().size + 1)))
            is Screen.UrlMenu -> Unit
            is Screen.Menu -> {
                val p = service.repo.project(s.projectId) ?: return go(Screen.Projects())
                go(s.copy(cursor = (s.cursor + 1) % menuItems(p).size.coerceAtLeast(1)))
            }
            is Screen.Voice -> if (!s.sending) when (voice.state.value) {
                VoiceInput.State.Idle, is VoiceInput.State.Failed -> {
                    go(s.copy(error = null))
                    voice.start()
                }
                is VoiceInput.State.Listening -> voice.pause()
                is VoiceInput.State.Paused -> voice.resume()
                else -> Unit
            }
            is Screen.Progress -> Unit
        }
    }

    private fun hold() {
        when (val s = screen) {
            is Screen.Projects -> {
                val list = projects()
                val u = urls()
                when {
                    s.cursor == 0 -> go(Screen.Voice(null))
                    s.cursor - 1 < list.size -> go(Screen.Menu(list[s.cursor - 1].id))
                    else -> u.getOrNull(s.cursor - 1 - list.size)?.let { go(Screen.UrlMenu(it.id)) }
                }
            }
            is Screen.UrlMenu -> {
                voice.cancel()
                if (!urlLauncher(s.id)) go(Screen.Projects())
            }
            is Screen.Menu -> {
                val p = service.repo.project(s.projectId) ?: return go(Screen.Projects())
                menuItems(p).getOrNull(s.cursor)?.second?.invoke()
            }
            is Screen.Voice -> {
                val said = when (val v = voice.state.value) {
                    is VoiceInput.State.Listening -> v.text + v.partial
                    is VoiceInput.State.Paused -> v.text + v.partial
                    else -> ""
                }
                if (said.isNotBlank()) send(s)
            }
            is Screen.Progress -> {
                val p = service.repo.project(s.projectId) ?: return
                if (!service.live.value.containsKey(p.id) && p.publishedVersion != null) launch(p.id)
            }
        }
    }

    private fun back() {
        when (val s = screen) {
            is Screen.Projects -> Unit
            is Screen.Menu -> go(Screen.Projects(cursorOf(s.projectId)))
            is Screen.UrlMenu -> go(Screen.Projects(urls().indexOfFirst { it.id == s.id }.let { if (it < 0) 0 else 1 + projects().size + it }))
            is Screen.Voice -> {
                // つないでいる途中・聞いている途中でも、マイクと音声認識を止めて戻る
                voice.cancel()
                go(if (s.projectId != null) Screen.Menu(s.projectId) else Screen.Projects())
            }
            is Screen.Progress -> go(Screen.Menu(s.projectId))
        }
    }

    private fun cursorOf(projectId: String) = projects().indexOfFirst { it.id == projectId }.let { if (it < 0) 0 else it + 1 }

    private fun go(s: Screen) {
        // 声の画面に入るときは、前の聞き取り（失敗の知らせなど）を片づける
        if (s is Screen.Voice && screen !is Screen.Voice) voice.cancel()
        val before = sceneKey(screen)
        screen = s
        render()
        if (sceneKey(s) != before) onSceneChanged?.invoke(s)
    }

    /** スマホの画面で見たときの場面（同じなら、スマホは移らない） */
    private fun sceneKey(s: Screen): String = when (s) {
        is Screen.Projects -> "home"
        is Screen.Menu -> "chat:" + s.projectId
        is Screen.Progress -> "chat:" + s.projectId
        is Screen.Voice -> s.projectId?.let { "chat:$it" } ?: "new"
        is Screen.UrlMenu -> "url:" + s.id
    }

    /**
     * スマホの画面に合わせる。一覧 → 一覧、会話 → そのプラグインのメニュー（作っている最中なら進み具合）、
     * 新しいプラグインの会話 → 声の画面。スマホだけの画面とプラグインの画面のときは今のまま。
     */
    fun follow(phone: AppScreen) {
        val cur = screen
        val target: Screen = when (phone) {
            AppScreen.Home -> if (cur is Screen.Projects) return else Screen.Projects(currentCursor(cur))
            is AppScreen.Chat -> when {
                sceneKey(cur) == "chat:" + phone.projectId -> return
                service.live.value.containsKey(phone.projectId) -> Screen.Progress(phone.projectId)
                else -> Screen.Menu(phone.projectId)
            }
            AppScreen.NewChat -> if (sceneKey(cur) == "new") return else Screen.Voice(null)
            else -> return
        }
        if (cur is Screen.Voice) voice.cancel()
        go(target)
    }

    private fun currentCursor(s: Screen): Int = when (s) {
        is Screen.Menu -> cursorOf(s.projectId)
        is Screen.Progress -> cursorOf(s.projectId)
        is Screen.Voice -> s.projectId?.let { cursorOf(it) } ?: 0
        else -> 0
    }

    private fun launch(projectId: String) {
        voice.cancel()
        launcher(projectId)
    }

    // ---- 声 ----

    private fun send(s: Screen.Voice) {
        go(s.copy(sending = true))
        host.scope.launch {
            val text = voice.finish()
            if (text == null) {
                go(s.copy(sending = false))
                return@launch
            }
            val projectId = s.projectId ?: service.createProject().id
            val err = service.send(projectId, text)
            if (err != null) go(Screen.Voice(projectId, error = err)) else go(Screen.Progress(projectId))
        }
    }

    // ---- 表示 ----

    /** 今の画面の文字（見出し・行・下の案内） */
    internal fun frame(): List<String> {
        val live = service.live.value
        return when (val s = screen) {
            is Screen.Projects -> {
                val items = listOf("＋ New（新しく作る）") + projects().map { (if (live.containsKey(it.id)) "● " else "") + it.name } +
                    urls().map { it.name }
                page("SABERA Creator", items, s.cursor, "<タップ:次 長押し:決定>")
            }
            is Screen.Menu -> {
                val p = service.repo.project(s.projectId) ?: return page("SABERA Creator", emptyList(), 0, "")
                page(p.name, menuItems(p).map { it.first }, s.cursor, "<タップ:次 長押し:決定 2回:戻る>")
            }
            is Screen.UrlMenu -> {
                val p = urls().firstOrNull { it.id == s.id } ?: return page("SABERA Creator", emptyList(), 0, "")
                page(p.name, listOf("起動する"), 0, "<長押し:起動 2回:戻る>")
            }
            is Screen.Voice -> {
                val title = s.projectId?.let { service.repo.project(it)?.name } ?: "新しいプラグイン"
                val v = voice.state.value
                val said = when (v) {
                    is VoiceInput.State.Listening -> (v.text + v.partial).trim()
                    is VoiceInput.State.Paused -> (v.text + v.partial).trim()
                    is VoiceInput.State.Finishing -> v.text
                    else -> ""
                }
                val lines = when {
                    s.error != null -> wrap("<${s.error}>")
                    v is VoiceInput.State.Failed -> wrap("<${v.message}>")
                    s.sending || v is VoiceInput.State.Finishing -> wrap(said) + "<送っています>"
                    v == VoiceInput.State.Idle -> listOf("<タップして声で指示>")
                    v == VoiceInput.State.Connecting -> listOf("<つないでいます>")
                    said.isEmpty() -> listOf(if (v is VoiceInput.State.Listening) "<聞いています。話してください>" else "<一時停止中>")
                    else -> wrap(said).takeLast(layout.rows)
                }
                val hint = when (v) {
                    is VoiceInput.State.Listening -> "<タップ:一時停止 長押し:送る 2回:やめる>"
                    is VoiceInput.State.Paused -> "<タップ:続けて話す 長押し:送る 2回:やめる>"
                    is VoiceInput.State.Failed -> "<タップ:もう一度 2回:戻る>"
                    else -> "<2回:戻る>"
                }
                listOf(title) + pad(lines) + hint
            }
            is Screen.Progress -> {
                val p = service.repo.project(s.projectId) ?: return page("SABERA Creator", emptyList(), 0, "")
                val l = live[p.id]
                val lines = if (l != null) {
                    listOf(
                        "<" + (l.phase?.label ?: "準備しています") + ">",
                        "やりとり ${l.turns}/${Agent.MAX_TURNS}",
                    ) + l.log.takeLast(2)
                } else {
                    val last = p.chat.lastOrNull()
                    if (last?.role == "assistant") listOf("<できました>") + wrap(last.text).take(layout.rows - 1)
                    else listOf("<" + (last?.text ?: "") + ">")
                }
                val hint = if (l == null && p.publishedVersion != null) "<長押し:起動 2回:戻る>" else "<2回:戻る>"
                listOf(p.name) + pad(lines) + hint
            }
        }
    }

    private fun page(title: String, items: List<String>, cursor: Int, hint: String): List<String> {
        // カーソルのまわりの行だけ出す
        val n = layout.rows
        val start = (cursor - n + 1).coerceAtLeast(0).coerceAtMost((items.size - n).coerceAtLeast(0))
        val rows = items.drop(start).take(n).mapIndexed { i, t -> (if (start + i == cursor) "▶ " else "　") + t }
        return listOf(title) + pad(rows) + hint
    }

    private fun pad(rows: List<String>) = (rows + List(layout.rows) { "" }).take(layout.rows)

    private fun wrap(text: String): List<String> = wrapToWidth(text.replace("\n", " "), layout.width)

    internal fun render() {
        val c = commands() ?: return
        val f = frame().map { cut(it, layout.width) }
        val prev = lastFrame
        lastFrame = f
        if (prev == f) return
        if (prev == null) {
            c.sendCanvas(listOf(element(0, f[0])))
            for (i in 1 until f.size) c.sendCanvasElements(listOf(element(i, f[i])))
        } else {
            f.forEachIndexed { i, t ->
                if (prev.getOrNull(i) != t) {
                    if (i == 0) c.sendCanvasElements(listOf(element(0, t))) else c.sendCanvasElements(listOf(element(i, t)))
                }
            }
        }
    }

    private fun element(i: Int, text: String): CommandManager.CanvasElement {
        val l = layout
        // 見出しを置く場所が無いほど狭いときは、見出しを空にする
        val t = if (i == 0 && !l.heading) "" else text
        return CommandManager.CanvasElement(id = i, x = l.x, y = l.y(i), width = l.width, height = BOX_HEIGHT, text = t)
    }

    /**
     * 置き方。見える範囲（キャンバスの座標）の中に、見出し・rows 行・案内を置く。
     * y(0): 見出し、y(1..rows): 行、y(rows + 1): 案内
     */
    data class Layout(val x: Int, val width: Int, val heading: Boolean, val headingY: Int, val rowsTop: Int, val pitch: Int, val rows: Int, val hintY: Int) {
        fun y(i: Int): Int = when {
            i == 0 -> headingY
            i == rows + 1 -> hintY
            else -> rowsTop + (i - 1) * pitch
        }
    }

    companion object {
        /** グラスを使うときの名前（host.glasses.claim に渡す） */
        const val OWNER = "plugin-maker-app"
        /** 行の数の上限（一覧で一度に見せる項目の数） */
        const val MAX_ROWS = 5
        /** 1 回の送信 190 バイトから見出し（5 + 12 バイト）を引いた分より少し短く */
        const val MAX_TEXT_BYTES = 170

        // ---- 置き場所（キャンバスの座標）----
        // キャンバス 576×360 のうちグラスで見える範囲は、グラスの設定（表示の高さ・距離）で変わる（sabase の GlassSettings）。
        // 文字は 1 行の高さ 38px、字の上端は箱の y + 7 前後、下端は y + 31（g などは y + 36）。
        // 箱の高さ h のとき y + h + 8 までが描かれ、折り返した 2 行目は y + 45 から描かれる。
        // h = 30 にすると 1 行目は全部見え、2 行目はまったく見えない（次の行に重ならない）。
        const val BOX_HEIGHT = 30
        /** 設定を読めないときの見える範囲。表示の高さ 90・距離 27 の設定で見える 576×330 に収める（安全側） */
        val FALLBACK_VISIBLE = VisibleCanvas(0, 0, 576, 330, "fallback")

        /**
         * 見える範囲に合わせた置き方。見出しは上端、案内は下端から 10px 空けたところ（字の下端 + 10）、
         * そのあいだに行を最大 [MAX_ROWS] 行（行の間隔 46〜52px）。狭くても案内と 1 行は置く（見出しは省く）
         */
        fun layoutFor(v: VisibleCanvas): Layout {
            val top = v.y
            val bottom = v.y + v.height - 1
            var hintY = bottom - 10 - 36
            var heading = true
            var rowsTop = top + 46
            var avail = hintY - 46 - rowsTop
            if (avail < 0) {
                heading = false
                rowsTop = top
                avail = maxOf(0, hintY - 46 - rowsTop)
                hintY = maxOf(hintY, rowsTop + 46)
            }
            val rows = minOf(MAX_ROWS, avail / 46 + 1)
            val pitch = if (rows > 1) minOf(52, avail / (rows - 1)) else 46
            return Layout(v.x, v.width, heading, top, rowsTop, pitch, rows, hintY)
        }

        // ---- 文字の幅 ----
        // 全角（ASCII 以外）は 28px（1 行に 20 字）。ASCII は字ごとに違う（下の表。空白から ~ まで）。
        // 英字の単語は途中で折り返さず単語ごと次の行に送られるので、1 行に収まる幅で切る。
        private val ASCII_WIDTH = intArrayOf(
            6, 9, 13, 15, 15, 25, 19, 7, 9, 9, 13, 15, 7, 9, 7, 11, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 7, 7, 15, 15, 15, 13,
            26, 17, 18, 17, 19, 16, 15, 19, 20, 8, 15, 18, 15, 22, 20, 20, 17, 20, 17, 16, 16, 20, 16, 24, 16, 14, 16, 9, 11, 9, 15, 15,
            16, 15, 17, 14, 17, 15, 9, 15, 17, 7, 7, 15, 7, 25, 17, 16, 17, 17, 10, 13, 10, 17, 14, 22, 13, 14, 13, 9, 7, 9, 15,
        )
        private const val WIDE = 28

        fun charWidth(c: Char): Int = if (c.code in 32..126) ASCII_WIDTH[c.code - 32] else WIDE

        fun textWidth(s: String): Int = s.sumOf { charWidth(it) }

        /** 幅 width の 1 行に収まるよう切る（はみ出すなら末尾を「…」に） */
        fun fitLine(s: String, width: Int = 576): String {
            if (textWidth(s) <= width) return s
            var t = s
            while (t.isNotEmpty() && textWidth(t) + WIDE > width) t = t.dropLast(1)
            return "$t…"
        }

        /** 幅 width ごとに分ける（声の画面などで、何行かに分けて出すとき） */
        fun wrapToWidth(s: String, width: Int = 576): List<String> {
            val out = mutableListOf<String>()
            val line = StringBuilder()
            var w = 0
            for (c in s) {
                val cw = charWidth(c)
                if (w + cw > width && line.isNotEmpty()) {
                    out += line.toString()
                    line.clear()
                    w = 0
                }
                line.append(c)
                w += cw
            }
            if (line.isNotEmpty()) out += line.toString()
            return out
        }

        fun cut(s: String, width: Int = 576): String {
            val t = fitLine(s, width)
            if (t.encodeToByteArray().size <= MAX_TEXT_BYTES) return t
            var u = t
            while (u.isNotEmpty() && (u + "…").encodeToByteArray().size > MAX_TEXT_BYTES) u = u.dropLast(1)
            return "$u…"
        }
    }
}
