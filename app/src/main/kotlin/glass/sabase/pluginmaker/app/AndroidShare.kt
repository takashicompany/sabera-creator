package glass.sabase.pluginmaker.app

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.File

/**
 * Android の共有の画面とファイルの選択（PluginTransfer.share）。
 * 共有する zip はアプリの cache の shared/ に置き、FileProvider で渡す（毎回作り直す）。
 */
internal class AndroidShare(private val activity: ComponentActivity) : AppShare {
    private val picker: ActivityResultLauncher<Array<String>> =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) receive(activity, uri) }

    fun isFor(a: ComponentActivity) = a === activity

    override suspend fun shareFile(fileName: String, write: (BufferedSink) -> Unit) =
        share(fileName, "application/zip", "プラグインを共有", write)

    override suspend fun shareTextFile(fileName: String, text: String) =
        share(fileName, "text/plain", "送ったプロンプトを共有") { it.writeUtf8(text) }

    private suspend fun share(fileName: String, mime: String, title: String, write: (BufferedSink) -> Unit) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(activity.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, fileName)
            try {
                f.sink().buffer().use { write(it) }
            } catch (e: Throwable) {
                f.delete()
                throw e
            }
            f
        }
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, title))
    }

    override fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        activity.startActivity(Intent.createChooser(send, "URL を共有"))
    }

    override fun pickPluginZip() {
        picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }

    companion object {
        /** ほかのアプリから開かれた・送られた zip を受け取る（ACTION_VIEW / ACTION_SEND） */
        fun handleIntent(activity: ComponentActivity, intent: Intent?) {
            val uri: Uri? = when (intent?.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                else -> null
            }
            if (uri != null) {
                receive(activity, uri)
                // 同じ intent で 2 回取り込まない（画面の作り直しなど）
                intent?.action = null
            }
        }

        /** ほかのアプリのファイルを、いったんアプリの cache に写してから読む（大きくても読み手の都合で途中で止まらないように）。メインスレッドの外で行う */
        private fun receive(activity: ComponentActivity, uri: Uri) {
            PluginTransfer.incoming.value = PluginTransfer.Incoming.Reading
            activity.lifecycleScope.launch(Dispatchers.IO) {
                val tmp = File(activity.cacheDir, "incoming.zip")
                try {
                    val input = activity.contentResolver.openInputStream(uri)
                    if (input == null) {
                        PluginTransfer.failed("ファイルを読めませんでした")
                        return@launch
                    }
                    input.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                    PluginTransfer.receive(tmp.readBytes())
                } catch (e: OutOfMemoryError) {
                    PluginTransfer.failed("メモリが足りないので読めませんでした。ファイルの小さいプラグインにしてください。")
                } catch (e: java.io.IOException) {
                    PluginTransfer.failed("ファイルを読めませんでした。端末の空きが足りない可能性があります（${e.javaClass.simpleName}）")
                } catch (e: Exception) {
                    PluginTransfer.failed("ファイルを読めませんでした（${e.javaClass.simpleName}）")
                } finally {
                    tmp.delete()
                }
            }
        }
    }
}
