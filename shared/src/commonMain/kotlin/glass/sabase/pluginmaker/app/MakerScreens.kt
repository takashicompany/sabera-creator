package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.project.FileContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import glass.sabase.pluginmaker.KeySource
import glass.sabase.pluginmaker.PluginMaker
import glass.sabase.pluginmaker.PluginMakerService
import glass.sabase.pluginmaker.agent.Agent
import glass.sabase.pluginmaker.agent.KeyCheck
import glass.sabase.pluginmaker.agent.Models
import glass.sabase.pluginmaker.project.ChatItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// ---- はじめの設定 ----

@Composable
internal fun SetupScreen(pm: PluginMaker, nav: AppNav) {
    val svc = pm.service
    var step by remember { mutableStateOf(0) }
    Page("はじめの設定（${step + 1} / 3）", onBack = { nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                0 -> {
                    Text("SABERA Creator は、話したり書いたりした内容から Claude が SABERA のプラグインを作るアプリです。", style = MaterialTheme.typography.bodyLarge)
                    Text("1. Claude の API キー（必須）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Claude Console（https://platform.claude.com/）で API キーを作って貼り付けてください。" +
                            "使った分だけ料金がかかります（1 回の依頼でおおよそ数円〜数十円）。キーはこの端末の中だけに保存します。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    KeyEntry(
                        label = "Claude の API キー",
                        check = { svc.checkClaudeKey(it) },
                        onOk = {
                            if (svc.setClaudeKey(it)) {
                                step = 1
                                null
                            } else {
                                KEY_SAVE_FAILED
                            }
                        },
                    )
                }
                1 -> {
                    Text("2. Speechmatics の API キー（なくてもよい）", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "グラスのマイクで声で頼むときに使います（文字起こし）。Speechmatics（https://www.speechmatics.com/）でキーを作れます。" +
                            "なくても、スマホで文字を打って頼めます。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    KeyEntry(
                        label = "Speechmatics の API キー",
                        check = { svc.checkSpeechmaticsKey(it) },
                        onOk = {
                            if (svc.setSpeechmaticsKey(it)) {
                                step = 2
                                null
                            } else {
                                KEY_SAVE_FAILED
                            }
                        },
                    )
                    TextButton(onClick = { step = 2 }) { Text("あとで（声で頼む機能を使わない）") }
                }
                else -> {
                    Text("3. 準備ができました", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "スマホ: 「＋ 新しいプラグインを作る」から、作りたいものを文字で頼みます。\n" +
                            "グラス: タップで次の項目、長押しで決定、2 回タップで戻る。「＋ New」を長押しして声で頼めます。\n" +
                            "できたプラグインは、会話の画面の「起動」かグラスの一覧から起動できます。プラグインの中で 2 回タップすると戻ります。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("歩行中・運転中は使わないでください。", color = MaterialTheme.colorScheme.error)
                    Button(onClick = {
                        svc.finishSetup()
                        nav.home()
                    }) { Text("はじめる") }
                }
            }
        }
    }
}

/** キーを入れて確かめる欄（入れた文字は伏せ字） */
@Composable
private fun KeyEntry(label: String, check: suspend (String) -> KeyCheck, onOk: (String) -> String?, okLabel: String = "確かめて次へ") {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            message = null
        },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = text.isNotBlank() && !busy, onClick = {
            busy = true
            message = null
            scope.launch {
                when (val r = check(text.trim())) {
                    KeyCheck.Ok -> {
                        message = onOk(text.trim())
                        if (message == null) text = ""
                    }
                    KeyCheck.Invalid -> message = "キーが正しくないようです。もう一度確かめてください。"
                    is KeyCheck.Failed -> message = r.message
                }
                busy = false
            }
        }) { Text(okLabel) }
        if (busy) CircularProgressIndicator(Modifier.height(24.dp))
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

// ---- 会話（プラグイン 1 つ） ----

