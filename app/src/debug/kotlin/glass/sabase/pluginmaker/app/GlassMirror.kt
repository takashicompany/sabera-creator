package glass.sabase.pluginmaker.app

import app.jigglass.glass.CommandManager
import glass.sabase.bridge.GlassCommands
import glass.sabase.bridge.GlassEvent
import glass.sabase.bridge.HomeLayoutPlacement
import glass.sabase.bridge.ScreenCaptureException
import glass.sabase.runtime.GlassLink
import glass.sabase.runtime.GlassLinkStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue

/**
 * デバッグ版だけ: グラスへの表示の命令を、端末の localhost:[PORT] にも写す（Mac で `adb reverse` して見る）。
 * Mac 側は simulator/mirror/。受け手がいなくても黙って捨てる。送るのは別のスレッドで、表示の処理は待たない。
 *
 * - グラスにつながっているとき: 本物の命令をそのまま送り、同じ命令を写す
 * - 印のファイル files/pm-mirror-offline があるとき（エミュレーターなど）だけ、グラスが無くても「つながっている」ことにして
 *   命令を写す（グラスには何も送らない）。印が無ければ、未接続のときの振る舞いは変えない
 *
 * Mac 側からの依頼（同じつながりの逆向き。1 行 1 依頼の JSON。返事は {"kind":"reply","id",...}）:
 * - {"kind":"capture","id"}: グラスの実物の画面を撮る（sabase の GlassCommands.captureScreenshot。640×480、green8）
 * - {"kind":"gesture","id","type"}: グラスからそのジェスチャーが来たのと同じ扱いで、アプリとプラグインに流す（本物と併存）
 * - グラス無しで写している（上の印がある）ときだけ、印 files/pm-mirror-fake-capture もあれば、撮影は偽の画面（試験の模様）を返す。
 *   グラスにつながっているとき・印が無いときは偽の画面は返さない
 */
internal object GlassMirror {
    const val PORT = 8766
    private const val OFFLINE_MARKER = "pm-mirror-offline"
    private const val PORT_FILE = "pm-mirror-port"
    private const val FAKE_CAPTURE_MARKER = "pm-mirror-fake-capture"
    private const val CAPTURE_TIMEOUT_MS = 20_000L
    private val GESTURES = setOf("SINGLE_TAP", "DOUBLE_TAP", "HOLD")

    /** Mac 側から頼まれたジェスチャー（本物のグラスのジェスチャーに混ぜて流す） */
    private val injected = MutableSharedFlow<GlassEvent>(extraBufferCapacity = 16)

    fun wrap(filesDir: File, app: String): (GlassLink, CoroutineScope) -> GlassLink {
        Sender.app = app
        val offline = File(filesDir, OFFLINE_MARKER).exists()
        // 印 files/pm-mirror-port に番号があれば、そのポートへ送る（エミュレーターで別の受け手を試すとき）
        runCatching { File(filesDir, PORT_FILE).readText().trim().toInt() }.getOrNull()?.let { Sender.port = it }
        return { base, scope -> MirrorLink(base, scope, offline, filesDir) }
    }

    private class MirrorLink(private val base: GlassLink, private val scope: CoroutineScope, private val offline: Boolean, private val filesDir: File) : GlassLink {
        private var last: Pair<GlassCommands?, GlassCommands>? = null
        private val glassless = MirrorCommands(null)

        init {
            Sender.onRequest = { req -> scope.launch { handle(req) } }
        }

        override val status: StateFlow<GlassLinkStatus> = base.status
            .map { map(it, offline) }
            .stateIn(scope, SharingStarted.Eagerly, map(base.status.value, offline))

        private fun map(s: GlassLinkStatus, offline: Boolean): GlassLinkStatus {
            val r = if (offline && !s.connected) {
                GlassLinkStatus(glassless, connected = true, paused = false)
            } else {
                s.copy(commands = s.commands?.let { wrapped(it) })
            }
            Sender.link(s.connected, s.paused, glassless = offline && !s.connected)
            return r
        }

        /** 同じ命令の口には同じ包みを返す（sabase は口が変わったかで入力を付け直す） */
        private fun wrapped(c: GlassCommands): GlassCommands {
            last?.let { (k, v) -> if (k === c) return v }
            return MirrorCommands(c).also { last = c to it }
        }

