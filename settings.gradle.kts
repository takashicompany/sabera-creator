import java.util.Properties

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

val localProperties = Properties().apply {
    val file = file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val localSdk = providers.environmentVariable("SABERA_SDK_PATH").orNull
    ?: localProperties.getProperty("sabera.sdk.path")
if (localSdk != null) {
    val sdkApp = file(localSdk).resolve("app")
    require(sdkApp.resolve("glasses-sdk").isDirectory) { "SABERA_SDK_PATH must point to the jig-glass repository" }
    includeBuild(sdkApp) {
        name = "local-sabera-sdk"
        dependencySubstitution {
            substitute(module("jp.jig.sabera.app.sdk:sabera-app-core"))
                .using(project(":glasses-sdk:sabera-app-core"))
        }
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://sdk.sabera.glass/maven")
    }
}

rootProject.name = "plugin-maker"

// sabase（共通基盤）と sabase-plugin-maker（Claude でプラグインを作る拡張）。どちらも git submodule（git clone --recursive で取れる）
include(":sabase")
project(":sabase").projectDir = file("sabase/core")
include(":sabase-plugin-maker")
project(":sabase-plugin-maker").projectDir = file("sabase-plugin-maker/library")

// Android のアプリ
include(":app")
// iOS のアプリが使う Kotlin の framework（sabase と sabase-plugin-maker をまとめる）
include(":shared")
