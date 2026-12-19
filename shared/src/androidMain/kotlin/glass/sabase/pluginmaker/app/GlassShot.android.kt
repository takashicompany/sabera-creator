package glass.sabase.pluginmaker.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberGlassShotStore(): GlassShotStore? {
    val ctx = LocalContext.current
    return remember(ctx) { AndroidGlassShotStore(ctx) }
}

/** 端末の写真（Pictures/SABERA Creator）に PNG で保存する。MediaStore を使うので追加の権限は要らない */
private class AndroidGlassShotStore(private val ctx: Context) : GlassShotStore {
    private fun bitmap(px: ByteArray): Bitmap {
        val colors = IntArray(px.size) { (0xFF shl 24) or ((px[it].toInt() and 0xFF) shl 8) }
        return Bitmap.createBitmap(colors, 640, 480, Bitmap.Config.ARGB_8888)
    }

    override fun image(pixels: ByteArray): ImageBitmap = bitmap(pixels).asImageBitmap()

    override suspend fun save(pixels: ByteArray): String = withContext(Dispatchers.IO) {
        val resolver = ctx.contentResolver
        val name = "glass_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SABERA Creator")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("写真に保存できませんでした（保存先を作れない）。")
        try {
            resolver.openOutputStream(uri)?.use { bitmap(pixels).compress(Bitmap.CompressFormat.PNG, 100, it) }
                ?: throw IllegalStateException("写真に保存できませんでした（書き込めない）。")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        uri.toString()
    }

    override fun share(saved: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, Uri.parse(saved))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "グラスの画面を共有")
        if (ctx !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(chooser)
    }
}