        /** Mac 側からの依頼に答える（返事は Sender で送る） */
        private suspend fun handle(req: JsonObject) {
            val id = req["id"]?.jsonPrimitive?.longOrNull ?: return
            val r = runCatching {
                when (req["kind"]?.jsonPrimitive?.contentOrNull) {
                    "capture" -> capture()
                    "gesture" -> gesture(req["type"]?.jsonPrimitive?.contentOrNull)
                    else -> throw Failure("知らない依頼")
                }
            }
            val line = buildJsonObject {
                put("kind", "reply")
                put("id", id)
                r.onSuccess {
                    put("ok", true)
                    put("value", it)
                }.onFailure {
                    put("ok", false)
                    put("error", it.message ?: it.toString())
                }
            }.toString()
            Sender.reply(line)
        }

        private fun gesture(type: String?): JsonObject {
            if (type !in GESTURES) throw Failure("ジェスチャーの種類が違う（${GESTURES.joinToString(" / ")}）: $type")
            val s = base.status.value
            when {
                s.connected && s.paused -> throw Failure("グラスが一時停止中（他のアプリに譲っている）")
                !s.connected && !offline -> throw Failure("グラスが未接続（ジェスチャーを流す先が無い）")
            }
            injected.tryEmit(GlassEvent("gesture", buildJsonObject { put("type", type) }))
            return buildJsonObject { put("type", type) }
        }

        private suspend fun capture(): JsonObject {
            val s = base.status.value
            val t0 = System.currentTimeMillis()
            val (pixels, fake) = when {
                s.connected && s.paused -> throw Failure("グラスが一時停止中（他のアプリに譲っている）")
                s.connected -> {
                    val c = s.commands ?: throw Failure("グラスが未接続")
                    val px = try {
                        withTimeout(CAPTURE_TIMEOUT_MS) { c.captureScreenshot() }
                    } catch (e: TimeoutCancellationException) {
                        throw Failure("時間切れ（${CAPTURE_TIMEOUT_MS / 1000} 秒で返事が無い）")
                    } ?: throw Failure("グラスの表示が安定せず取れなかった（3 回試した）。止まった画面で取り直す")
                    px to false
                }
                // 偽の画面は、グラスにつながっていない・グラス無しで写す印がある・偽の画面の印がある、のときだけ
                offline && File(filesDir, FAKE_CAPTURE_MARKER).exists() -> fakeScreen() to true
                offline -> throw Failure("グラス無し（印 pm-mirror-offline で写しているだけ）なので、実物の画面は無い")
                else -> throw Failure("グラスが未接続")
            }
            if (pixels.size != SCREEN_W * SCREEN_H) throw Failure("画面のデータの大きさが ${pixels.size} バイト（640×480 = 307200 のはず）")
            return buildJsonObject {
                put("width", SCREEN_W)
                put("height", SCREEN_H)
                put("format", "green8")
                put("pixels", b64(pixels))
                put("tookMs", System.currentTimeMillis() - t0)
                put("fake", fake)
            }
        }
    }

    private class Failure(message: String) : Exception(message)

    private const val SCREEN_W = 640
    private const val SCREEN_H = 480

    /** 偽の画面（試験用の模様）。外周 1 画素は 255、上半分は横の濃淡（x*255/639）、下半分は 16 画素の市松（0 / 128） */
    private fun fakeScreen(): ByteArray = ByteArray(SCREEN_W * SCREEN_H) { i ->
        val x = i % SCREEN_W
        val y = i / SCREEN_W
        val v = when {
            x == 0 || y == 0 || x == SCREEN_W - 1 || y == SCREEN_H - 1 -> 255
            y < SCREEN_H / 2 -> x * 255 / (SCREEN_W - 1)
            else -> if ((x / 16 + y / 16) % 2 == 0) 0 else 128
        }
        v.toByte()
    }

