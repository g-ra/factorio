package com.gra.bookdigest.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.room.withTransaction
import com.gra.bookdigest.core.epub.EpubParser
import com.gra.bookdigest.core.epub.ZipEpubSource
import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.summary.CompressionLevel
import com.gra.bookdigest.core.text.ChunkOptions
import com.gra.bookdigest.core.text.Chunker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/** Что импортировалось: id книги и её название — для сообщения пользователю. */
data class ImportResult(val bookId: Long, val title: String, val chunkCount: Int)

/**
 * Единственная точка входа к данным библиотеки.
 *
 * Импорт копирует .epub внутрь приложения: URI из системного выбора файлов
 * живёт недолго, а книга нужна и через месяц.
 */
class LibraryRepository(
    private val context: Context,
    private val database: BookDatabase = BookDatabase.get(context),
) {

    private val dao: BookDao = database.bookDao()

    fun observeLibrary(): Flow<List<BookSummaryRow>> = dao.observeLibrary()

    fun observeBook(bookId: Long): Flow<BookEntity?> = dao.observeBook(bookId)

    fun observeChunks(bookId: Long): Flow<List<ChunkEntity>> = dao.observeChunks(bookId)

    suspend fun getBook(bookId: Long): BookEntity? = dao.getBook(bookId)

    suspend fun getChunks(bookId: Long): List<ChunkEntity> = dao.getChunks(bookId)

    suspend fun saveSummary(bookId: Long, index: Int, summary: String) =
        dao.saveSummary(bookId, index, summary)

    suspend fun updateStatus(bookId: Long, status: BookStatus) = dao.updateStatus(bookId, status)

    suspend fun updateDigest(bookId: Long, digest: String) = dao.updateDigest(bookId, digest)

    suspend fun updateLastChunk(bookId: Long, index: Int) = dao.updateLastChunk(bookId, index)

    /** Сбрасывает пересказы, чтобы пересчитать книгу с другими настройками. */
    suspend fun resetSummaries(bookId: Long) {
        dao.clearSummaries(bookId)
        dao.updateStatus(bookId, BookStatus.IMPORTED)
    }

    suspend fun deleteBook(bookId: Long) {
        val path = dao.getFilePath(bookId)
        dao.deleteBook(bookId)
        path?.let { runCatching { File(it).delete() } }
    }

    /**
     * Импортирует книгу: копирует файл, разбирает EPUB, режет на фрагменты
     * и сохраняет всё одной транзакцией.
     */
    suspend fun importEpub(
        uri: Uri,
        pagesPerChunk: Int,
        compression: CompressionLevel,
    ): ImportResult = withContext(Dispatchers.IO) {
        val booksDir = File(context.filesDir, "books").apply { mkdirs() }
        val target = File(booksDir, "${System.currentTimeMillis()}-${sanitize(displayName(uri))}")

        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        } ?: error("Не удалось открыть файл книги")

        try {
            val book = ZipEpubSource(target).use { source -> EpubParser().parse(source) }
            val chunks = Chunker.chunk(book, ChunkOptions(pagesPerChunk = pagesPerChunk))

            val entity = BookEntity(
                title = book.title,
                author = book.author,
                language = book.language,
                filePath = target.absolutePath,
                addedAt = System.currentTimeMillis(),
                chunkCount = chunks.size,
                charCount = book.charCount,
                pagesPerChunk = pagesPerChunk,
                compression = compression.name,
                status = BookStatus.IMPORTED,
            )
            val bookId = database.withTransaction {
                val id = dao.insertBook(entity)
                dao.insertChunks(chunks.map { it.toEntity(id) })
                id
            }
            Log.i(TAG, "импортирована книга «${book.title}»: ${chunks.size} фрагментов")
            ImportResult(bookId, book.title, chunks.size)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    private fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount > 0) {
                    cursor.getString(0)?.let { return it }
                }
            }
        return uri.lastPathSegment ?: "book.epub"
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^\\p{L}\\p{Nd}._-]"), "_").take(80)

    private companion object {
        const val TAG = "bookdigest"
    }
}

fun Chunk.toEntity(bookId: Long) = ChunkEntity(
    bookId = bookId,
    idx = index,
    chapterIndex = chapterIndex,
    chapterTitle = chapterTitle,
    text = text,
)

fun ChunkEntity.toChunk() = Chunk(
    index = idx,
    chapterIndex = chapterIndex,
    chapterTitle = chapterTitle,
    text = text,
)
