// アプリに内蔵するキーを読む（Android の app と iOS の shared の両方が使う）。
// secrets.properties（コミットしない）に書いたファイルから、ビルドのときに読む。
// -PnoBuiltInKeys を付けると、ファイルがあっても内蔵しない。
import java.util.Properties

val builtInKeys: Map<String, String> = run {
    val root = rootProject.projectDir
    val f = root.resolve("secrets.properties")
    if (!f.exists() || project.hasProperty("noBuiltInKeys")) return@run emptyMap()
    val props = Properties().apply { f.inputStream().use { load(it) } }
    fun read(prop: String): String? {
        val path = props.getProperty(prop)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val file = root.resolve(path).let { if (it.exists()) it else File(path) }
        return file.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    }
    buildMap {
        read("claude.key.file")?.let { put("claude", it) }
        read("speechmatics.key.file")?.let { put("speechmatics", it) }
    }
}
extra["builtInKeys"] = builtInKeys