    /** 1 本のスレッドで localhost:PORT へ 1 行 1 命令（JSON）で送る。つながるたびに、これまでの命令を送り直す */
    private object Sender {
        /** 送るもの（命令の名前と 1 行。様子の知らせは名前が null） */
        private val queue = LinkedBlockingQueue<() -> Pair<String?, String>>(2000)
        private val history = ArrayDeque<Pair<String, String>>()
        private var historyBytes = 0L
        private const val MAX_HISTORY = 20_000
        private const val MAX_HISTORY_BYTES = 16L * 1024 * 1024
        private const val KEEP_FRAMES = 3
        /** Mac 側から依頼が来たとき（読むスレッドから呼ぶ） */
        @Volatile var port = PORT
        /** 名乗る名前（同じ端末の別のアプリも同じポートにつなぐので、Mac 側が見分ける） */
        @Volatile var app = ""

        @Volatile var onRequest: ((JsonObject) -> Unit)? = null
        @Volatile private var linkLine: String = """{"kind":"link","connected":false,"paused":false,"glassless":false}"""

        init {
            Thread(::loop, "pm-glass-mirror").apply { isDaemon = true }.start()
        }

        fun link(connected: Boolean, paused: Boolean, glassless: Boolean) {
            val line = buildJsonObject {
                put("kind", "link")
                put("connected", connected)
                put("paused", paused)
                put("glassless", glassless)
            }.toString()
            linkLine = line
            queue.offer { null to line }
        }

        /** 表示の処理を待たせないよう、JSON にするのも送るのもこのスレッドで。あふれたら捨てる */
        fun call(method: String, args: (JsonObjectBuilder.() -> Unit)?) {
            val t = System.currentTimeMillis()
            queue.offer {
                method to buildJsonObject {
                    put("kind", "call")
                    put("method", method)
                    put("t", t)
                    putJsonObject("args") { args?.invoke(this) }
                }.toString()
            }
        }

        /** 依頼の返事を送る（送り直しの履歴には入れない） */
        fun reply(line: String) {
            queue.offer { null to line }
        }

        /** Mac 側からの依頼を読む（つながりごとに 1 本。切れたら終わる） */
        private fun readRequests(reader: BufferedReader) {
            Thread({
                runCatching {
                    while (true) {
                        val l = reader.readLine() ?: break
                        val req = runCatching { Json.parseToJsonElement(l).jsonObject }.getOrNull() ?: continue
                        runCatching { onRequest?.invoke(req) }
                    }
                }
            }, "pm-glass-mirror-in").apply { isDaemon = true }.start()
        }

        private fun remember(method: String, line: String) {
            if (method.endsWith("AnimationFrame")) {
                // アニメーションのコマは、送り直しには最後の数コマだけあればよい
                var n = history.count { it.first == method }
                val it = history.iterator()
                while (n >= KEEP_FRAMES && it.hasNext()) {
                    val h = it.next()
                    if (h.first == method) {
                        it.remove()
                        historyBytes -= h.second.length
                        n--
                    }
                }
            }
            history.addLast(method to line)
            historyBytes += line.length
            while (history.size > MAX_HISTORY || historyBytes > MAX_HISTORY_BYTES) historyBytes -= history.removeFirst().second.length
        }

        private fun loop() {
            var out: BufferedOutputStream? = null
            var socket: Socket? = null
            var nextTry = 0L
            while (true) {
                val job = try {
                    queue.poll(1, java.util.concurrent.TimeUnit.SECONDS)
                } catch (e: InterruptedException) {
                    null
                }
                val item = job?.let { runCatching { it() }.getOrNull() }
                val line = item?.second
                item?.first?.let { remember(it, item.second) }
                try {
                    if (out == null) {
                        val now = System.currentTimeMillis()
                        if (now < nextTry) continue
                        nextTry = now + 2_000
                        val s = Socket()
                        socket = s
                        s.tcpNoDelay = true
                        s.connect(InetSocketAddress("127.0.0.1", port), 500)
                        // 受け手は最初に 1 行あいさつする。来なければ居ない（adb reverse だけで Mac 側が動いていないときなど）
                        s.soTimeout = 1_500
                        val reader = s.getInputStream().bufferedReader()
                        val hello = reader.readLine()
                        if (hello != HELLO) error("no mirror")
                        s.soTimeout = 0
                        val o = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                        // つながったら、まず受け手を空にしてから、これまでの命令とグラスの様子を送る
                        // 名乗る（依頼に答えられることも知らせる）。古い受け手は知らない行として捨てる
                        o.write((buildJsonObject { put("kind", "hello"); put("app", app); put("requests", true) }.toString() + "\n").toByteArray())
                        o.write("{\"kind\":\"reset\"}\n".toByteArray())
                        o.write((linkLine + "\n").toByteArray())
                        history.forEach { o.write((it.second + "\n").toByteArray()) }
                        o.flush()
                        out = o
                        readRequests(reader)
                    } else if (line != null) {
                        out.write((line + "\n").toByteArray())
                        if (queue.isEmpty()) out.flush()
                    } else {
                        // 何も無いときに受け手が居るかを確かめる（切れていれば書いたときに失敗する）
                        out.write("{\"kind\":\"ping\"}\n".toByteArray())
                        out.flush()
                    }
                } catch (e: Exception) {
                    runCatching { socket?.close() }
                    socket = null
                    out = null
                }
            }
        }

