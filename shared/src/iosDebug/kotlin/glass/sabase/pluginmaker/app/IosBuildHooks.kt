package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.agent.ClaudeApi
import kotlinx.coroutines.launch

/** デバッグ版: 台本の Claude と自動操作（DebugSupport.kt） */
internal object IosBuildHooks {
    val claudeOverride: ((String) -> ClaudeApi?)? = DebugSupport.claudeOverride()

    fun autopilot(pm: PluginMaker, nav: AppNav, arguments: List<String>) {
        val real = "-pmAutopilotReal" in arguments
        if (!real && "-pmAutopilot" !in arguments) return
        pm.host.scope.launch { DebugSupport.autopilot(pm, nav, real) }
    }
}
