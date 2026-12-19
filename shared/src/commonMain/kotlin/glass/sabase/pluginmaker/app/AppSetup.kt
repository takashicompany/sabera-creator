package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.BuiltInKeys
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.PluginMakerConfig
import glass.sabase.pluginmaker.agent.ClaudeApi

/**
 * Android と iOS で同じ、sabase-plugin-maker の作り方。
 * @param builtInClaude / builtInSpeechmatics アプリに内蔵したキー（ビルドのときに入る。無ければ空）
 * @param claudeOverride デバッグ版だけの台本の Claude（リリース版は null）
 */
fun makePluginMaker(builtInClaude: String, builtInSpeechmatics: String, claudeOverride: ((String) -> ClaudeApi?)?): PluginMaker =
    PluginMaker(
        PluginMakerConfig(
            builtInKeys = BuiltInKeys(
                claude = builtInClaude.ifEmpty { null },
                speechmatics = builtInSpeechmatics.ifEmpty { null },
            ),
            claudeOverride = claudeOverride,
            // このアプリは、プラグインの中で 2 回タップしたらプラグインを閉じる（PluginMakerApp）
            doubleTapClosesPlugin = true,
            // 送ったプロンプトの記録は、sabase のデータの隣（アプリの中）の plugin-maker-app/prompt-log/<プラグイン> に置く
            promptLogDir = { h -> (h.dataDir.parent ?: h.dataDir) / "plugin-maker-app" / "prompt-log" },
        ),
    )