        private const val HELLO = "sabera-glass-mirror 1"
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun JsonObjectBuilder.image(width: Int, height: Int, grayscale: ByteArray) {
        put("width", width)
        put("height", height)
        put("grayscale", b64(grayscale))
    }

    private fun JsonObjectBuilder.box(x: Int, y: Int, width: Int, height: Int) {
        put("x", x)
        put("y", y)
        put("width", width)
        put("height", height)
    }

    private fun JsonObjectBuilder.elements(list: List<CommandManager.CanvasElement>) = putJsonArray("elements") {
        list.forEach { e ->
            add(
                buildJsonObject {
                    put("id", e.id)
                    box(e.x, e.y, e.width, e.height)
                    put("text", e.text)
                },
            )
        }
    }

    private fun texts(m: Map<Int, String>): JsonObject = buildJsonObject { m.forEach { (k, v) -> put(k.toString(), v) } }

    /**
     * 命令をグラス（target。null ならグラス無し）に送ってから、同じ命令を写す。
     * 引数の形はシミュレーターの sabera.js と同じ（画像は base64）。画像の配列は呼んだ側が使い回すかもしれないので写しを取る
     */
    private class MirrorCommands(private val target: GlassCommands?) : GlassCommands {
        override val events: Flow<GlassEvent> = merge(target?.events ?: emptyFlow(), injected)

        /** プラグインの sabera.captureScreenshot も中のつながりで撮れるように渡す（sabase の wrapGlassLink の決まり） */
        override suspend fun captureScreenshot(): ByteArray? =
            (target ?: throw ScreenCaptureException("グラス無しで写しているので、画面は取れない")).captureScreenshot()

        /** 設定は中のつながりで読み、読めた値をミラーにも流す（ミラーのページが表示の高さ・距離を合わせる） */
        override suspend fun readSettings(): JsonObject? {
            val s = target?.readSettings() ?: return null
            runCatching { Sender.call("glassSettings") { put("values", s) } }
            return s
        }

        private inline fun send(method: String, real: (GlassCommands) -> Unit, noinline args: (JsonObjectBuilder.() -> Unit)? = null) {
            target?.let(real)
            runCatching { Sender.call(method, args) }
        }

        override fun enterHomePage() = send("enterHomePage", { it.enterHomePage() })
        override fun enterEmptyScreenPage() = send("enterEmptyScreenPage", { it.enterEmptyScreenPage() })
        override fun enterImageDisplayPage() = send("enterImageDisplayPage", { it.enterImageDisplayPage() })
        override fun enterTeleprompterPage() = send("enterTeleprompterPage", { it.enterTeleprompterPage() })
        override fun enterTranslatePage() = send("enterTranslatePage", { it.enterTranslatePage() })
        override fun enterAiChatPage() = send("enterAiChatPage", { it.enterAiChatPage() })
        override fun enterNavigationPage() = send("enterNavigationPage", { it.enterNavigationPage() })
        override fun enterGlassAngleAdjustmentPage() = send("enterGlassAngleAdjustmentPage", { it.enterGlassAngleAdjustmentPage() })
        override fun enterImuDebugPage() = send("enterImuDebugPage", { it.enterImuDebugPage() })

