package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.agent.ClaudeApi
import glass.sabase.pluginmaker.agent.KeyCheck
import glass.sabase.pluginmaker.agent.StreamEvent
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * デバッグ版だけに入るもの（リリース版には入らない。Android は src/debug、iOS は Xcode の Debug 構成のときだけ shared に入る）。
 * - はじめの設定でキーに「debug-scripted」と入れると、本物の Claude の代わりに台本どおりに答える Claude を使う
 * - 動作確認用の自動操作。外のアプリからは動かせない（Android は run-as でアプリの中に置いた印のファイル、iOS はデバッグ版の起動引数）
 */
object DebugSupport {
    const val SCRIPTED_KEY = "debug-scripted"

    fun claudeOverride(): (String) -> ClaudeApi? = { key -> if (key == SCRIPTED_KEY) ScriptedClaudeApi() else null }

    /** 自動操作: 台本の Claude（real=false）か内蔵のキーの本物の Claude（real=true。安いモデル）でプラグインを作り、一覧に出して起動する */
    suspend fun autopilot(pm: PluginMaker, nav: AppNav, real: Boolean) {
        val svc = pm.service
        log("start needsSetup=${svc.keys.value.needsSetup}")
        delay(8_000)
        log("setup-visible")
        delay(8_000)
        if (svc.keys.value.needsSetup) {
            val check = svc.checkClaudeKey(SCRIPTED_KEY)
            log("key-check $check")
            svc.setClaudeKey(SCRIPTED_KEY)
            svc.finishSetup()
        }
        if (real) svc.setModel("claude-haiku-5-5")
        log("model ${svc.settings.value.model}")
        nav.home()
        log("home")
        delay(6_000)
        val p = svc.createProject()
        nav.go(AppScreen.Chat(p.id))
        val err = svc.send(p.id, "タップした回数をグラスに表示するカウンターを作って。スマホの画面には host を表示して。")
        log("sent err=$err")
        while (svc.repo.project(p.id)?.runningJobId != null) delay(500)
        val done = svc.repo.project(p.id)!!
        val job = svc.repo.jobsOf(p.id).lastOrNull()
        log("done versions=${done.versions.size} model=${job?.model} cost=${done.costUsd} last=${done.chat.lastOrNull()?.text?.take(80)}")
        delay(8_000)
        nav.home()
        log("list")
        delay(8_000)
        log("launch ${nav.launch(p.id)}")
        delay(10_000)
        log("launched")
    }

    fun log(s: String) = println("[pm-auto] $s")
}

/** 台本どおりに答える Claude（ファイルを書く → 試運転 → まとめ） */
class ScriptedClaudeApi : ClaudeApi {
    override suspend fun checkKey(): KeyCheck = KeyCheck.Ok

    override suspend fun createMessage(request: JsonObject, onEvent: (StreamEvent) -> Unit): JsonObject {
        val messages = request["messages"]!!.jsonArray
        val turns = messages.count { it.jsonObject["role"]?.jsonPrimitive?.contentOrNull == "assistant" }
        val lastResult = messages.last().jsonObject["content"]?.jsonArray?.firstOrNull()?.jsonObject
        if (lastResult?.get("type")?.jsonPrimitive?.contentOrNull == "tool_result") {
            val text = lastResult["content"]?.jsonArray?.joinToString("\n") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "" }
            println("[pm-debug] tool result (turn $turns):\n$text")
        }
        delay(700)
        onEvent(StreamEvent.BlockStart("thinking", null))
        delay(700)
        val content = when (turns) {
            0 -> listOf(
                text("カウンターを作ります。"),
                tool("toolu_create", "str_replace_based_edit_tool", buildJsonObject {
                    put("command", "create")
                    put("path", "index.html")
                    put("file_text", PLUGIN_HTML)
                }),
            )
            1 -> listOf(tool("toolu_run", "run_plugin", buildJsonObject {
                putJsonArray("steps") {
                    add(JsonPrimitive("tap"))
                    add(JsonPrimitive("tap"))
                    add(JsonPrimitive("hold"))
                }
            }))
            else -> listOf(text("タップするたびに数が 1 つ増え、グラスに表示するカウンターです。長押しで 0 に戻ります。（デバッグ用の台本の返事です）"))
        }
        content.forEach { b ->
            onEvent(StreamEvent.BlockStart(b["type"]!!.jsonPrimitive.content, b["name"]?.jsonPrimitive?.contentOrNull))
            delay(500)
        }
        return buildJsonObject {
            put("id", "msg_debug_$turns")
            put("type", "message")
            put("role", "assistant")
            put("model", request["model"]!!)
            put("content", JsonArray(content))
            put("stop_reason", if (turns < 2) "tool_use" else "end_turn")
            putJsonObject("usage") {
                put("input_tokens", 0)
                put("output_tokens", 0)
            }
        }
    }

    private fun text(t: String) = buildJsonObject {
        put("type", "text")
        put("text", t)
    }

    private fun tool(id: String, name: String, input: JsonObject) = buildJsonObject {
        put("type", "tool_use")
        put("id", id)
        put("name", name)
        put("input", input)
    }

    private fun kotlinx.serialization.json.JsonArrayBuilder.add(p: JsonPrimitive) = add(p as kotlinx.serialization.json.JsonElement)

    companion object {
        val PLUGIN_HTML = """
<!doctype html>
<html lang="ja"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>カウンター</title>
<style>body{font-family:sans-serif;padding:24px}#n{font-size:64px}#host{font-size:28px;color:#0a0}</style>
<script src="../../sdk/sabera.js"></script></head>
<body>
<h1>カウンター</h1>
<p id="host">host: ...</p>
<p id="n">0</p>
<p>グラスをタップすると 1 増えます。長押しで 0 に戻ります。</p>
<script>
let n = 0;
function show() {
  document.getElementById('n').textContent = String(n);
  sabera.sendEmptyScreenContent('カウント: ' + n);
}
sabera.ready().then((s) => {
  document.getElementById('host').textContent = 'host: ' + s.host;
  sabera.enterEmptyScreenPage();
  show();
});
sabera.on('gesture', (e) => {
  if (e.type === 'SINGLE_TAP') n++;
  if (e.type === 'HOLD') n = 0;
  show();
});
</script>
</body></html>
""".trimIndent()
    }
}
