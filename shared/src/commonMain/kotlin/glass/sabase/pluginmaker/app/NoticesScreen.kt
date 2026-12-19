package glass.sabase.pluginmaker.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import glass.sabase.notice.Notices

/** お知らせ・ライセンス（SDK 利用規約が求める libopus の表記を含む） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NoticesScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("お知らせ・ライセンス") },
                navigationIcon = { TextButton(onClick = onBack) { Text("← 戻る") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 文言は sabase が持つ（アプリが必ず見せるもの）
            Notices.sections.forEach { s ->
                Heading(s.title)
                // ライセンス本文は原文のまま。画面の幅に合わせて、行の折り返しと字下げだけをならして出す
                if (s.monospace) Text(reflow(s.body), fontSize = 12.sp, lineHeight = 17.sp) else Text(s.body)
            }
        }
    }
}

/**
 * 固定幅で折り返された文章を、画面の幅で折り返せる形にする。
 * 空行は段落の区切りとして残し、段落の中の改行と行頭の空白をまとめる。箇条書きの行（- や * や 数字. で始まる）は改行を残す
 */
internal fun reflow(text: String): String =
    text.split(Regex("\n\\s*\n")).joinToString("\n\n") { para ->
        val out = StringBuilder()
        para.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            val item = line.startsWith("- ") || line.startsWith("* ") || Regex("^\\d+\\.\\s").containsMatchIn(line)
            if (out.isNotEmpty()) out.append(if (item) "\n" else " ")
            out.append(line)
        }
        out.toString()
    }

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)
