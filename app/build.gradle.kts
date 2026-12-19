// SABERA Creator（Android）。画面とグラスの表示は shared（Android と iOS で共通）にある。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

apply(from = rootProject.file("builtin-keys.gradle.kts"))
@Suppress("UNCHECKED_CAST")
val builtInKeys = extra["builtInKeys"] as Map<String, String>
fun quoted(s: String?) = "\"" + (s ?: "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// プロジェクト直下の app.json と plugins/、sabase の sabera.js（sdk/）をまとめて assets/sabase/ に入れる。
// 同梱後の並び: sabase/app.json、sabase/sdk/sabera.js、sabase/plugins/<名前>/...
val sabaseDir: File = project(":sabase").projectDir.parentFile
val bundleOut = layout.buildDirectory.dir("generated/sabaseAssets")
val bundlePlugins by tasks.registering(Sync::class) {
    from(rootDir.resolve("app.json")) { into("sabase") }
    from(rootDir.resolve("plugins")) { into("sabase/plugins") }
    from(sabaseDir.resolve("sdk")) { into("sabase/sdk") }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    into(bundleOut)
}

android {
    namespace = "glass.sabase.pluginmaker.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "company.takashi.sabera_creator"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        // アプリに内蔵するキー（secrets.properties から。無ければ空）。この APK にはキーがそのまま入るので、公開して配らない
        buildConfigField("String", "BUILT_IN_CLAUDE_KEY", quoted(builtInKeys["claude"]))
        buildConfigField("String", "BUILT_IN_SPEECHMATICS_KEY", quoted(builtInKeys["speechmatics"]))
    }

    buildFeatures { buildConfig = true }

    // デバッグ版だけに入るもの（台本の Claude・自動操作）
    sourceSets["debug"].java.srcDir(rootProject.file("debug"))

    sourceSets["main"].assets.srcDir(bundleOut.get().asFile)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

tasks.named("preBuild") { dependsOn(bundlePlugins) }
tasks.matching { it.name.endsWith("Assets") && it.name.startsWith("merge") }.configureEach { dependsOn(bundlePlugins) }

dependencies {
    implementation(project(":shared"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(compose.material3)
    implementation("androidx.activity:activity-compose:1.10.0")
}
