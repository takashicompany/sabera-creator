package glass.sabase.pluginmaker.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import glass.sabase.glass.GlassConnection
import glass.sabase.glass.GlassPermission
import glass.sabase.glass.GlassPermissionException
import glass.sabase.glass.GlassState
import glass.sabase.platform.rememberPlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 接続状態を一言で */
@Composable
internal fun connectionLabel(connection: GlassConnection): Pair<String, Color> {
    val state by connection.state.collectAsState(connection.currentState())
    return when (val s = state) {
        GlassState.Paused -> "一時停止中（他のアプリに譲っている）" to Color(0xFFE6A100)
        is GlassState.Connected -> "接続中: ${s.name}" to Color(0xFF2E9E44)
        GlassState.Connecting -> "接続しています…" to Color(0xFF3D7BD9)
        GlassState.Disconnected -> "未接続" to Color(0xFF888888)
    }
}

/** 接続の操作（選んで接続・前回のグラス・切断・一時停止・再開） */
@Composable
internal fun ConnectionPanel(connection: GlassConnection, modifier: Modifier = Modifier) {
    val context = rememberPlatformContext()
    val scope = rememberCoroutineScope()
    val client by connection.client.collectAsState()
    val connecting by connection.isConnecting.collectAsState()
    val paused by connection.isPaused.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var blocked by remember { mutableStateOf(false) }
    val (label, color) = connectionLabel(connection)

    fun run(block: suspend () -> String?) {
        busy = true
        message = null
        blocked = false
        scope.launch {
            try {
                message = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GlassPermissionException) {
                message = e.message
                blocked = e.permission == GlassPermission.BLOCKED
            } catch (e: Throwable) {
                message = "エラー: ${e.message ?: e::class.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("グラス", style = MaterialTheme.typography.titleMedium)
            Text(label, color = color)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    paused -> Button(enabled = !busy, onClick = {
                        run { if (connection.resume()) "再開を要求した" else "再開できなかった" }
                    }) { Text("接続を再開") }

                    client != null -> {
                        OutlinedButton(enabled = !busy, onClick = {
                            run { if (connection.pause()) "一時停止した。公式アプリなどでつなげる" else "一時停止できなかった" }
                        }) { Text("一時停止（他のアプリに譲る）") }
                        OutlinedButton(enabled = !busy, onClick = {
                            run { connection.disconnect(); "切断した" }
                        }) { Text("切断") }
                    }

                    else -> {
                        Button(enabled = !busy && !connecting, onClick = {
                            run { connection.selectAndConnect(context); null }
                        }) { Text("グラスを選んで接続") }
                        if (connection.hasLastDevice) {
                            OutlinedButton(enabled = !busy && !connecting, onClick = {
                                run { if (connection.reconnectLast()) null else "前回のグラスが見つからない" }
                            }) { Text("前回のグラスに接続") }
                        }
                    }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (blocked) {
                OutlinedButton(onClick = { connection.openSettings() }) { Text("設定を開く") }
            }
        }
    }
}
