// Плагины объявляются в build-файлах модулей, а не здесь: тогда Gradle не пытается
// разрешить Android Gradle Plugin, когда модуль :app исключён из сборки
// (см. settings.gradle.kts).

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
