package glass.sabase.pluginmaker.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import glass.sabase.notice.Notices
import glass.sabase.pluginmaker.PluginMaker

/**
 * ホーム: 安全の注意、グラスの接続、作ったプラグインの一覧（1 つだけ）、お知らせ。
 * 一覧の行を押すと、そのプラグインの会話を開く。起動は会話の画面の「起動」から。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(pm: PluginMaker, nav: AppNav) {
    val svc = pm.service
    val projects by svc.repo.projects.collectAsState()
    val unreadable by svc.repo.unreadable.collectAsState()
    val live by svc.live.collectAsState()
    val keys by svc.keys.collectAsState()
    val urlPlugins by nav.urls.plugins.collectAsState()
    var addingUrl by remember { mutableStateOf(false) }
    var editingUrl by remember { mutableStateOf<UrlPlugin?>(null) }

    if (addingUrl) AddUrlPluginDialog(nav.urls) { addingUrl = false }
    editingUrl?.let { p -> EditUrlPluginDialog(nav.urls, p) { editingUrl = null } }

    Scaffold(topBar = { TopAppBar(title = { Text("SABERA Creator") }, actions = { GlassShotButton() }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                Notices.SAFETY_SHORT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            pm.host.connection?.let { ConnectionPanel(it) }

            if (keys.insecureStorage) {
                Text(
                    "このビルドでは API キーを安全な場所（キーチェーン）に保存できないため、暗号化されない場所に保存しています。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (unreadable.isNotEmpty()) {
                Text(
                    "読めないプラグインのファイルがあります（${unreadable.size} 個）。壊れている可能性があります。ファイルは消さずに残しています。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (keys.needsSetup) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("はじめに Claude の API キーを設定してください。")
                        Button(onClick = { nav.go(AppScreen.Setup) }) { Text("はじめの設定") }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { nav.go(AppScreen.NewChat) }) { Text("＋ 新しいプラグインを作る") }
                    OutlinedButton(onClick = { nav.go(AppScreen.Settings) }) { Text("設定") }
                }
            }
            // Web のページを自分の持ちプラグインとして置く（Claude のキーが無くても使える）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { addingUrl = true }) { Text("URL から追加") }
                PluginTransfer.share?.let { share -> OutlinedButton(onClick = { share.pickPluginZip() }) { Text("ファイルから追加") } }
            }
            if (projects.isEmpty() && urlPlugins.isEmpty() && !keys.needsSetup) {
                Text(
                    "まだプラグインはありません。「＋ 新しいプラグインを作る」から、作りたいものを文で頼んでください。" +
                        "グラスからは「＋ New」を長押しして声でも頼めます。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            projects.forEach { p ->
                val l = live[p.id]
                // 一覧には、起動したときに動く版（プラグインとして保存した版）を出す
                val working = p.versions.lastOrNull { it.published }
                val sub = when {
                    l != null -> "● 作業中: " + (l.phase?.label ?: "準備中") + "（${l.turns} 回目）"
                    working != null -> "版 ${working.number}・${ago(p.updatedAt)}"
                    p.versions.isEmpty() -> "まだ作っていません"
                    else -> "まだ動く版がありません（途中まで: 版 ${p.versions.last().number}）"
                }
                AppRow(title = (if (l != null) "● " else "") + p.name, subtitle = sub) { nav.go(AppScreen.Chat(p.id)) }
            }

            // URL のプラグイン: 行を押すと起動。「編集」で名前・URL の変更と削除
            urlPlugins.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        AppRow(title = p.name, subtitle = "URL のプラグイン・" + p.url) { nav.launchUrl(p.id) }
                    }
                    TextButton(onClick = { editingUrl = p }) { Text("編集") }
                }
            }

            HorizontalDivider()
            TextButton(onClick = { nav.go(AppScreen.Notices) }) { Text("お知らせ・ライセンス") }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 見出し */
@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

/** 押せる行 */
@Composable
internal fun AppRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle.isNotEmpty()) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}
