package glass.sabase.pluginmaker.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.app.glasses.GlassesDisplay
import glass.sabase.runtime.RunningPlugin
import glass.sabase.runtime.urlPlugin
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** アプリの画面 */
sealed interface AppScreen {
    data object Home : AppScreen
    data object Setup : AppScreen
    data object Settings : AppScreen
    data object Notices : AppScreen
    data class Chat(val projectId: String) : AppScreen

    /** 新しいプラグインの会話（最初の依頼を送るまでプラグインは作らない） */
    data object NewChat : AppScreen
    data class History(val projectId: String) : AppScreen
    data class Files(val projectId: String) : AppScreen
    data class File(val projectId: String, val path: String) : AppScreen

    /** 送ったプロンプトの一覧と 1 件 */
    data class Prompts(val projectId: String) : AppScreen
    data class Prompt(val projectId: String, val recordId: String) : AppScreen
    data class Plugin(val plugin: RunningPlugin) : AppScreen
}

/** 画面の移り変わり（アプリが持つ）。グラスの表示とデバッグ用の自動操作からも使う */
class AppNav internal constructor(private val pm: PluginMaker, val urls: UrlPluginRepository) {
    internal val stack: SnapshotStateList<AppScreen> = mutableStateListOf(AppScreen.Home)

    val current: AppScreen get() = stack.last()

    /** 画面が移ったとき（グラスを同じ場面に合わせるのに使う） */
    internal var onChange: ((AppScreen) -> Unit)? = null

    private fun changed() {
        onChange?.invoke(stack.last())
    }

    fun go(s: AppScreen) {
        // プラグインの上にプラグインは重ねない（入れ替える）
        if (s is AppScreen.Plugin && stack.last() is AppScreen.Plugin) stack.removeAt(stack.lastIndex)
        stack.add(s)
        changed()
    }

    /** 今の画面を入れ替える（戻るで前の画面に戻らない） */
    fun replace(s: AppScreen) {
        stack[stack.lastIndex] = s
        changed()
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
        changed()
    }

    fun home() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        changed()
    }

    /** グラスの場面に合わせる。スマホだけの画面（設定など）とプラグインの画面にいるときは動かさない */
    internal fun followGlasses(s: GlassesDisplay.Screen) {
        val target: AppScreen = when (s) {
            is GlassesDisplay.Screen.Projects -> AppScreen.Home
            is GlassesDisplay.Screen.Menu -> AppScreen.Chat(s.projectId)
            is GlassesDisplay.Screen.Progress -> AppScreen.Chat(s.projectId)
            is GlassesDisplay.Screen.Voice -> s.projectId?.let { AppScreen.Chat(it) } ?: AppScreen.NewChat
            is GlassesDisplay.Screen.UrlMenu -> return
        }
        val cur = current
        when {
            cur == target -> Unit
            target == AppScreen.Home -> if (cur is AppScreen.Chat || cur is AppScreen.NewChat) home()
            cur is AppScreen.Chat || cur is AppScreen.NewChat -> replace(target)
            cur == AppScreen.Home -> go(target)
            else -> Unit
        }
    }

    /** 作ったプラグインを起動する（端末に保存した版が無ければ false） */
    fun launch(projectId: String): Boolean {
        val plugin = pm.host.storedPlugin(pm.service.storeId(projectId)) ?: return false
        go(AppScreen.Plugin(plugin))
        return true
    }

    /** URL のプラグインを起動する（無ければ false） */
    fun launchUrl(id: String): Boolean {
        val p = urls.get(id) ?: return false
        go(AppScreen.Plugin(urlPlugin(p.url, p.name)))
        return true
    }

    /** 動いているプラグインを閉じる */
    fun closePlugin() {
        if (stack.last() is AppScreen.Plugin) back()
    }
}

/** アプリ全体で 1 つ（グラスの表示や自動操作が画面と同じものを使う） */
object PluginMakerAppState {
    private var nav: AppNav? = null
    private var glasses: GlassesDisplay? = null

