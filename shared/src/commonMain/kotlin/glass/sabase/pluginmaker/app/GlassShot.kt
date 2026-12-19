package glass.sabase.pluginmaker.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** グラスの画面の絵（640×480、1 画素 1 バイトの緑の明るさ）を見せる・端末の写真に保存する・共有する */
internal interface GlassShotStore {
    fun image(pixels: ByteArray): ImageBitmap

    /** 端末の写真に保存して、その場所（共有に使う）を返す。保存できなければ例外 */
    suspend fun save(pixels: ByteArray): String

    fun share(saved: String)
}

/** この端末で使える保存先（無ければ null。ボタンを出さない） */
@Composable
internal expect fun rememberGlassShotStore(): GlassShotStore?

private sealed interface ShotResult {
    class Saved(val image: ImageBitmap, val saved: String) : ShotResult
    class Failed(val reason: String) : ShotResult
}

private const val SHOT_W = 640
private const val SHOT_H = 480
private const val SHOT_TIMEOUT_MS = 20_000L

/** グラスの画面を撮るボタン（上の題名の行の右端に置く）。グラスが未接続・一時停止中のときは押せない */
@Composable
internal fun GlassShotButton() {
    val host = PluginMakerAppState.host ?: return
    val conn = host.connection ?: return
    val store = rememberGlassShotStore() ?: return
    val client by conn.client.collectAsState()
    val paused by conn.isPaused.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ShotResult?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(
        enabled = client != null && !paused && !busy,
        onClick = {
            val c = client ?: return@TextButton
            busy = true
            scope.launch {
                result = try {
                    val px = withTimeout(SHOT_TIMEOUT_MS) { conn.commandsFor(c).captureScreenshot() }
                    when {
                        px == null -> ShotResult.Failed("グラスの表示が安定せず撮れませんでした。表示が止まっているときに撮り直してください。")
                        px.size != SHOT_W * SHOT_H -> ShotResult.Failed("グラスから届いた絵の大きさが違います（${px.size} バイト）。")
                        else -> ShotResult.Saved(store.image(px), store.save(px))
                    }
                } catch (e: TimeoutCancellationException) {
                    ShotResult.Failed("時間切れです（${SHOT_TIMEOUT_MS / 1000} 秒待っても返事がありません）。")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ShotResult.Failed(e.message ?: "撮れませんでした。")
                } finally {
                    busy = false
                }
            }
        },
    ) { Text(if (busy) "撮影中…" else "撮る") }

    when (val r = result) {
        null -> Unit
        is ShotResult.Saved -> AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("グラスの画面") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(r.image, contentDescription = "グラスの画面", modifier = Modifier.fillMaxWidth().aspectRatio(SHOT_W / SHOT_H.toFloat()))
                    Text("保存しました（写真の Pictures/SABERA Creator）")
                }
            },
            confirmButton = { TextButton(onClick = { store.share(r.saved) }) { Text("共有") } },
            dismissButton = { TextButton(onClick = { result = null }) { Text("閉じる") } },
        )
        is ShotResult.Failed -> AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("撮れませんでした") },
            text = { Text(r.reason) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("閉じる") } },
        )
    }
}
