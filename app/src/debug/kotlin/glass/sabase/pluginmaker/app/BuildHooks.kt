package glass.sabase.pluginmaker.app

import android.app.Activity
import android.app.Application
import glass.sabase.runtime.GlassLink
import kotlinx.coroutines.CoroutineScope
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.agent.ClaudeApi
import kotlinx.coroutines.launch
import java.io.File

/**
 * デバッグ版だけ:
 * - キーに「debug-scripted」と入れると台本の Claude を使う（DebugSupport.kt）
 * - 動作確認の自動操作。アプリの中の印のファイルがあるときだけ動く（外のアプリからは置けない。
 *   adb shell run-as <applicationId> touch files/pm-autopilot（本物の Claude なら files/pm-autopilot-real）。動いたら消す）
 * - グラスへの表示の命令を端末の localhost:8766 にも写す。Mac 側から実物の画面の撮影・ジェスチャーの代行も頼める（GlassMirror.kt。Mac 側は simulator/mirror/）
 */
internal object BuildHooks {
    val claudeOverride: ((String) -> ClaudeApi?)? = DebugSupport.claudeOverride()

    /** グラスの画面の取得（sabase の SabaseOptions.screenCapture）。デバッグ版だけ有効（Mac のミラーから実物の画面を撮る） */
    const val screenCapture = true

    fun wrapGlassLink(app: Application): ((GlassLink, CoroutineScope) -> GlassLink)? = GlassMirror.wrap(app.filesDir, app.packageName)

    fun onActivityCreated(activity: Activity, pm: PluginMaker, nav: AppNav) {
        val dir = activity.filesDir
        val real = File(dir, "pm-autopilot-real")
        val scripted = File(dir, "pm-autopilot")
        val useReal = real.exists()
        if (!useReal && !scripted.exists()) return
        real.delete()
        scripted.delete()
        pm.host.scope.launch { DebugSupport.autopilot(pm, nav, useReal) }
    }
}