@Composable
internal fun ChatScreen(pm: PluginMaker, nav: AppNav, projectId: String) {
    val svc = pm.service
    val projects by svc.repo.projects.collectAsState()
    val liveAll by svc.live.collectAsState()
    val project = projects.firstOrNull { it.id == projectId }
    if (project == null) {
        Page("見つかりません", onBack = { nav.back() }) { Text("このプラグインは消されました。") }
        return
    }
    val live = liveAll[projectId]
    val running = live != null
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(project.chat.size) {
        val n = project.chat.size
        if (n > 0) listState.animateScrollToItem(n - 1)
    }

    Page(
        project.name,
        onBack = { nav.back() },
        actions = {
            if (project.publishedVersion != null) TextButton(onClick = { nav.launch(projectId) }) { Text("起動") }
            Box {
                TextButton(onClick = { menu = true }) { Text("…") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("版の履歴") }, onClick = { menu = false; nav.go(AppScreen.History(projectId)) })
                    DropdownMenuItem(text = { Text("ファイル") }, onClick = { menu = false; nav.go(AppScreen.Files(projectId)) })
                    DropdownMenuItem(text = { Text("名前を変える") }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("送ったプロンプト") }, onClick = { menu = false; nav.go(AppScreen.Prompts(projectId)) })
                    // 共有: 公開中の版のファイル一式を zip にして、スマホの共有の画面から送る（会話・過去の版・キーは入れない）
                    val share = PluginTransfer.share
                    if (share != null) {
                        DropdownMenuItem(
                            text = { Text(if (project.publishedVersion != null) "共有" else "共有（まだ動く版がありません）") },
                            enabled = project.publishedVersion != null,
                            onClick = {
                                menu = false
                                scope.launch { error = PluginTransfer.shareProject(pm, projectId) }
                            },
                        )
                    }
                    DropdownMenuItem(text = { Text("消す") }, onClick = { menu = false; deleting = true })
                }
            }
        },
        bottomBar = {
            ChatInput(
                input = input,
                onInput = { input = it },
                error = error,
                enabled = !running,
                placeholder = if (project.versions.isEmpty()) "作りたいものを書いてください" else "直したいところを書いてください",
                onSend = {
                    val text = input
                    scope.launch {
                        error = svc.send(projectId, text)
                        if (error == null) input = ""
                    }
                },
            )
        },
    ) {
        // 進み具合は会話の上に固定して出す（「止める」の位置が動かないように）
        if (live != null) ProgressCard(live, onStop = { svc.stop(projectId) })
        LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (project.chat.isEmpty()) item { ChatExamples() }
            items(project.chat) { ChatBubble(it) }
        }
    }

    if (renaming) RenameDialog(project.name, onDismiss = { renaming = false }, rename = { svc.rename(projectId, it) })
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("「${project.name}」を消しますか？") },
            text = { Text("会話・版の履歴・端末に保存したプラグインも消えます。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch {
                        svc.delete(projectId)
                        nav.home()
                    }
                }) { Text("消す", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("やめる") } },
        )
    }
}

/**
 * 名前を変える。上限（PluginMakerService.MAX_NAME_LENGTH = 60 文字）を超える入力は止め、空のときは「変える」を押せない。
 * 付けた名前は、そのあと Claude に頼んでも変わらない
 */
@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, rename: suspend (String) -> String?) {
    val max = PluginMakerService.MAX_NAME_LENGTH
    var name by remember { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("名前を変える") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { v ->
                        val one = v.replace("\n", "").replace("\r", "")
                        if (one.length <= max) {
                            name = one
                            error = null
                        } else {
                            error = "名前は $max 文字までです"
                        }
                    },
                    singleLine = true,
                    supportingText = { Text("${name.length} / $max") },
                    modifier = Modifier.fillMaxWidth(),
                )
                (error ?: if (name.isBlank()) "名前を入れてください" else null)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    val problem = rename(name)
                    if (problem == null) onDismiss() else error = problem
                }
            }) { Text("変える") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}

