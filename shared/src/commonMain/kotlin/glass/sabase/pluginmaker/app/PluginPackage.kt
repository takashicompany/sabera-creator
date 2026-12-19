package glass.sabase.pluginmaker.app

import glass.sabase.pluginmaker.project.FileContent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.BufferedSink
import okio.Inflater
import okio.buffer
import okio.inflate

/**
 * プラグインを渡す・受け取るための zip（「<名前>.sabera-plugin.zip」）。
 *
 * 中身:
 * - `sabera-plugin.json`: 形式の名前と版番号・プラグインの名前・説明（[Manifest]）
 * - `files/<パス>`: プラグインのファイル一式（公開中の版。画像・音・フォントなども元のバイト列のまま）。入口は `files/index.html`
 *
 * 入れないもの: API キー、Claude との会話、過去の版、プラグインが保存したデータ、端末や利用者を特定する情報。
 * 受け取るときは、壊れた zip・形式の違う zip・危ないパス・要らない種類のファイルを断る。大きさと数の上限は設けない
 * （メモリや端末の空きが足りなければ、取り込む側が理由を出して止める）。
 */
object PluginPackage {
    const val FORMAT = "sabera-plugin"
    const val FORMAT_VERSION = 1
    const val MANIFEST = "sabera-plugin.json"
    const val FILES_DIR = "files/"
    const val ENTRY = "index.html"

    /** 入れてよい文字のファイルの種類（拡張子）。文字のまま持ち、Claude で直せる（UTF-8 でなければ文字でないファイルとして持つ） */
    val TEXT_EXTENSIONS = setOf("html", "htm", "js", "mjs", "css", "json", "txt", "md", "svg", "csv", "xml", "webmanifest")

    /** 入れてよい文字でないファイルの種類（画像・音・フォント・wasm）。Claude には中身を見せず、そのまま引き継ぐ */
    val BINARY_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico",
        "mp3", "wav", "ogg", "m4a",
        "woff", "woff2", "ttf", "otf",
        "wasm",
    )

    val ALLOWED_EXTENSIONS = TEXT_EXTENSIONS + BINARY_EXTENSIONS

    @Serializable
    data class Manifest(
        val format: String = "",
        val formatVersion: Int = 0,
        val name: String = "",
        val description: String = "",
        val entry: String = ENTRY,
    )

    /** 取り出したプラグイン。files の値は sabase-plugin-maker の FileContent の形（文字のファイルは文字のまま） */
    data class Content(val name: String, val description: String, val files: Map<String, String>) {
        val totalBytes: Long get() = files.values.sumOf { FileContent.size(it) }
    }

    sealed interface ReadResult {
        data class Ok(val content: Content) : ReadResult
        data class Bad(val reason: String) : ReadResult
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    /** 共有するときのファイル名 */
    fun fileName(name: String): String {
        val safe = name.map { c -> if (c.isLetterOrDigit() || c in " -_（）()・ー") c else '_' }.joinToString("").trim(' ', '_').take(40).trim(' ', '_')
        return "${safe.ifEmpty { "plugin" }}.sabera-plugin.zip"
    }

    /** zip を作る（圧縮しないで入れる）。小さいとき・テスト用。大きいものは [writeTo] でファイルへ直接書く */
    fun write(name: String, description: String, files: Map<String, String>): ByteArray {
        val out = Buffer()
        writeTo(out, name, description, files)
        return out.readByteArray()
    }

    /** zip を sink へ書く。ファイルは 1 つずつ元のバイト列に戻して書くので、全部を同時にメモリに載せない */
    fun writeTo(sink: BufferedSink, name: String, description: String, files: Map<String, String>) {
        val manifest = Manifest(FORMAT, FORMAT_VERSION, name, description, ENTRY)
        val w = ZipWriter(sink)
        w.add(MANIFEST, json.encodeToString(Manifest.serializer(), manifest).encodeToByteArray())
        for ((p, t) in files.entries.sortedBy { it.key }) w.add(FILES_DIR + p, FileContent.bytes(t))
        w.finish()
    }

    /** zip を読んで確かめる */
    fun read(zip: ByteArray): ReadResult {
        val entries = try {
            ZipReader.entries(zip)
        } catch (e: ZipException) {
            return bad(e.message ?: "zip のファイルとして読めません")
        }
        // パスの検査（展開しないが、危ない名前があれば zip ごと断る）
        for (e in entries) {
            val n = e.name
            if (n.startsWith("/") || n.contains('\\') || n.contains(':') || n.split('/').dropLast(1).any { it.isEmpty() } ||
                n.split('/').any { it == ".." || it == "." } || n.any { it.code < 0x20 }
            ) {
                return bad("zip の中に使えない場所を指すファイルがあります（$n）")
            }
        }
        val manifestEntry = entries.firstOrNull { it.name == MANIFEST }
            ?: return bad("SABERA のプラグインの zip ではありません（$MANIFEST がありません）")
        val manifest = try {
            json.decodeFromString(Manifest.serializer(), text(zip, manifestEntry) ?: return bad("$MANIFEST が読めません"))
        } catch (e: ZipException) {
            return bad(e.message ?: "$MANIFEST が読めません")
        } catch (e: Exception) {
            return bad("$MANIFEST の書き方が違います")
        }
        if (manifest.format != FORMAT) return bad("SABERA のプラグインの zip ではありません（形式が違います）")
        if (manifest.formatVersion > FORMAT_VERSION) return bad("新しい形式の zip です（形式 ${manifest.formatVersion}）。アプリを新しくしてください")
        if (manifest.formatVersion < 1) return bad("$MANIFEST の形式の版番号がありません")
        if (manifest.entry != ENTRY) return bad("入口のファイルが $ENTRY ではありません")

        val fileEntries = entries.filter { it.name.startsWith(FILES_DIR) && !it.name.endsWith("/") }
        val files = linkedMapOf<String, String>()
        var total = 0L
        for (e in fileEntries) {
            val path = e.name.removePrefix(FILES_DIR)
            val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            if (ext !in ALLOWED_EXTENSIONS) return bad("プラグインに使えない種類のファイルがあります（$path）")
            if (path.length > 200) return bad("ファイルの名前が長すぎます（$path）")
            val raw = try {
                ZipReader.data(zip, e)
            } catch (x: ZipException) {
                return bad((x.message ?: "読めません") + "（$path）")
            }
            // 文字のファイルは文字のまま（Claude で直せる）。UTF-8 でないもの・画像などは文字でないファイルとして持つ
            val t = if (ext in TEXT_EXTENSIONS) utf8(raw) ?: FileContent.binary(raw) else FileContent.binary(raw)
            total += raw.size
            if (path in files) return bad("同じ名前のファイルが 2 つあります（$path）")
            files[path] = t
        }
        if (ENTRY !in files) return bad("入口のファイル（$FILES_DIR$ENTRY）がありません")
        val name = manifest.name.trim().take(60).ifEmpty { "受け取ったプラグイン" }
        return ReadResult.Ok(Content(name, manifest.description.trim().take(200), files))
    }

    private fun bad(reason: String) = ReadResult.Bad(reason)

    /** 中身を文字として読む（UTF-8 でなければ null） */
    private fun text(zip: ByteArray, e: ZipReader.Entry): String? = utf8(ZipReader.data(zip, e))

    private fun utf8(bytes: ByteArray): String? = try {
        bytes.decodeToString(throwOnInvalidSequence = true).takeUnless { FileContent.isBinary(it) }
    } catch (x: CharacterCodingException) {
        null
    }
}

