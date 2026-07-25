package com.gra.bookdigest.core.epub

import com.gra.bookdigest.core.model.BlockKind
import com.gra.bookdigest.core.model.EpubBook
import com.gra.bookdigest.core.model.EpubChapter
import com.gra.bookdigest.core.model.TextBlock
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

class EpubFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Разбор EPUB 2 и EPUB 3: метаданные, порядок глав из spine, заголовки из
 * оглавления (nav или NCX) и текст глав, разложенный на абзацы.
 */
class EpubParser {

    fun parse(source: EpubSource): EpubBook {
        val opfPath = findOpfPath(source)
        val opfXml = source.readText(opfPath)
            ?: throw EpubFormatException("Не найден OPF-файл: $opfPath")
        val opf = Jsoup.parse(opfXml, "", Parser.xmlParser())

        val metadata = opf.firstByLocalName("metadata")
        val title = metadata?.metaValue("title").orEmpty().ifBlank { "Без названия" }
        val author = metadata?.metaValue("creator").orEmpty()
        val language = metadata?.metaValue("language").orEmpty().take(2).lowercase()

        val manifest = readManifest(opf, opfPath)
        val spine = readSpine(opf, manifest)
        if (spine.isEmpty()) throw EpubFormatException("В книге нет ни одной главы (пустой spine)")

        val tocTitles = readToc(source, opf, manifest, opfPath)

        val chapters = mutableListOf<EpubChapter>()
        for (item in spine) {
            val xhtml = source.readText(item.path) ?: continue
            val blocks = extractBlocks(xhtml)
            if (blocks.isEmpty()) continue
            val chapterTitle = tocTitles[item.path]
                ?: blocks.firstOrNull { it.kind == BlockKind.HEADING }?.text
                ?: "Глава ${chapters.size + 1}"
            chapters += EpubChapter(
                index = chapters.size,
                title = chapterTitle.trim().take(200),
                href = item.path,
                blocks = blocks,
            )
        }
        if (chapters.isEmpty()) throw EpubFormatException("Не удалось извлечь текст ни из одной главы")

        return EpubBook(
            title = title.trim(),
            author = author.trim(),
            language = language,
            chapters = chapters,
        )
    }

    // --- OPF -----------------------------------------------------------------

    private fun findOpfPath(source: EpubSource): String {
        val container = source.readText("META-INF/container.xml")
        if (container != null) {
            val doc = Jsoup.parse(container, "", Parser.xmlParser())
            val fullPath = doc.allByLocalName("rootfile")
                .firstOrNull { it.attr("full-path").isNotBlank() }
                ?.attr("full-path")
            if (!fullPath.isNullOrBlank()) return EpubPaths.normalize(fullPath)
        }
        // Некоторые книги приходят без корректного container.xml.
        return source.entries().firstOrNull { it.endsWith(".opf", ignoreCase = true) }
            ?: throw EpubFormatException("Это не похоже на EPUB: нет META-INF/container.xml и .opf")
    }

    private data class ManifestItem(
        val id: String,
        val path: String,
        val mediaType: String,
        val properties: String,
    )

    private fun readManifest(opf: Document, opfPath: String): Map<String, ManifestItem> =
        opf.allByLocalName("item")
            .filter { it.parent()?.localName() == "manifest" }
            .mapNotNull { element ->
                val id = element.attr("id")
                val href = element.attr("href")
                if (id.isBlank() || href.isBlank()) return@mapNotNull null
                id to ManifestItem(
                    id = id,
                    path = EpubPaths.resolve(opfPath, href),
                    mediaType = element.attr("media-type"),
                    properties = element.attr("properties"),
                )
            }
            .toMap()

    private fun readSpine(opf: Document, manifest: Map<String, ManifestItem>): List<ManifestItem> =
        opf.allByLocalName("itemref")
            .mapNotNull { manifest[it.attr("idref")] }
            .filter { it.mediaType.isBlank() || it.mediaType.contains("html", ignoreCase = true) }

    // --- Оглавление ----------------------------------------------------------

    /** Возвращает соответствие «путь главы -> заголовок». */
    private fun readToc(
        source: EpubSource,
        opf: Document,
        manifest: Map<String, ManifestItem>,
        opfPath: String,
    ): Map<String, String> {
        val nav = manifest.values.firstOrNull { it.properties.split(' ').contains("nav") }
        if (nav != null) {
            source.readText(nav.path)?.let { xhtml ->
                val titles = readNavToc(xhtml, nav.path)
                if (titles.isNotEmpty()) return titles
            }
        }
        val ncxId = opf.firstByLocalName("spine")?.attr("toc").orEmpty()
        val ncx = manifest[ncxId]
            ?: manifest.values.firstOrNull { it.mediaType.contains("ncx", ignoreCase = true) }
            ?: manifest.values.firstOrNull { it.path.endsWith(".ncx", ignoreCase = true) }
        if (ncx != null) {
            source.readText(ncx.path)?.let { xml ->
                return readNcxToc(xml, ncx.path)
            }
        }
        // Последняя попытка: единственный .ncx где угодно в архиве.
        val strayNcx = source.entries().firstOrNull { it.endsWith(".ncx", ignoreCase = true) }
        if (strayNcx != null) {
            source.readText(strayNcx)?.let { return readNcxToc(it, strayNcx) }
        }
        return emptyMap()
    }

