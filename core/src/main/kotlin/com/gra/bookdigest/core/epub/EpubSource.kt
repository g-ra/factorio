package com.gra.bookdigest.core.epub

import java.io.Closeable
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

/**
 * Доступ к содержимому EPUB по внутренним путям.
 * Абстракция нужна, чтобы парсер можно было тестировать без настоящего zip-файла.
 */
interface EpubSource {
    /** Возвращает содержимое записи как текст или `null`, если записи нет. */
    fun readText(path: String): String?

    /** Все пути внутри архива. */
    fun entries(): List<String>
}

/** Источник поверх настоящего .epub (zip). */
class ZipEpubSource(file: File) : EpubSource, Closeable {

    private val zip = ZipFile(file)

    /** Нормализованный путь -> исходное имя записи в архиве. */
    private val index: Map<String, String> = buildMap {
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory) {
                put(EpubPaths.normalize(entry.name), entry.name)
            }
        }
    }

    override fun readText(path: String): String? {
        val key = EpubPaths.normalize(path)
        val name = index[key] ?: index[EpubPaths.normalize(URLDecoder.decode(key, StandardCharsets.UTF_8))]
        val entry = name?.let { zip.getEntry(it) } ?: return null
        return zip.getInputStream(entry).use { stream ->
            stream.readBytes().toString(StandardCharsets.UTF_8).removePrefix("\uFEFF")
        }
    }

    override fun entries(): List<String> = index.keys.sorted()

    override fun close() = zip.close()
}

/** Источник в памяти — используется в тестах. */
class InMemoryEpubSource(files: Map<String, String>) : EpubSource {

    private val index: Map<String, String> = files.mapKeys { EpubPaths.normalize(it.key) }

    override fun readText(path: String): String? = index[EpubPaths.normalize(path)]

    override fun entries(): List<String> = index.keys.sorted()
}

/** Работа с путями внутри EPUB: они всегда относительные и через `/`. */
object EpubPaths {

    /** Убирает `./`, разрешает `../`, срезает якорь и ведущий слеш. */
    fun normalize(raw: String): String {
        val withoutFragment = raw.substringBefore('#').substringBefore('?')
        val parts = withoutFragment.replace('\\', '/').split('/')
        val stack = ArrayDeque<String>()
        for (part in parts) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    /** Разрешает ссылку [href] относительно файла [base]. */
    fun resolve(base: String, href: String): String {
        if (href.startsWith("/")) return normalize(href)
        val dir = base.substringBeforeLast('/', missingDelimiterValue = "")
        return normalize(if (dir.isEmpty()) href else "$dir/$href")
    }
}