class ZipException(message: String) : Exception(message)

/** zip の書き手（圧縮なし・名前は UTF-8）。sink へ順に書き、最後に目録を書く */
internal class ZipWriter(private val out: BufferedSink) {
    private val central = Buffer()
    private var offset = 0L
    private var count = 0

    // 日時は決まった値にする（端末の時刻を入れない）: 2026-01-01 00:00
    private val time = 0
    private val date = ((2026 - 1980) shl 9) or (1 shl 5) or 1

    fun add(name: String, data: ByteArray) {
        val nameBytes = name.encodeToByteArray()
        val crc = Crc32.of(data)
        if (offset > 0xffffffffL) throw ZipException("zip が大きすぎて書けません（4GB 以上）")
        out.writeIntLe(0x04034b50)
        out.writeShortLe(20); out.writeShortLe(0x0800); out.writeShortLe(0)
        out.writeShortLe(time); out.writeShortLe(date)
        out.writeIntLe(crc); out.writeIntLe(data.size); out.writeIntLe(data.size)
        out.writeShortLe(nameBytes.size); out.writeShortLe(0)
        out.write(nameBytes); out.write(data)

        central.writeIntLe(0x02014b50)
        central.writeShortLe(20); central.writeShortLe(20); central.writeShortLe(0x0800); central.writeShortLe(0)
        central.writeShortLe(time); central.writeShortLe(date)
        central.writeIntLe(crc); central.writeIntLe(data.size); central.writeIntLe(data.size)
        central.writeShortLe(nameBytes.size); central.writeShortLe(0); central.writeShortLe(0)
        central.writeShortLe(0); central.writeShortLe(0); central.writeIntLe(0)
        central.writeIntLe(offset.toInt())
        central.write(nameBytes)
        offset += 30 + nameBytes.size + data.size
        count++
    }

    fun finish() {
        val cdSize = central.size
        out.writeAll(central)
        out.writeIntLe(0x06054b50)
        out.writeShortLe(0); out.writeShortLe(0)
        out.writeShortLe(count); out.writeShortLe(count)
        out.writeIntLe(cdSize.toInt()); out.writeIntLe(offset.toInt())
        out.writeShortLe(0)
        out.flush()
    }

