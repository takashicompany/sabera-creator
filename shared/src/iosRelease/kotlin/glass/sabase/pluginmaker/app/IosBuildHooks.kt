package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.agent.ClaudeApi

/** リリース版: デバッグ用のものは入らない */
internal object IosBuildHooks {
    val claudeOverride: ((String) -> ClaudeApi?)? = null
    fun autopilot(pm: PluginMaker, nav: AppNav, arguments: List<String>) = Unit
}
