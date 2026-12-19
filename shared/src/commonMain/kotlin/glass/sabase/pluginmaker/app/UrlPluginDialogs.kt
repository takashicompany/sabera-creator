package glass.sabase.pluginmaker.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 追加・URL の変更のときに出す確認の文 */
internal const val URL_PLUGIN_WARNING =
    "このページは、グラスへの表示やマイクなどを使えるようになります。信頼できる URL だけを追加してください。"

/**
 * 「URL から追加」: URL と名前（任意）を入れる → 確認 → 追加。
 * 名前が空ならページの題名、取れなければホスト名。
 */
@Composable
internal fun AddUrlPluginDialog(repo: UrlPluginRepository, onDone: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<UrlPluginRules.Checked.Ok?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val ok = confirm
    if (ok != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirm = null },
            title = { Text("この URL を追加しますか？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ok.url, style = MaterialTheme.typography.bodySmall)
                    Text(URL_PLUGIN_WARNING, color = MaterialTheme.colorScheme.error)
                    if (busy) Text("ページの題名を調べています…", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val n = name.trim().ifEmpty { fetchPageTitle(ok.url) ?: ok.host }
                        repo.add(n, ok.url)
                        busy = false
                        onDone()
                    }
                }) { Text("追加する") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirm = null }) { Text("やめる") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("URL から追加") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Web のページをプラグインとして一覧に置きます。https の URL だけ使えます。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("URL") },
                    placeholder = { Text("https://example.com/") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("名前（空ならページの題名）") },
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val c = UrlPluginRules.check(url)) {
                    is UrlPluginRules.Checked.Bad -> error = c.reason
                    is UrlPluginRules.Checked.Ok -> confirm = c
                }
            }) { Text("追加") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("やめる") } },
    )
}

/** URL のプラグインの名前・URL の変更と削除 */
@Composable
internal fun EditUrlPluginDialog(repo: UrlPluginRepository, plugin: UrlPlugin, onDone: () -> Unit) {
    var url by remember { mutableStateOf(plugin.url) }
    var name by remember { mutableStateOf(plugin.name) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmUrl by remember { mutableStateOf<UrlPluginRules.Checked.Ok?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun save(u: String) {
        repo.update(plugin.id, name.trim().ifEmpty { UrlPluginRules.hostOf(u) }, u)
        onDone()
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("「${plugin.name}」を削除しますか？") },
            text = { Text("一覧から消えます。ページそのものは消えません。") },
            confirmButton = {
                TextButton(onClick = {
                    repo.remove(plugin.id)
                    onDone()
                }) { Text("削除する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("やめる") } },
        )
        return
    }
    confirmUrl?.let { ok ->
        AlertDialog(
            onDismissRequest = { confirmUrl = null },
            title = { Text("URL を変えますか？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ok.url, style = MaterialTheme.typography.bodySmall)
                    Text(URL_PLUGIN_WARNING, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(onClick = { save(ok.url) }) { Text("変える") } },
            dismissButton = { TextButton(onClick = { confirmUrl = null }) { Text("やめる") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("URL のプラグイン") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("名前") },
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("URL") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row {
                    // URL のプラグインの共有は、zip ではなく URL の文字を送る
                    PluginTransfer.share?.let { share -> TextButton(onClick = { share.shareText(plugin.url) }) { Text("URL を共有") } }
                    TextButton(onClick = { confirmDelete = true }) { Text("削除", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val c = UrlPluginRules.check(url)) {
                    is UrlPluginRules.Checked.Bad -> error = c.reason
                    is UrlPluginRules.Checked.Ok -> if (c.url == plugin.url) save(c.url) else confirmUrl = c
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("やめる") } },
    )
}