    companion object {
        /** まとめて書く（テスト用） */
        fun write(entries: List<Pair<String, ByteArray>>): ByteArray {
            val b = Buffer()
            val w = ZipWriter(b)
            entries.forEach { (n, d) -> w.add(n, d) }
            w.finish()
            return b.readByteArray()
        }
    }
}

/** 小さな zip の読み手（中央の目録から読む。圧縮なしと deflate だけ。暗号化・zip64 は断る） */
internal object ZipReader {
    class Entry(val name: String, val method: Int, val compressedSize: Long, val size: Long, val localOffset: Long, val flags: Int, val crc: Int)

    private fun u16(b: ByteArray, i: Int): Int {
        if (i < 0 || i + 2 > b.size) throw ZipException("zip が壊れています")
        return (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    }

    private fun u32(b: ByteArray, i: Int): Long {
        if (i < 0 || i + 4 > b.size) throw ZipException("zip が壊れています")
        return (u16(b, i).toLong()) or (u16(b, i + 2).toLong() shl 16)
    }

    fun entries(zip: ByteArray): List<Entry> {
        if (zip.size < 22 || u32(zip, 0) != 0x04034b50L && u32(zip, 0) != 0x06054b50L) throw ZipException("zip のファイルではありません")
        var eocd = -1
        var i = zip.size - 22
        val stop = maxOf(0, zip.size - 22 - 65535)
        while (i >= stop) {
            if (u32(zip, i) == 0x06054b50L) { eocd = i; break }
            i--
        }
        if (eocd < 0) throw ZipException("zip が壊れています（目録が見つかりません）")
        val count = u16(zip, eocd + 10)
        val cdOffset = u32(zip, eocd + 16)
        if (count == 0xffff || cdOffset == 0xffffffffL) throw ZipException("この zip の形式（zip64）には対応していません")
        var p = cdOffset.toInt()
        val list = mutableListOf<Entry>()
        repeat(count) {
            if (u32(zip, p) != 0x02014b50L) throw ZipException("zip が壊れています（目録が読めません）")
            val flags = u16(zip, p + 8)
            val method = u16(zip, p + 10)
            val crc = u32(zip, p + 16).toInt()
            val csize = u32(zip, p + 20)
            val size = u32(zip, p + 24)
            val nlen = u16(zip, p + 28)
            val xlen = u16(zip, p + 30)
            val clen = u16(zip, p + 32)
            val local = u32(zip, p + 42)
            if (p + 46 + nlen > zip.size) throw ZipException("zip が壊れています")
            val name = zip.copyOfRange(p + 46, p + 46 + nlen).decodeToString()
            if (flags and 1 != 0) throw ZipException("パスワードのかかった zip は使えません")
            list += Entry(name, method, csize, size, local, flags, crc)
            p += 46 + nlen + xlen + clen
        }
        return list
    }

    /** 中身（展開したもの） */
    fun data(zip: ByteArray, e: Entry): ByteArray {
        if (e.size >= Int.MAX_VALUE || e.compressedSize >= Int.MAX_VALUE) throw ZipException("大きすぎて読めないファイルがあります（2GB 以上）")
        val lp = e.localOffset.toInt()
        if (u32(zip, lp) != 0x04034b50L) throw ZipException("zip が壊れています")
        val start = lp + 30 + u16(zip, lp + 26) + u16(zip, lp + 28)
        val end = start.toLong() + e.compressedSize
        if (start < 0 || end > zip.size) throw ZipException("zip が壊れています")
        val raw = zip.copyOfRange(start, end.toInt())
        val out = when (e.method) {
            0 -> raw
            8 -> inflateRaw(raw, e.size)
            else -> throw ZipException("この zip の圧縮の方式には対応していません")
        }
        if (out.size.toLong() != e.size) throw ZipException("zip が壊れています（大きさが合いません）")
        if (Crc32.of(out) != e.crc) throw ZipException("zip が壊れています（中身が合いません）")
        return out
    }

    private fun inflateRaw(raw: ByteArray, expected: Long): ByteArray {
        val src = Buffer().write(raw).inflate(Inflater(true)).buffer()
        val out = Buffer()
        try {
            while (true) {
                val n = src.read(out, 8192)
                if (n == -1L) break
                // 目録の大きさより大きく展開されるもの（壊れた zip・展開爆弾）は止める
                if (out.size > expected) throw ZipException("zip が壊れています（大きさが合いません）")
            }
        } catch (x: ZipException) {
            throw x
        } catch (x: Exception) {
            throw ZipException("zip が壊れています（展開できません）")
        }
        return out.readByteArray()
    }
}

/** CRC-32（zip の検査に使う） */
internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(data: ByteArray): Int {
        var c = -1
        for (b in data) c = table[(c xor b.toInt()) and 0xff] xor (c ushr 8)
        return c.inv()
    }
}
