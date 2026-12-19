// アプリの画面とグラスの表示（Android と iOS で共通の Compose）。
// iOS では、ここから Swift が使う Kotlin の framework（SaberaAppSDK）を作る。sabase と sabase-plugin-maker もまとめて 1 つにする
// （iOS のアプリには Kotlin の framework を 1 つしか入れられないため）。
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

apply(from = rootProject.file("builtin-keys.gradle.kts"))
@Suppress("UNCHECKED_CAST")
val builtInKeys = extra["builtInKeys"] as Map<String, String>

// アプリに内蔵するキーを Kotlin のファイルにする（build/ の中に作るのでコミットされない）。この IPA にはキーがそのまま入る
val generateBuiltInKeys by tasks.registering {
    val out = layout.buildDirectory.dir("generated/builtInKeys")
    val claude = builtInKeys["claude"] ?: ""
    val speech = builtInKeys["speechmatics"] ?: ""
    inputs.property("hash", (claude + "\n" + speech).hashCode())
    outputs.dir(out)
    doLast {
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
        val f = out.get().file("glass/sabase/pluginmaker/app/BuiltInKeys.generated.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            "package glass.sabase.pluginmaker.app\n\n" +
                "internal object GeneratedKeys {\n" +
                "    const val CLAUDE: String = ${q(claude)}\n" +
                "    const val SPEECHMATICS: String = ${q(speech)}\n" +
                "}\n",
        )
    }
}

// Xcode の Release 構成のときは、デバッグ用のもの（台本の Claude・自動操作）を入れない
val xcodeConfiguration: String? = System.getenv("CONFIGURATION")
val includeDebug = xcodeConfiguration?.equals("Release", ignoreCase = true) != true

kotlin {
    androidTarget {
        compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "SaberaAppSDK"
            isStatic = true
            binaryOption("bundleId", "glass.sabase.pluginmaker.shared")
            export(project(":sabase"))
            export(project(":sabase-plugin-maker"))
            export("jp.jig.sabera.app.sdk:sabera-app-core:1.3.1")
        }
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":sabase"))
            api(project(":sabase-plugin-maker"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
            // URL のプラグインのページの題名を取る（エンジンは sabase-plugin-maker が入れる okhttp / darwin）
            implementation("io.ktor:ktor-client-core:3.6.3")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.10.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
            implementation("com.squareup.okio:okio-fakefilesystem:3.18.2")
        }
        iosMain {
            kotlin.srcDir(generateBuiltInKeys)
            if (includeDebug) {
                kotlin.srcDir("src/iosDebug/kotlin")
                kotlin.srcDir(rootProject.file("debug"))
            } else {
                kotlin.srcDir("src/iosRelease/kotlin")
            }
            dependencies {
                api("jp.jig.sabera.app.sdk:sabera-app-core:1.3.1")
            }
        }
    }
}

android {
    namespace = "glass.sabase.pluginmaker.app.shared"
    compileSdk = 37
    defaultConfig { minSdk = 31 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
