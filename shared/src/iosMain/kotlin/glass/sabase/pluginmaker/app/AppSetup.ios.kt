package glass.sabase.pluginmaker.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.ComposeUIViewController
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.runtime.SabaseExtension
import platform.UIKit.UIViewController

@Composable
internal actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

private var instance: PluginMaker? = null

/** Swift から: Sabase.setUp(extensions: [PluginMakerIosKt.makePluginMakerExtension()]) */
fun makePluginMakerExtension(): SabaseExtension = instance ?: makePluginMaker(
    builtInClaude = GeneratedKeys.CLAUDE,
    builtInSpeechmatics = GeneratedKeys.SPEECHMATICS,
    claudeOverride = IosBuildHooks.claudeOverride,
).also { instance = it }

/** Swift から: アプリの画面（Sabase.setUp のあとに呼ぶ）。グラスの表示もここで始める */
fun PluginMakerViewController(): UIViewController {
    val pm = instance ?: error("makePluginMakerExtension と Sabase.setUp を先に呼ぶ")
    PluginMakerAppState.startGlasses(pm)
    return ComposeUIViewController { PluginMakerApp(pm) }
}

/** Swift から: 起動の引数に -pmAutopilot（台本）か -pmAutopilotReal（内蔵のキー）があれば、動作確認の自動操作をする（デバッグ版だけ） */
fun runDebugAutopilot(arguments: List<String>) {
    val pm = instance ?: return
    IosBuildHooks.autopilot(pm, PluginMakerAppState.nav(pm), arguments)
}