    private fun readNavToc(xhtml: String, navPath: String): Map<String, String> {
        val doc = Jsoup.parse(xhtml, "", Parser.xmlParser())
        val navs = doc.allByLocalName("nav")
        val toc = navs.firstOrNull { it.attributes().any { a -> a.value == "toc" } } ?: navs.firstOrNull()
        val scope = toc ?: doc
        val result = LinkedHashMap<String, String>()
        for (link in scope.allByLocalName("a")) {
            val href = link.attr("href")
            if (href.isBlank()) continue
            val text = link.text().normalizeSpaces()
            if (text.isEmpty()) continue
            result.putIfAbsent(EpubPaths.resolve(navPath, href), text)
        }
        return result
    }

    private fun readNcxToc(xml: String, ncxPath: String): Map<String, String> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val result = LinkedHashMap<String, String>()
        for (point in doc.allByLocalName("navPoint")) {
            val src = point.allByLocalName("content").firstOrNull()?.attr("src").orEmpty()
            if (src.isBlank()) continue
            val label = point.allByLocalName("navLabel").firstOrNull()
                ?.allByLocalName("text")?.firstOrNull()?.text()?.normalizeSpaces()
                ?: point.text().normalizeSpaces()
            if (label.isEmpty()) continue
            result.putIfAbsent(EpubPaths.resolve(ncxPath, src), label)
        }
        return result
    }

    // --- XHTML -> блоки ------------------------------------------------------

    /** Разбирает главу в плоский список абзацев и заголовков. */
    fun extractBlocks(xhtml: String): List<TextBlock> {
        val doc = Jsoup.parse(xhtml)
        doc.select("script, style, svg, figure > img, sup.footnote").remove()
        val body = doc.body()
        val blocks = mutableListOf<TextBlock>()
        collectBlocks(body, blocks)
        return blocks
    }

    private fun collectBlocks(element: Element, out: MutableList<TextBlock>) {
        for (child in element.children()) {
            val tag = child.normalName()
            when {
                tag in SKIP_TAGS -> Unit

                tag in HEADING_TAGS -> {
                    val text = child.blockText()
                    if (text.isNotEmpty()) {
                        out += TextBlock.heading(tag.substring(1).toIntOrNull() ?: 1, text)
                    }
                }

                tag in BLOCK_TAGS && !child.hasBlockDescendant() -> {
                    val text = child.blockText()
                    if (text.isNotEmpty()) out += TextBlock.paragraph(text)
                }

                else -> collectBlocks(child, out)
            }
        }
    }

    private companion object {
        val SKIP_TAGS = setOf("script", "style", "nav", "svg", "audio", "video", "head", "template")
        val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val BLOCK_TAGS = setOf(
            "p", "div", "li", "blockquote", "pre", "dd", "dt", "td", "th",
            "caption", "figcaption", "section", "article", "aside", "main",
        )
    }
}

// --- Мелкие помощники для jsoup ----------------------------------------------

private fun Element.localName(): String = normalName().substringAfter(':')

private fun Element.allByLocalName(name: String): List<Element> =
    getAllElements().filter { it.localName().equals(name, ignoreCase = true) }

private fun Document.allByLocalName(name: String): List<Element> =
    getAllElements().filter { it.localName().equals(name, ignoreCase = true) }

private fun Document.firstByLocalName(name: String): Element? = allByLocalName(name).firstOrNull()

private fun Element.firstByLocalName(name: String): Element? = allByLocalName(name).firstOrNull()

/** Значение Dublin Core элемента (`dc:title` и т.п.) внутри `<metadata>`. */
private fun Element.metaValue(name: String): String? =
    children().firstOrNull { it.localName().equals(name, ignoreCase = true) }
        ?.text()?.normalizeSpaces()?.takeIf { it.isNotEmpty() }

private fun Element.hasBlockDescendant(): Boolean =
    getAllElements().any { it !== this && (it.normalName() in BLOCK_LIKE) }

private val BLOCK_LIKE = setOf(
    "p", "div", "li", "blockquote", "pre", "dd", "dt", "td", "th",
    "caption", "figcaption", "section", "article", "aside", "main",
    "h1", "h2", "h3", "h4", "h5", "h6",
)

private fun Element.blockText(): String {
    // <br> и <p> внутри jsoup уже дают пробелы в wholeText/text(); text() достаточно.
    return text().normalizeSpaces()
}

internal fun String.normalizeSpaces(): String =
    replace(' ', ' ').replace(Regex("\\s+"), " ").trim()
