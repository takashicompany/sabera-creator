package glass.sabase.pluginmaker.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import glass.sabase.pluginmaker.PluginMaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** スマホの外とのやりとり（共有の画面・ファイルの選択）。Android は MainActivity が入れる。無い OS では共有・ファイルから追加を出さない */
interface AppShare {
    /**
     * ファイルを作って共有の画面で送る。write がファイルの中身を書く（メインスレッドの外で呼ぶ）。
     * 書けなかったら（空きが足りないなど）例外を投げる
     */
    suspend fun shareFile(fileName: String, write: (okio.BufferedSink) -> Unit)

    /** 文字を共有の画面で送る */
    fun shareText(text: String)

    /** 文字のファイル（.md / .txt）を共有の画面で送る */
    suspend fun shareTextFile(fileName: String, text: String) = shareFile(fileName) { it.writeUtf8(text) }

    /** 端末のファイル選択を開く。選ばれたら [PluginTransfer.receive] に渡す */
    fun pickPluginZip()
}

/** プラグインの zip を渡す・受け取る（アプリ全体で 1 つ） */
object PluginTransfer {
    var share: AppShare? = null

    sealed interface Incoming {
        /** ファイルを読んでいる途中（大きいと時間がかかる） */
        data object Reading : Incoming
        class Bytes(val data: ByteArray) : Incoming
        class Failed(val reason: String) : Incoming
    }

    /** 受け取った zip（取り込みの確認を出す）。ほかのアプリから開かれたときとファイル選択のとき */
    val incoming = MutableStateFlow<Incoming?>(null)

    fun receive(data: ByteArray) {
        incoming.value = Incoming.Bytes(data)
    }

    fun failed(reason: String) {
        incoming.value = Incoming.Failed(reason)
    }

    /**
     * 作ったプラグインの公開中の版を zip にして共有の画面で送る。送れなければ理由を返す。
     * zip はファイルへ直接書く（大きな画像があっても全部を同時にメモリに載せない）
     */
    suspend fun shareProject(pm: PluginMaker, projectId: String): String? {
        val share = share ?: return "この端末では共有できません"
        val p = pm.service.repo.project(projectId) ?: return "プラグインが見つかりません"
        val v = p.versions.lastOrNull { it.published } ?: return "まだ動く版がありません"
        val description = pm.host.store.plugins.value.firstOrNull { it.id == pm.service.storeId(p.id) }?.description ?: ""
        return try {
            share.shareFile(PluginPackage.fileName(p.name)) { sink -> PluginPackage.writeTo(sink, p.name, description, v.files) }
            null
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            "共有のファイルを作れませんでした。端末の空きかメモリが足りない可能性があります（${e::class.simpleName}）"
        }
    }

    /** 同じ名前があれば番号を付ける（上書きはしない） */
    fun uniqueName(name: String, taken: Collection<String>): String {
        if (name !in taken) return name
        var n = 2
        while ("$name ($n)" in taken) n++
        return "$name ($n)"
    }
}

/** 受け取ったプラグインの確認（名前・ファイル数・大きさ・注意）→ 取り込む。読むのも取り込むのもメインスレッドの外で行う */
@Composable
internal fun ImportDialog(pm: PluginMaker, nav: AppNav) {
    val incoming by PluginTransfer.incoming.collectAsState()
    val item = incoming ?: return
    val scope = rememberCoroutineScope()
    var busy by remember(item) { mutableStateOf(false) }
    var importError by remember(item) { mutableStateOf<String?>(null) }
    val result by produceState<PluginPackage.ReadResult?>(null, item) {
        value = when (item) {
            PluginTransfer.Incoming.Reading -> null
            is PluginTransfer.Incoming.Failed -> PluginPackage.ReadResult.Bad(item.reason)
            is PluginTransfer.Incoming.Bytes -> withContext(Dispatchers.Default) {
                try {
                    PluginPackage.read(item.data)
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    PluginPackage.ReadResult.Bad(tooBig(e))
                }
            }
        }
    }
    fun close() {
        PluginTransfer.incoming.value = null
    }
    val r = result
    when {
        r == null -> AlertDialog(
            onDismissRequest = {},
            title = { Text("プラグインを確かめています") },
            text = { Text("ファイルを読んでいます。大きいと少し時間がかかります…") },
            confirmButton = {},
        )
        importError != null || r is PluginPackage.ReadResult.Bad -> AlertDialog(
            onDismissRequest = { close() },
            title = { Text("プラグインを取り込めません") },
            text = { Text(importError ?: (r as PluginPackage.ReadResult.Bad).reason) },
            confirmButton = { TextButton(onClick = { close() }) { Text("閉じる") } },
        )
        r is PluginPackage.ReadResult.Ok -> {
            val c = r.content
            AlertDialog(
                onDismissRequest = { if (!busy) close() },
                title = { Text("プラグインを追加しますか？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("名前: ${c.name}")
                        if (c.description.isNotEmpty()) Text(c.description, style = MaterialTheme.typography.bodySmall)
                        Text("ファイル: ${c.files.size} 個・${formatBytes(c.totalBytes)}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "このプラグインは、グラスへの表示やマイクなどを使えるようになります。信頼できる相手から受け取ったものだけを追加してください。",
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (busy) Text("取り込んでいます…", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            val taken = pm.service.repo.projects.value.map { it.name } + nav.urls.plugins.value.map { it.name }
                            try {
                                withContext(Dispatchers.Default) {
                                    pm.service.importProject(PluginTransfer.uniqueName(c.name, taken), c.files, c.description)
                                }
                                close()
                                nav.home()
                            } catch (e: Throwable) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                busy = false
                                importError = tooBig(e)
                            }
                        }
                    }) { Text("追加する") }
                },
                dismissButton = { TextButton(enabled = !busy, onClick = { close() }) { Text("やめる") } },
            )
        }
    }
}

/** 読む・取り込むのに失敗したときの理由（メモリ・端末の空きが足りないなど） */
internal fun tooBig(e: Throwable): String =
    if (e::class.simpleName == "OutOfMemoryError") {
        "メモリが足りないので取り込めませんでした。ファイルの小さいプラグインにしてください。"
    } else {
        "取り込めませんでした。端末の空きかメモリが足りない可能性があります（${e::class.simpleName}: ${e.message?.take(80) ?: ""}）"
    }

internal fun formatBytes(n: Long): String = when {
    n < 1024 -> "$n バイト"
    n < 1024 * 1024 -> "${(n + 1023) / 1024} KB"
    else -> "${((n * 10L) / (1024 * 1024)) / 10.0} MB"
}
