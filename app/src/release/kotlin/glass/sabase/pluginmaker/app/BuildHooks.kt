package glass.sabase.pluginmaker.app

import android.app.Activity
import android.app.Application
import glass.sabase.runtime.GlassLink
import kotlinx.coroutines.CoroutineScope
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.agent.ClaudeApi

/** リリース版: デバッグ用の台本の Claude・自動操作・グラスの表示を写す仕組み・グラスの画面の取得は入らない */
internal object BuildHooks {
    val claudeOverride: ((String) -> ClaudeApi?)? = null
    const val screenCapture = false
    fun wrapGlassLink(app: Application): ((GlassLink, CoroutineScope) -> GlassLink)? = null
    fun onActivityCreated(activity: Activity, pm: PluginMaker, nav: AppNav) = Unit
}