        override fun sendEmptyScreenContent(content: String) =
            send("sendEmptyScreenContent", { it.sendEmptyScreenContent(content) }) { put("content", content) }

        override fun sendImage(width: Int, height: Int, grayscale: ByteArray) {
            val g = grayscale.copyOf()
            send("sendImage", { it.sendImage(width, height, grayscale) }) { image(width, height, g) }
        }

        override fun sendLayout(mode: CommandManager.LayoutMode, texts: Map<Int, String>) {
            val t = texts(texts)
            send("sendLayout", { it.sendLayout(mode, texts) }) {
                put("mode", mode.name)
                put("texts", t)
            }
        }

        override fun sendLayoutTexts(texts: Map<Int, String>) {
            val t = texts(texts)
            send("sendLayoutTexts", { it.sendLayoutTexts(texts) }) { put("texts", t) }
        }

        override fun closeLayout() = send("closeLayout", { it.closeLayout() })

        override fun sendCanvas(elements: List<CommandManager.CanvasElement>) {
            val l = elements.toList()
            send("sendCanvas", { it.sendCanvas(elements) }) { elements(l) }
        }

        override fun sendCanvasElements(elements: List<CommandManager.CanvasElement>) {
            val l = elements.toList()
            send("sendCanvasElements", { it.sendCanvasElements(elements) }) { elements(l) }
        }

        override fun sendCanvasImage(id: Int, x: Int, y: Int, width: Int, height: Int, grayscale: ByteArray) {
            val g = grayscale.copyOf()
            send("sendCanvasImage", { it.sendCanvasImage(id, x, y, width, height, grayscale) }) {
                put("id", id)
                put("x", x)
                put("y", y)
                image(width, height, g)
            }
        }

        override fun removeCanvasImage(id: Int) = send("removeCanvasImage", { it.removeCanvasImage(id) }) { put("id", id) }
        override fun clearCanvas() = send("clearCanvas", { it.clearCanvas() })
        override fun closeCanvas() = send("closeCanvas", { it.closeCanvas() })

        override fun startCanvasAnimation(x: Int, y: Int, width: Int, height: Int, intervalMs: Int) =
            send("startCanvasAnimation", { it.startCanvasAnimation(x, y, width, height, intervalMs) }) {
                box(x, y, width, height)
                put("intervalMs", intervalMs)
            }

        override fun sendCanvasAnimationFrame(width: Int, height: Int, grayscale: ByteArray) {
            val g = grayscale.copyOf()
            send("sendCanvasAnimationFrame", { it.sendCanvasAnimationFrame(width, height, grayscale) }) { image(width, height, g) }
        }

        override fun stopCanvasAnimation() = send("stopCanvasAnimation", { it.stopCanvasAnimation() })

        override fun sendTeleprompterContent(content: String, percent: Int?) =
            send("sendTeleprompterContent", { it.sendTeleprompterContent(content, percent) }) {
                put("content", content)
                if (percent != null) put("percent", percent)
            }

        override fun sendTeleprompterLine(text: String, percent: Int, scrollUp: Boolean) =
            send("sendTeleprompterLine", { it.sendTeleprompterLine(text, percent, scrollUp) }) {
                put("text", text)
                put("percent", percent)
                put("scrollUp", scrollUp)
            }

        override fun sendTeleprompterStatus(status: CommandManager.TeleprompterStatus, mode: CommandManager.TeleprompterMode) =
            send("sendTeleprompterStatus", { it.sendTeleprompterStatus(status, mode) }) {
                put("status", status.name)
                put("mode", mode.name)
            }

        override fun sendTeleprompterTime(time: String) =
            send("sendTeleprompterTime", { it.sendTeleprompterTime(time) }) { put("time", time) }

        override fun clearInscriptionText() = send("clearInscriptionText", { it.clearInscriptionText() })

        override fun sendTranslateLanguage(source: String, target: String) =
            send("sendTranslateLanguage", { it.sendTranslateLanguage(source, target) }) {
                put("source", source)
                put("target", target)
            }

        override fun sendTranslateContent(content: String) =
            send("sendTranslateContent", { it.sendTranslateContent(content) }) { put("content", content) }