    /** グラスの画面を撮るボタンが使う */
    internal var host: glass.sabase.runtime.SabaseHost? = null
        private set

    fun nav(pm: PluginMaker): AppNav {
        host = pm.host
        return nav ?: AppNav(pm, urlRepository(pm)).also { nav = it }
    }

    /** URL のプラグインの一覧は、sabase のデータの隣（アプリの中）の plugin-maker-app/url-plugins.json に置く */
    private fun urlRepository(pm: PluginMaker): UrlPluginRepository {
        val h = pm.host
        val dir = (h.dataDir.parent ?: h.dataDir) / "plugin-maker-app"
        return UrlPluginRepository(h.fileSystem, dir / "url-plugins.json", { currentTimeMillis() })
    }

    /** グラスの表示を始める（アプリの開始で 1 回） */
    fun startGlasses(pm: PluginMaker) {
        if (glasses != null) return
        val n = nav(pm)
        val g = GlassesDisplay(pm, n)
        glasses = g
        // スマホとグラスは同じ場面にいる: 片方で場面が変わったら、もう片方も合わせる
        g.onSceneChanged = { n.followGlasses(it) }
        n.onChange = { g.follow(it) }
        g.start()
    }
}

/**
 * SABERA Creator のスマホの画面（Android と iOS で共通）。
 * プラグインがマイク・カメラ・位置を求めたら、利用者に確かめる（[PermissionDialog]）。
 */
@Composable
fun PluginMakerApp(pm: PluginMaker) {
    val nav = PluginMakerAppState.nav(pm)
    val permissions = androidx.compose.runtime.remember { PermissionAsker() }
    DisposableEffect(pm.host) {
        pm.host.permissionHandler = permissions
        onDispose { if (pm.host.permissionHandler === permissions) pm.host.permissionHandler = null }
    }
    LaunchedEffect(Unit) {
        if (pm.service.keys.value.needsSetup && nav.current == AppScreen.Home) nav.go(AppScreen.Setup)
    }
    MaterialTheme {
        PermissionDialog(permissions)
        ImportDialog(pm, nav)
        BackHandler(enabled = nav.stack.size > 1 && nav.current !is AppScreen.Plugin) { nav.back() }
        when (val s = nav.stack.last()) {
            AppScreen.Home -> HomeScreen(pm, nav)
            AppScreen.Setup -> SetupScreen(pm, nav)
            AppScreen.Settings -> SettingsScreen(pm, nav)
            AppScreen.Notices -> NoticesScreen(onBack = { nav.back() })
            is AppScreen.Chat -> key(s) { ChatScreen(pm, nav, s.projectId) }
            AppScreen.NewChat -> NewChatScreen(pm, nav)
            is AppScreen.History -> key(s) { HistoryScreen(pm, nav, s.projectId) }
            is AppScreen.Files -> key(s) { FilesScreen(pm, nav, s.projectId) }
            is AppScreen.File -> key(s) { FileScreen(pm, nav, s.projectId, s.path) }
            is AppScreen.Prompts -> key(s) { PromptLogScreen(pm, nav, s.projectId) }
            is AppScreen.Prompt -> key(s) { PromptRecordScreen(pm, nav, s.projectId, s.recordId) }
            is AppScreen.Plugin -> key(s) {
                PluginScreen(
                    plugin = s.plugin,
                    host = pm.host,
                    onClose = { nav.closePlugin() },
                    // このアプリの決まり: プラグインの中で 2 回タップしたらプラグインを閉じる（プラグインには届けない）
                    onGlassEvent = { e ->
                        if (e.name == "gesture" && e.data["type"]?.toString()?.trim('"') == "DOUBLE_TAP") {
                            nav.closePlugin()
                            true
                        } else {
                            false
                        }
                    },
                )
            }
        }
    }
}

/** OS の「戻る」操作（Android の戻るボタン）。iOS では何もしない */
@Composable
internal expect fun BackHandler(enabled: Boolean, onBack: () -> Unit)
