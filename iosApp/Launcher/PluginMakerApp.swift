import SwiftUI
import SaberaAppSDK

/// SABERA Creator（iOS）: sabase を始めて sabase-plugin-maker を拡張として渡し、アプリの画面（shared の Compose）を出す
@main
struct PluginMakerApp: App {
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // 内蔵のキーはビルドのときに shared（Kotlin）に入る（secrets.properties があるときだけ）
        let pluginMaker = AppSetup_iosKt.makePluginMakerExtension()
        #if DEBUG
        // WebView を Mac の Safari から調べられるのはデバッグ版だけ
        Sabase.setUp(extensions: [pluginMaker], webDebugging: true)
        #else
        Sabase.setUp(extensions: [pluginMaker])
        #endif
    }

    var body: some Scene {
        WindowGroup {
            PluginMakerRootView().ignoresSafeArea()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Sabase.onAppActivated() }
        }
    }
}

struct PluginMakerRootView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        let vc = AppSetup_iosKt.PluginMakerViewController()
        #if DEBUG
        // 動作確認用の自動操作（起動の引数 -pmAutopilot / -pmAutopilotReal のときだけ）
        AppSetup_iosKt.runDebugAutopilot(arguments: CommandLine.arguments)
        #endif
        return vc
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