        override fun sendAiChatLanguage(languageCode: String) =
            send("sendAiChatLanguage", { it.sendAiChatLanguage(languageCode) }) { put("languageCode", languageCode) }

        override fun sendAiChatSenderText(sender: CommandManager.AiChatSender, text: String, model: CommandManager.AiChatModel?) =
            send("sendAiChatSenderText", { it.sendAiChatSenderText(sender, text, model) }) {
                put("sender", sender.name)
                put("text", text)
                if (model != null) put("model", model.name)
            }

        override fun sendAiChatSenderStatus(
            sender: CommandManager.AiChatSender,
            status: CommandManager.AiChatStatus,
            model: CommandManager.AiChatModel?,
        ) = send("sendAiChatSenderStatus", { it.sendAiChatSenderStatus(sender, status, model) }) {
            put("sender", sender.name)
            put("status", status.name)
            if (model != null) put("model", model.name)
        }

        override fun sendAiChatText(text: String) = send("sendAiChatText", { it.sendAiChatText(text) }) { put("text", text) }

        override fun sendAiChatStatus(status: CommandManager.AiChatStatus) =
            send("sendAiChatStatus", { it.sendAiChatStatus(status) }) { put("status", status.name) }

        override fun clearAiChat() = send("clearAiChat", { it.clearAiChat() })

        override fun sendNaviLanguage(languageCode: String) =
            send("sendNaviLanguage", { it.sendNaviLanguage(languageCode) }) { put("languageCode", languageCode) }

        override fun sendNaviStatus(status: CommandManager.NaviStatus) =
            send("sendNaviStatus", { it.sendNaviStatus(status) }) { put("status", status.name) }

        override fun sendNavi(
            maneuverIcon: CommandManager.ManeuverIcon,
            instructionText: String,
            distanceText: String,
            estimatedArrivalText: String,
            timeAndDistanceText: String,
            bitmapWidth: Int?,
            bitmapHeight: Int?,
            grayscale: ByteArray?,
        ) {
            val g = grayscale?.copyOf()
            send(
                "sendNavi",
                {
                    it.sendNavi(maneuverIcon, instructionText, distanceText, estimatedArrivalText, timeAndDistanceText, bitmapWidth, bitmapHeight, grayscale)
                },
            ) {
                put("maneuverIcon", maneuverIcon.name)
                put("instructionText", instructionText)
                put("distanceText", distanceText)
                put("estimatedArrivalText", estimatedArrivalText)
                put("timeAndDistanceText", timeAndDistanceText)
                if (g != null && bitmapWidth != null && bitmapHeight != null) putJsonObject("map") { image(bitmapWidth, bitmapHeight, g) }
            }
        }

        override fun sendNaviLargeImage(width: Int, height: Int, grayscale: ByteArray) {
            val g = grayscale.copyOf()
            send("sendNaviLargeImage", { it.sendNaviLargeImage(width, height, grayscale) }) { image(width, height, g) }
        }

        override fun sendNaviCourse(courseDegrees: Double) =
            send("sendNaviCourse", { it.sendNaviCourse(courseDegrees) }) { put("courseDegrees", courseDegrees) }

        override fun sendMessage(name: String, title: String, time: Long, text: String) =
            send("sendMessage", { it.sendMessage(name, title, time, text) }) {
                put("name", name)
                put("title", title)
                put("time", time)
                put("text", text)
            }

        override fun syncNotificationCount(count: Int) =
            send("syncNotificationCount", { it.syncNotificationCount(count) }) { put("count", count) }

        override fun syncTime() = send("syncTime", { it.syncTime() })

        override fun syncWeather(type: CommandManager.WeatherType, value: Int) =
            send("syncWeather", { it.syncWeather(type, value) }) {
                put("type", type.name)
                put("value", value)
            }

        override fun requestHomeLayout() = send("requestHomeLayout", { it.requestHomeLayout() })

