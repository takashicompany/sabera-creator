package glass.sabase.pluginmaker.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.log.PromptLog
import glass.sabase.pluginmaker.log.PromptRecord
import kotlinx.coroutines.launch

/** 共有するファイルの名前（「<プラグインの名前>-prompts.md」） */
internal fun promptLogFileName(projectName: String, suffix: String = ""): String =
    PluginPackage.fileName(projectName).removeSuffix(".sabera-plugin.zip") + "-prompts$suffix.md"

/** 一覧の 1 行の見出し（日時・モデル・何回目か） */
internal fun promptRecordHeadline(r: PromptRecord): String = "${PromptLog.formatTime(r.at)}・${r.model}・${r.turn} 回目"

/** 一覧の 1 行の 2 行目（利用者の文の冒頭） */
internal fun promptRecordLead(r: PromptRecord, max: Int = 40): String {
    val t = r.instruction.replace('\n', ' ').trim()
    return if (t.length <= max) t else t.take(max) + "…"
}

/** 「送ったプロンプト」: そのプラグインで Claude の API へ送ったリクエストの一覧（新しい順） */
@Composable
internal fun PromptLogScreen(pm: PluginMaker, nav: AppNav, projectId: String) {
    val svc = pm.service
    val log = svc.promptLog
    val projects by svc.repo.projects.collectAsState()
    val live by svc.live.collectAsState()
    val project = projects.firstOrNull { it.id == projectId }
    var records by remember { mutableStateOf<List<PromptRecord>?>(null) }
    val scope = rememberCoroutineScope()
    val turns = live[projectId]?.turns
    // 作業中は往復が増えるたびに読み直す
    LaunchedEffect(projectId, turns, project?.chat?.size) {
        records = runCatching { log?.records(projectId) }.getOrNull() ?: emptyList()
    }
    val name = project?.name ?: ""
    Page(
        "送ったプロンプト: $name",
        onBack = { nav.back() },
        actions = {
            val share = PluginTransfer.share
            val list = records
            if (share != null && log != null && !list.isNullOrEmpty()) {
                TextButton(onClick = {
                    scope.launch {
                        // 書けなかったとき（空きが足りないなど）は送らない
                        runCatching { share.shareTextFile(promptLogFileName(name), log.toText(projectId, list, name)) }
                    }
                }) { Text("共有") }
            }
        },
    ) {
        val list = records
        when {
            list == null -> Text("読み込んでいます…")
            list.isEmpty() -> Text("まだ記録がありません。Claude に頼むと、送ったプロンプトがここに残ります。")
            else -> {
                Text(
                    "新しい順。プラグインごとに直近 ${PromptLog.MAX_RECORDS} 件（${PromptLog.MAX_BYTES / 1024 / 1024}MB）まで残します。API キーは記録しません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.id }) { r ->
                        Card(Modifier.fillMaxWidth().clickable { nav.go(AppScreen.Prompt(projectId, r.id)) }) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(promptRecordHeadline(r), style = MaterialTheme.typography.titleSmall)
                                Text(promptRecordLead(r), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val res = r.response
                                val tail = when {
                                    res == null -> "応答の記録なし"
                                    res.error != null -> "エラー"
                                    res.toolCalls.isNotEmpty() -> "道具: " + res.toolCalls.joinToString(", ")
                                    else -> "文で返事"
                                }
                                Text(tail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 送ったプロンプト 1 件（指示文・送った会話・応答。それぞれ押すと開く・閉じる） */
@Composable
internal fun PromptRecordScreen(pm: PluginMaker, nav: AppNav, projectId: String, recordId: String) {
    val svc = pm.service
    val log = svc.promptLog
    val projects by svc.repo.projects.collectAsState()
    val name = projects.firstOrNull { it.id == projectId }?.name ?: ""
    var record by remember { mutableStateOf<PromptRecord?>(null) }
    var system by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(recordId) {
        record = runCatching { log?.records(projectId)?.firstOrNull { it.id == recordId } }.getOrNull()
        system = record?.let { r -> runCatching { log?.system(projectId, r.systemId) }.getOrNull() }
        loaded = true
    }
    val r = record
    Page(
        r?.let { "${it.turn} 回目: $name" } ?: "送ったプロンプト",
        onBack = { nav.back() },
        actions = {
            val share = PluginTransfer.share
            if (share != null && log != null && r != null) {
                TextButton(onClick = {
                    scope.launch { runCatching { share.shareTextFile(promptLogFileName(name, "-" + r.turn), log.toText(projectId, listOf(r), name)) } }
                }) { Text("共有") }
            }
        },
    ) {
        if (r == null) {
            Text(if (loaded) "この記録は見つかりません（古いものから消えます）。" else "読み込んでいます…")
            return@Page
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(promptRecordHeadline(r), style = MaterialTheme.typography.titleSmall)
                    Text("依頼: ${r.instruction}", style = MaterialTheme.typography.bodyMedium)
                    Text("渡した道具: " + r.tools.joinToString(", ").ifEmpty { "なし" }, style = MaterialTheme.typography.bodySmall)
                    Text("API キー・認証のヘッダーは記録していません。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
            }
            item { Fold("応答", PromptLog.responseSummary(r.response), initiallyOpen = true) }
            item { Fold("指示文（システムプロンプト）", system ?: "(指示文の記録がありません)") }
            item {
                Text(
                    "送った会話（全 ${r.messageCount} 件のうち、この回に新しく足された ${r.firstNewMessage + 1} 件目から）",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(r.newMessages.size) { i ->
                val text = PromptLog.describeMessage(r.newMessages[i])
                Fold("${r.firstNewMessage + i + 1} 件目: " + text.lineSequence().first().trim('[', ']'), text.substringAfter('\n', ""))
            }
            if (r.options.isNotEmpty()) item { Fold("そのほかの設定", r.options.toString()) }
        }
    }
}

/** 押すと開く・閉じる長い文（閉じているときは冒頭だけ） */
@Composable
private fun Fold(title: String, body: String, initiallyOpen: Boolean = false) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Card(Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text((if (open) "▼ " else "▶ ") + title + "（${body.length} 文字）", style = MaterialTheme.typography.titleSmall)
            if (open) {
                SelectionContainer { Text(body, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            } else {
                Text(body.take(120).replace('\n', ' '), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
