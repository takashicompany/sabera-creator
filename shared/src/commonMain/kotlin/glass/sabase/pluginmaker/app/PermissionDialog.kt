package glass.sabase.pluginmaker.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import glass.sabase.plugin.PluginPermission
import glass.sabase.plugin.PluginPermissionHandler
import glass.sabase.runtime.RunningPlugin

/** 種類の名前 */
internal fun PluginPermission.label(): String = when (this) {
    PluginPermission.MICROPHONE -> "マイク"
    PluginPermission.CAMERA -> "カメラ"
    PluginPermission.LOCATION -> "位置情報"
}

/**
 * プラグインが許可を求めたときに利用者に確かめる。プラグインごと・種類ごとに尋ね、
 * 「許可」と答えたものはアプリを閉じるまで覚えておく（「許可しない」は覚えず、次も尋ねる）。
 */
internal class PermissionAsker : PluginPermissionHandler {
    class Pending(val plugin: RunningPlugin, val permission: PluginPermission, val answer: (Boolean) -> Unit)

    var pending by mutableStateOf<Pending?>(null)
        private set
    private val queue = ArrayDeque<Pending>()
    private val allowed = mutableSetOf<Pair<String, PluginPermission>>()

    private fun key(p: RunningPlugin) = p.storedId?.let { "stored:$it" } ?: p.url.substringBefore('?')

    override fun request(plugin: RunningPlugin, permission: PluginPermission, answer: (Boolean) -> Unit) {
        if (key(plugin) to permission in allowed) {
            answer(true)
            return
        }
        val p = Pending(plugin, permission, answer)
        if (pending == null) pending = p else queue.addLast(p)
    }

    fun decide(ok: Boolean) {
        val p = pending ?: return
        if (ok) allowed += key(p.plugin) to p.permission
        pending = queue.removeFirstOrNull()
        p.answer(ok)
    }
}

@Composable
internal fun PermissionDialog(asker: PermissionAsker) {
    val p = asker.pending ?: return
    AlertDialog(
        onDismissRequest = { asker.decide(false) },
        title = { Text("${p.permission.label()}の使用") },
        text = { Text("プラグイン「${p.plugin.title}」が${p.permission.label()}を使おうとしています。使わせますか？") },
        confirmButton = { TextButton(onClick = { asker.decide(true) }) { Text("許可") } },
        dismissButton = { TextButton(onClick = { asker.decide(false) }) { Text("許可しない") } },
    )
}