        override fun sendHomeLayout(placements: List<HomeLayoutPlacement>) {
            val l = placements.toList()
            send("sendHomeLayout", { it.sendHomeLayout(placements) }) {
                putJsonArray("placements") {
                    l.forEach { p ->
                        add(
                            buildJsonObject {
                                put("key", p.key)
                                put("x", p.x)
                                put("y", p.y)
                                put("visible", p.visible)
                            },
                        )
                    }
                }
            }
        }

        override fun resetHomeLayout() = send("resetHomeLayout", { it.resetHomeLayout() })
        override fun clearHomeLayoutContent() = send("clearHomeLayoutContent", { it.clearHomeLayoutContent() })

        override fun sendHomeLayoutImage(id: Int, x: Int, y: Int, width: Int, height: Int, grayscale: ByteArray) {
            val g = grayscale.copyOf()
            send("sendHomeLayoutImage", { it.sendHomeLayoutImage(id, x, y, width, height, grayscale) }) {
                put("id", id)
                put("x", x)
                put("y", y)
                image(width, height, g)
            }
        }

        override suspend fun transferHomeLayoutImage(id: Int, x: Int, y: Int, width: Int, height: Int, grayscale: ByteArray): Boolean {
            val g = grayscale.copyOf()
            val r = target?.transferHomeLayoutImage(id, x, y, width, height, grayscale) ?: true
            runCatching {
                Sender.call("transferHomeLayoutImage") {
                    put("id", id)
                    put("x", x)
                    put("y", y)
                    image(width, height, g)
                }
            }
            return r
        }

        override fun removeHomeLayoutImage(id: Int) = send("removeHomeLayoutImage", { it.removeHomeLayoutImage(id) }) { put("id", id) }

        override fun sendHomeLayoutText(id: Int, font: String, x: Int, y: Int, width: Int, height: Int, text: String) =
            send("sendHomeLayoutText", { it.sendHomeLayoutText(id, font, x, y, width, height, text) }) {
                put("id", id)
                put("font", font)
                box(x, y, width, height)
                put("text", text)
            }

        override fun removeHomeLayoutText(id: Int) = send("removeHomeLayoutText", { it.removeHomeLayoutText(id) }) { put("id", id) }

        override fun startHomeLayoutAnimation(x: Int, y: Int, width: Int, height: Int, intervalMs: Int) =
            send("startHomeLayoutAnimation", { it.startHomeLayoutAnimation(x, y, width, height, intervalMs) }) {
                box(x, y, width, height)
                put("intervalMs", intervalMs)
            }

        override suspend fun sendHomeLayoutAnimationFrame(width: Int, height: Int, grayscale: ByteArray, intervalMs: Int, maxBusyRetries: Int?): String {
            val g = grayscale.copyOf()
            val r = target?.sendHomeLayoutAnimationFrame(width, height, grayscale, intervalMs, maxBusyRetries) ?: "OK"
            runCatching {
                Sender.call("sendHomeLayoutAnimationFrame") {
                    image(width, height, g)
                    put("intervalMs", intervalMs)
                    if (maxBusyRetries != null) put("maxBusyRetries", maxBusyRetries)
                }
            }
            return r
        }

        override fun stopHomeLayoutAnimation() = send("stopHomeLayoutAnimation", { it.stopHomeLayoutAnimation() })

        override fun sendAdjust(status: CommandManager.AdjustStatus, imageType: CommandManager.AdjustImageType) =
            send("sendAdjust", { it.sendAdjust(status, imageType) }) {
                put("status", status.name)
                put("imageType", imageType.name)
            }

        override fun sendWakeupTiltThreshold(degrees: Int) =
            send("sendWakeupTiltThreshold", { it.sendWakeupTiltThreshold(degrees) }) { put("degrees", degrees) }

        override fun startImuData() = send("startImuData", { it.startImuData() })
        override fun stopImuData() = send("stopImuData", { it.stopImuData() })
        override fun openGlassMic() = send("openGlassMic", { it.openGlassMic() })
        override fun closeGlassMic() = send("closeGlassMic", { it.closeGlassMic() })
        override fun startMicStreaming() = send("startMicStreaming", { it.startMicStreaming() })
        override fun stopMicStreaming() = send("stopMicStreaming", { it.stopMicStreaming() })
        override fun requestSystemStatus() = send("requestSystemStatus", { it.requestSystemStatus() })
    }
}
