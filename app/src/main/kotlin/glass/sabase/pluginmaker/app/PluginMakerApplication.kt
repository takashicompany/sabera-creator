package glass.sabase.pluginmaker.app

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import glass.sabase.platform.SabaseAndroid
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.runtime.SabaseOptions

/** sabase を始め、sabase-plugin-maker を拡張として渡す。グラスの表示もここで始める */
class PluginMakerApplication : Application() {
    lateinit var pluginMaker: PluginMaker
        private set

    override fun onCreate() {
        super.onCreate()
        // URL のプラグインに http://localhost・http://127.0.0.1 を使えるのはデバッグ版だけ
        UrlPluginRules.allowLocalHttp = BuildConfig.DEBUG
        pluginMaker = makePluginMaker(
            // ビルドのときに secrets.properties のファイルから入る（無ければ空 = はじめの設定を出す）
            builtInClaude = BuildConfig.BUILT_IN_CLAUDE_KEY,
            builtInSpeechmatics = BuildConfig.BUILT_IN_SPEECHMATICS_KEY,
            claudeOverride = BuildHooks.claudeOverride,
        )
        // WebView を PC から調べられる・グラスの表示を PC に写す・グラスの画面を撮るのはデバッグ版だけ
        val options = SabaseOptions(
            webDebugging = BuildConfig.DEBUG,
            wrapGlassLink = BuildHooks.wrapGlassLink(this),
            screenCapture = BuildHooks.screenCapture,
        )
        SabaseAndroid.start(this, extensions = listOf(pluginMaker), options = options)
        PluginMakerAppState.startGlasses(pluginMaker)
    }
}

/** アプリの画面 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SabaseAndroid.attach(this)
        PluginTransfer.share = AndroidShare(this)
        AndroidShare.handleIntent(this, intent)
        val pm = (application as PluginMakerApplication).pluginMaker
        setContent { PluginMakerApp(pm) }
        BuildHooks.onActivityCreated(this, pm, PluginMakerAppState.nav(pm))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        AndroidShare.handleIntent(this, intent)
    }

    override fun onDestroy() {
        if ((PluginTransfer.share as? AndroidShare)?.isFor(this) == true) PluginTransfer.share = null
        super.onDestroy()
    }

    @Deprecated("Use Activity Result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (SabaseAndroid.onActivityResult(requestCode, resultCode, data)) return
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }
}