/** 会話の下の入力欄（画面下の操作バーとキーボードを避ける） */
@Composable
private fun ChatInput(
    input: String,
    onInput: (String) -> Unit,
    error: String?,
    enabled: Boolean,
    placeholder: String,
    onSend: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                modifier = Modifier.weight(1f),
                placeholder = { Text(placeholder) },
                maxLines = 5,
                enabled = enabled,
            )
            Button(enabled = enabled && input.isNotBlank(), onClick = onSend) { Text("送る") }
        }
    }
}

@Composable
private fun ChatExamples() {
    Text(
        "例: 「タップするたびに数が増えるカウンター」「長押しで 3 分のタイマーを始める」「スマホに書いたメモをグラスに 1 行ずつ出す」",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.outline,
    )
}

/**
 * 作業中の進み具合。「止める」は 1 行目の右端に置き、記録の行が増えても動かない。
 * 押したらすぐ「止めています…」に変わる
 */
@OptIn(ExperimentalTime::class)
@Composable
private fun ProgressCard(live: glass.sabase.pluginmaker.LiveStatus, onStop: () -> Unit) {
    var now by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(live.jobId) {
        while (true) {
            now = Clock.System.now().toEpochMilliseconds()
            delay(1000)
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    if (live.stopping) {
                        "止めています…"
                    } else {
                        (live.phase?.label ?: "準備しています") + (if (live.detail.isNotEmpty()) "（${live.detail}）" else "")
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedButton(enabled = !live.stopping, onClick = onStop) { Text(if (live.stopping) "止めています" else "止める") }
            }
            val elapsed = if (live.startedAt > 0) ((now - live.startedAt) / 1000).coerceAtLeast(0) else null
            Text(
                listOfNotNull(
                    elapsed?.let { "経過 ${it / 60} 分 ${it % 60} 秒" },
                    "やりとり ${live.turns} / ${Agent.MAX_TURNS} 回",
                    formatCost(live.costUsd),
                ).joinToString("・"),
                style = MaterialTheme.typography.bodySmall,
            )
            // 記録は最後の 3 行だけ（高さをそろえる）
            val log = live.log.takeLast(3)
            repeat(3) { i ->
                Text(
                    log.getOrNull(i) ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 新しいプラグインの会話。最初の依頼を送ったときにプラグインを作る（何も送らずに戻れば何も残らない） */
@Composable
internal fun NewChatScreen(pm: PluginMaker, nav: AppNav) {
    val svc = pm.service
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    Page(
        "新しいプラグイン",
        onBack = { nav.back() },
        bottomBar = {
            ChatInput(
                input = input,
                onInput = { input = it },
                error = error,
                enabled = !sending,
                placeholder = "作りたいものを書いてください",
                onSend = {
                    val text = input
                    sending = true
                    scope.launch {
                        val p = svc.createProject()
                        val e = svc.send(p.id, text)
                        if (e == null) {
                            nav.replace(AppScreen.Chat(p.id))
                        } else {
                            svc.delete(p.id)
                            error = e
                            sending = false
                        }
                    }
                },
            )
        },
    ) {
        ChatExamples()
    }
}

@Composable
private fun ChatBubble(item: ChatItem) {
    when (item.role) {
        "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                item.text,
                Modifier.widthIn(max = 300.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
                    .padding(10.dp),
            )
        }
        "assistant" -> Column(
            Modifier.widthIn(max = 320.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                .padding(10.dp),
        ) {
            Text(plain(item.text))
            val meta = listOfNotNull(item.version?.let { "版 $it" }, item.costUsd?.let { formatCost(it) }).joinToString("・")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
        else -> Text(
            item.text,
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

// ---- 版の履歴 ----

@Composable
internal fun HistoryScreen(pm: PluginMaker, nav: AppNav, projectId: String) {
    val svc = pm.service
    val projects by svc.repo.projects.collectAsState()
    val project = projects.firstOrNull { it.id == projectId } ?: return
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val current = project.versions.lastOrNull()?.number
    Page("版の履歴: ${project.name}", onBack = { nav.back() }) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (project.versions.isEmpty()) Text("まだ版がありません。")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(project.versions.reversed()) { v ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val how = when (v.source) {
                            "restore" -> "戻した"
                            "edit" -> "手で直した"
                            else -> "Claude"
                        }
                        Text("版 ${v.number}" + (if (v.number == current) "（今の版）" else "") + "・$how・${ago(v.createdAt)}", style = MaterialTheme.typography.titleSmall)
                        Text(v.note, style = MaterialTheme.typography.bodySmall)
                        Text("ファイル ${v.files.size} 個" + if (!v.published) "・プラグインとしては保存していない" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        if (v.number != current) OutlinedButton(onClick = { confirm = v.number }) { Text("この版に戻す") }
                    }
                }
            }
        }
    }
    confirm?.let { n ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("版 $n に戻しますか？") },
            text = { Text("版 $n の内容で新しい版を作ります。今の版も履歴に残ります。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch { message = svc.restore(projectId, n) }
                }) { Text("戻す") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("やめる") } },
        )
    }
}

// ---- ファイル ----

@Composable
internal fun FilesScreen(pm: PluginMaker, nav: AppNav, projectId: String) {
    val projects by pm.service.repo.projects.collectAsState()
    val project = projects.firstOrNull { it.id == projectId } ?: return
    Page("ファイル: ${project.name}", onBack = { nav.back() }) {
        if (project.files.isEmpty()) Text("まだファイルがありません。")
        project.files.keys.sorted().forEach { path ->
            val c = project.files[path]!!
            val sub = if (FileContent.isBinary(c)) "文字でないファイル・${formatBytes(FileContent.size(c))}" else "${c.length} 文字"
            AppRow(title = path, subtitle = sub) { nav.go(AppScreen.File(projectId, path)) }
        }
    }
}

@Composable
internal fun FileScreen(pm: PluginMaker, nav: AppNav, projectId: String, path: String) {
    val svc = pm.service
    val projects by svc.repo.projects.collectAsState()
    val project = projects.firstOrNull { it.id == projectId } ?: return
    val stored = project.files[path]
    // 画像などの文字でないファイルは、中身を出さず直させない
    val binary = stored != null && FileContent.isBinary(stored)
    val original = if (binary) null else stored
    var editing by remember { mutableStateOf(false) }
    var text by remember(original) { mutableStateOf(original ?: "") }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val running = svc.live.collectAsState().value.containsKey(projectId)
    Page(
        path,
        onBack = { nav.back() },
        actions = {
            if (!editing) {
                if (!binary) TextButton(enabled = !running && original != null, onClick = { editing = true }) { Text("直す") }
            } else {
                TextButton(onClick = {
                    scope.launch {
                        message = svc.editFile(projectId, path, text)
                        if (message == null) editing = false
                    }
                }) { Text("保存") }
                TextButton(onClick = {
                    text = original ?: ""
                    editing = false
                }) { Text("やめる") }
            }
        },
    ) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (binary) {
            Text("文字でないファイル（画像・音・フォントなど）です。大きさ: ${formatBytes(FileContent.size(stored!!))}。中身はここには出しません。")
        } else if (original == null) {
            Text("このファイルはありません。")
        } else if (editing) {
            Text("保存すると新しい版になり、端末のプラグインも置き換わります。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().weight(1f),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
            )
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(original, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

// ---- 設定 ----

@Composable
internal fun SettingsScreen(pm: PluginMaker, nav: AppNav) {
    val svc = pm.service
    val keys by svc.keys.collectAsState()
    val settings by svc.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var instructions by remember(settings.instructions) { mutableStateOf(settings.instructions) }
    var resetting by remember { mutableStateOf(false) }
    Page("設定", onBack = { nav.back() }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            KeySection(
                title = "Claude の API キー",
                source = keys.claude,
                hasBuiltIn = svc.hasBuiltInClaude,
                check = { svc.checkClaudeKey(it) },
                set = { svc.setClaudeKey(it) },
            )
            HorizontalDivider()
            KeySection(
                title = "Speechmatics の API キー（声で頼むとき）",
                source = keys.speechmatics,
                hasBuiltIn = svc.hasBuiltInSpeechmatics,
                check = { svc.checkSpeechmaticsKey(it) },
                set = { svc.setSpeechmaticsKey(it) },
            )
            HorizontalDivider()
            Text("Claude のモデル", style = MaterialTheme.typography.titleMedium)
            Models.choices.forEach { m ->
                // 行のどこを押しても選べる（丸だけでなく）
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = settings.model == m.id,
                        role = Role.RadioButton,
                        onClick = { svc.setModel(m.id) },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.model == m.id, onClick = null)
                    Column {
                        Text(m.label)
                        Text(
                            "${m.note}・100 万トークンあたり 入力 $${m.input} / 出力 $${m.output}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
            Text(
                "Opus と Sonnet では、Claude が安全のための判定で依頼を断ったとき、Anthropic が勧める別のモデルが自動で続ける仕組み（サーバー側のフォールバック）を使っています。",
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider()
            Text("すべてのプラグインに共通の指示", style = MaterialTheme.typography.titleMedium)
            Text("毎回 Claude に伝えます（例: 文字は大きめに、操作の説明をスマホの画面に出す）。", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                modifier = Modifier.fillMaxWidth().height(140.dp),
            )
            Button(enabled = instructions != settings.instructions, onClick = { svc.setInstructions(instructions) }) { Text("指示を保存") }
            HorizontalDivider()
            Text("すべて消す", style = MaterialTheme.typography.titleMedium)
            Text("作ったプラグイン・会話・キー・設定をこの端末から消します。", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { resetting = true }) { Text("すべて消す", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (resetting) {
        AlertDialog(
            onDismissRequest = { resetting = false },
            title = { Text("すべて消しますか？") },
            text = { Text("元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    resetting = false
                    scope.launch {
                        svc.resetAll()
                        nav.home()
                        if (svc.keys.value.needsSetup) nav.go(AppScreen.Setup)
                    }
                }) { Text("消す", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { resetting = false }) { Text("やめる") } },
        )
    }
}

@Composable
private fun KeySection(
    title: String,
    source: KeySource,
    hasBuiltIn: Boolean,
    check: suspend (String) -> KeyCheck,
    set: (String?) -> Boolean,
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(
        when (source) {
            KeySource.BUILT_IN -> "アプリ内蔵のキーを使用中"
            KeySource.USER -> "自分のキーを使用中"
            KeySource.NONE -> "未設定"
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    var saved by remember { mutableStateOf(false) }
    KeyEntry(label = "新しいキー", check = check, onOk = {
        saved = set(it)
        if (saved) null else KEY_SAVE_FAILED
    }, okLabel = "確かめて保存")
    if (saved) Text("保存しました。", style = MaterialTheme.typography.bodySmall)
    if (source == KeySource.USER) {
        TextButton(onClick = {
            set(null)
            saved = false
        }) { Text(if (hasBuiltIn) "アプリ内蔵のキーに戻す" else "キーを消す") }
    }
}

internal const val KEY_SAVE_FAILED = "キーを保存できませんでした。前のキーのままです。もう一度試してください。"

/** 返事の簡単なマークダウン（太字・コード・見出しの記号）を外して読みやすくする */
internal fun plain(text: String): String = text
    .replace("**", "")
    .replace("`", "")
    .lines().joinToString("\n") { it.replace(Regex("^#{1,6} "), "") }
