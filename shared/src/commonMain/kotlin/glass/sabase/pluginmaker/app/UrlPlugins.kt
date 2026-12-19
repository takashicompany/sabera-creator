package glass.sabase.pluginmaker.app

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.random.Random

/**
 * URL のプラグイン（Web のページを自分の持ちプラグインとして一覧に置いたもの）。
 * 起動すると、その URL の出どころで動く（Claude で作ったプラグインの保存データは見えない）。
 */
@Serializable
data class UrlPlugin(val id: String, val name: String, val url: String, val addedAt: Long)

/** URL のプラグインに使える URL かを決める */
object UrlPluginRules {
    /** デバッグ版だけ true（http://localhost・http://127.0.0.1 を許す。adb reverse で PC の開発サーバーを開くため） */
    var allowLocalHttp: Boolean = false

    sealed interface Checked {
        data class Ok(val url: String, val host: String) : Checked
        data class Bad(val reason: String) : Checked
    }

    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1")

    fun check(input: String, allowLocalHttp: Boolean = this.allowLocalHttp): Checked {
        val t = input.trim()
        if (t.isEmpty()) return Checked.Bad("URL を入れてください")
        if (t.any { it.isWhitespace() || it.code < 0x20 }) return Checked.Bad("URL に空白が入っています")
        val withScheme = if (t.contains("://")) t else "https://$t"
        val i = withScheme.indexOf("://")
        val scheme = withScheme.substring(0, i).lowercase()
        val rest = withScheme.substring(i + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, end)
        if (authority.contains('@')) return Checked.Bad("ユーザー名やパスワードの入った URL は使えません")
        val host = (if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')).lowercase()
        val port = if (authority.startsWith("[")) authority.substringAfter("]", "").removePrefix(":") else authority.substringAfter(':', "")
        if (host.isEmpty() || host.startsWith(".") || host.endsWith(".")) return Checked.Bad("URL のホスト名が読めません")
        if (port.isNotEmpty() && (port.toIntOrNull() ?: -1) !in 1..65535) return Checked.Bad("URL のポート番号が読めません")
        // sabase のプラグインの出どころ（*.invalid）を開くと、そのプラグインのファイルと保存データに触れてしまう
        if (host.endsWith(".invalid") || host == "invalid") return Checked.Bad("この URL は使えません（アプリの中のプラグイン用の名前です）")
        when (scheme) {
            "https" -> Unit
            "http" -> if (host !in LOCAL_HOSTS) {
                return Checked.Bad("https の URL だけ追加できます（http は通信が暗号化されないため）")
            } else if (!allowLocalHttp) {
                return Checked.Bad("http://localhost はデバッグ版だけで使えます。https の URL を入れてください")
            }
            else -> return Checked.Bad("https の URL だけ追加できます（$scheme: は使えません）")
        }
        val path = rest.substring(end)
        val normalized = "$scheme://${authority.lowercase()}" + (if (path.isEmpty()) "/" else path)
        return Checked.Ok(normalized, host)
    }

    /** URL のホスト名（名前が無いときに使う） */
    fun hostOf(url: String): String = (check(url, allowLocalHttp = true) as? Checked.Ok)?.host ?: url
}

/** URL のプラグインの一覧（アプリの中のファイル 1 つに保存する。アプリを閉じても残る） */
class UrlPluginRepository(
    private val fs: FileSystem,
    private val file: Path,
    private val clock: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val serializer = ListSerializer(UrlPlugin.serializer())
    private val state = MutableStateFlow(load())

    val plugins: StateFlow<List<UrlPlugin>> = state

    fun get(id: String): UrlPlugin? = state.value.firstOrNull { it.id == id }

    fun add(name: String, url: String): UrlPlugin {
        val p = UrlPlugin(newId(), name, url, clock())
        save(state.value + p)
        return p
    }

    fun update(id: String, name: String, url: String) {
        save(state.value.map { if (it.id == id) it.copy(name = name, url = url) else it })
    }

    fun remove(id: String) {
        save(state.value.filterNot { it.id == id })
    }

    private fun newId(): String {
        while (true) {
            val id = "u" + Random.nextLong().toULong().toString(16)
            if (get(id) == null) return id
        }
    }

    private fun load(): List<UrlPlugin> = try {
        if (fs.exists(file)) json.decodeFromString(serializer, fs.read(file) { readUtf8() }) else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun save(list: List<UrlPlugin>) {
        file.parent?.let { fs.createDirectories(it) }
        // 書いている途中で落ちても前の一覧が残るよう、別のファイルに書いてから入れ替える
        val tmp = file.parent!! / (file.name + ".tmp")
        fs.write(tmp) { writeUtf8(json.encodeToString(serializer, list)) }
        fs.atomicMove(tmp, file)
        state.value = list
    }
}

/** ページの題名（<title>）を取る。取れなければ null。先頭の 64KB だけ読む */
internal suspend fun fetchPageTitle(url: String): String? = withTimeoutOrNull(8000) {
    try {
        HttpClient { install(HttpTimeout) { requestTimeoutMillis = 7000 } }.use { client ->
            client.prepareGet(url).execute { res ->
                if (res.status.value >= 400) return@execute null
                val ch = res.bodyAsChannel()
                val buf = ByteArray(64 * 1024)
                var n = 0
                while (n < buf.size) {
                    val r = ch.readAvailable(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
                titleOf(buf.copyOf(n).decodeToString())
            }
        }
    } catch (e: Exception) {
        null
    }
}

/** HTML の <title> の中身（空白をまとめ、よく使う文字参照を戻す） */
internal fun titleOf(html: String): String? {
    val m = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html) ?: return null
    val t = m.groupValues[1]
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("\\s+"), " ").trim()
    return t.take(80).ifEmpty { null }
}
