pluginManagement {
    repositories {
        // mavenCentral идёт первым намеренно: модуль :core собирается и тестируется
        // без Android SDK, и в таком окружении репозиторий Google может быть недоступен.
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "BookDigest"

include(":core")

// :app требует Android SDK. Если SDK не настроен (нет local.properties и не задан
// ANDROID_HOME), модуль исключается, чтобы `./gradlew :core:test` работал в любом
// окружении — в том числе в CI без Android SDK.
val androidSdkConfigured: Boolean = run {
    if (System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null) return@run true
    val localProps = rootDir.resolve("local.properties")
    localProps.isFile && localProps.readLines().any { it.trimStart().startsWith("sdk.dir") }
}

if (androidSdkConfigured) {
    include(":app")
} else {
    logger.lifecycle(
        "[BookDigest] Android SDK не найден — модуль :app пропущен. " +
            "Откройте проект в Android Studio или задайте ANDROID_HOME, чтобы собрать APK. " +
            "Модуль :core собирается и тестируется без SDK."
    )
}
