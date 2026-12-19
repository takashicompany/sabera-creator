package glass.sabase.pluginmaker.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** 上に「← 戻る」と見出しがある画面 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("← 戻る") } },
                actions = {
                    actions()
                    GlassShotButton()
                },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** 料金の概算 */
internal fun formatCost(usd: Double): String {
    val cents = usd * 100
    return when {
        usd <= 0.0 -> "$0"
        usd < 0.01 -> "約 $" + ((usd * 10000).roundToInt() / 10000.0).toString()
        else -> "約 $" + ((cents).roundToInt() / 100.0).toString()
    }
}

/** 「3 分前」など */
@OptIn(ExperimentalTime::class)
internal fun ago(at: Long): String {
    val s = (Clock.System.now().toEpochMilliseconds() - at) / 1000
    return when {
        s < 60 -> "たった今"
        s < 3600 -> "${s / 60} 分前"
        s < 86400 -> "${s / 3600} 時間前"
        else -> "${s / 86400} 日前"
    }
}
