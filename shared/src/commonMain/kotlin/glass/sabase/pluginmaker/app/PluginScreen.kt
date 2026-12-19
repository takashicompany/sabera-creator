package glass.sabase.pluginmaker.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import glass.sabase.bridge.GlassEvent
import glass.sabase.platform.WebViewController
import glass.sabase.plugin.PluginLoadError
import glass.sabase.plugin.PluginWebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.key
import glass.sabase.runtime.RunningPlugin
import glass.sabase.runtime.SabaseHost

/** プラグインを全画面で動かす。上に小さなバー（戻る・接続・再読み込み）、下に sabase のプラグインの WebView */
@Composable
internal fun PluginScreen(
    plugin: RunningPlugin,
    host: SabaseHost,
    onClose: () -> Unit,
    onGlassEvent: (GlassEvent) -> Boolean = { false },
) {
    val title = plugin.title
    val connection = host.connection
    var showConnection by remember { mutableStateOf(false) }
    // ページが読み込めなかったときの理由。「もう一度」で WebView を作り直す（attempt を変える）
    var loadError by remember(plugin) { mutableStateOf<PluginLoadError?>(null) }
    var attempt by remember(plugin) { mutableStateOf(0) }
    // 作り直すときは操作の口も新しくする（前の WebView を片づけるときに、新しい WebView の口を消さないように）
    val controller = remember(plugin, attempt) { WebViewController() }
    fun retry() {
        loadError = null
        attempt++
    }
    val client = connection?.client?.collectAsState()?.value

    BackHandler(enabled = true) { if (!controller.goBack()) onClose() }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Surface(tonalElevation = 3.dp) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) { Text("← 戻る") }
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (connection != null) {
                    val (label, color) = connectionLabel(connection)
                    TextButton(onClick = { showConnection = true }) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                        Text(if (client != null) " 接続" else " 未接続", style = MaterialTheme.typography.bodySmall)
                    }
                    if (showConnection) {
                    AlertDialog(
                        onDismissRequest = { showConnection = false },
                        confirmButton = { TextButton(onClick = { showConnection = false }) { Text("閉じる") } },
                        text = { ConnectionPanel(connection) },
                        title = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                    )
                    }
                }
                GlassShotButton()
                TextButton(onClick = { if (loadError != null) retry() else controller.reload() }) { Text("↻") }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(attempt) {
                PluginWebView(
                    plugin = plugin,
                    controller = controller,
                    host = host,
                    modifier = Modifier.fillMaxSize(),
                    onGlassEvent = onGlassEvent,
                    onLoadError = { e -> if (loadError == null) loadError = e },
                )
            }
            loadError?.let { e ->
                // 真っ白・WebView のエラー画面のままにせず、理由と「もう一度」「戻る」を出す
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("ページを開けませんでした", style = MaterialTheme.typography.titleMedium)
                        Text(loadErrorMessage(e), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            e.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { retry() }) { Text("もう一度") }
                            OutlinedButton(onClick = onClose) { Text("戻る") }
                        }
                    }
                }
            }
        }
    }
}

/** 読み込めなかった理由（利用者向け） */
internal fun loadErrorMessage(e: PluginLoadError): String = when (e.kind) {
    PluginLoadError.Kind.NETWORK ->
        "つながりませんでした。インターネットにつながっているか、URL が正しいかを確かめてください。" +
            (if (e.description.isNotBlank()) "（${e.description}）" else "")
    PluginLoadError.Kind.SSL ->
        "ページの証明書に問題があるため、安全のため開きませんでした（証明書のエラー）。"
    PluginLoadError.Kind.HTTP ->
        "サーバーがエラーを返しました（HTTP ${e.code}）。" + (if (e.code == 404) "ページが見つかりません。URL が正しいかを確かめてください。" else "")
}
