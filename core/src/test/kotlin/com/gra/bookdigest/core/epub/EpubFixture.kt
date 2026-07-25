package com.gra.bookdigest.core.epub

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Генератор тестовых EPUB. Собирает настоящий zip той же структуры, что и
 * реальные книги, — включая вложенную папку OEBPS и относительные ссылки.
 */
object EpubFixture {

    fun files(
        epub3: Boolean = true,
        title: String = "Тайна старого маяка",
        author: String = "Анна Петрова",
        language: String = "ru",
        chapters: List<Pair<String, String>> = defaultChapters(),
    ): Map<String, String> {
        val manifest = StringBuilder()
        val spine = StringBuilder()
        val files = linkedMapOf<String, String>()

        files["mimetype"] = "application/epub+zip"
        files["META-INF/container.xml"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()

        chapters.forEachIndexed { i, (chapterTitle, body) ->
            val name = "chapter${i + 1}.xhtml"
            files["OEBPS/text/$name"] = chapterXhtml(chapterTitle, body)
            manifest.append("""<item id="ch${i + 1}" href="text/$name" media-type="application/xhtml+xml"/>""")
            spine.append("""<itemref idref="ch${i + 1}"/>""")
        }

        if (epub3) {
            manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            files["OEBPS/nav.xhtml"] = navXhtml(chapters)
        } else {
            manifest.append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
            files["OEBPS/toc.ncx"] = ncx(chapters)
        }

        files["OEBPS/content.opf"] = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="${if (epub3) "3.0" else "2.0"}" unique-identifier="bookid">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>$title</dc:title>
                <dc:creator>$author</dc:creator>
                <dc:language>$language</dc:language>
                <dc:identifier id="bookid">urn:uuid:test-0001</dc:identifier>
              </metadata>
              <manifest>$manifest</manifest>
              <spine${if (epub3) "" else " toc=\"ncx\""}>$spine</spine>
            </package>
        """.trimIndent()

        return files
    }

    fun write(target: File, files: Map<String, String> = files()): File {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return target
    }

    private fun chapterXhtml(title: String, body: String): String = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml">
          <head><title>$title</title><style>p { margin: 0 }</style></head>
          <body>
            <h1>$title</h1>
            $body
          </body>
        </html>
    """.trimIndent()

    private fun navXhtml(chapters: List<Pair<String, String>>): String {
        val items = chapters.mapIndexed { i, (t, _) ->
            """<li><a href="text/chapter${i + 1}.xhtml">$t</a></li>"""
        }.joinToString("\n")
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
              <body>
                <nav epub:type="toc"><ol>$items</ol></nav>
              </body>
            </html>
        """.trimIndent()
    }

    private fun ncx(chapters: List<Pair<String, String>>): String {
        val points = chapters.mapIndexed { i, (t, _) ->
            """
            <navPoint id="np${i + 1}" playOrder="${i + 1}">
              <navLabel><text>$t</text></navLabel>
              <content src="text/chapter${i + 1}.xhtml"/>
            </navPoint>
            """.trimIndent()
        }.joinToString("\n")
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>$points</navMap>
            </ncx>
        """.trimIndent()
    }

    fun defaultChapters(): List<Pair<String, String>> = listOf(
        "Глава первая. Приезд" to paragraphs(
            "Смотритель Игнат Ковалёв сошёл с парома двадцать третьего сентября.",
            "Маяк стоял на скале уже сто сорок лет и ни разу не гас дольше одной ночи.",
            "В журнале за прошлый год не хватало трёх страниц &mdash; их вырвали аккуратно, по линейке.",
        ),
        "Глава вторая. Журнал" to paragraphs(
            "Ночью Игнат нашёл в кладовой ящик с письмами прежнего смотрителя.",
            "Письма были адресованы человеку, которого в посёлке никто не помнил.",
            "К утру шторм усилился, и связь с берегом пропала на четыре дня.",
        ),
    )

    private fun paragraphs(vararg lines: String): String =
        lines.joinToString("\n") { "<p>$it</p>" }
}
