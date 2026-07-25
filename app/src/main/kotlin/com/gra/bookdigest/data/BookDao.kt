package com.gra.bookdigest.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.TypeConverter
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter
    fun statusToString(status: BookStatus): String = status.name

    @TypeConverter
    fun stringToStatus(raw: String): BookStatus =
        runCatching { BookStatus.valueOf(raw) }.getOrDefault(BookStatus.IMPORTED)
}

@Dao
interface BookDao {

    @Query(
        """
        SELECT b.id, b.title, b.author, b.chunk_count, b.char_count, b.status,
               b.last_chunk, b.added_at,
               (SELECT COUNT(*) FROM chunks c WHERE c.book_id = b.id AND c.summary IS NOT NULL)
                   AS summarized_count
        FROM books b
        ORDER BY b.added_at DESC
        """
    )
    fun observeLibrary(): Flow<List<BookSummaryRow>>

    @Query("SELECT * FROM books WHERE id = :bookId")
    fun observeBook(bookId: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun getBook(bookId: Long): BookEntity?

    @Query("SELECT * FROM chunks WHERE book_id = :bookId ORDER BY idx")
    fun observeChunks(bookId: Long): Flow<List<ChunkEntity>>

    @Query("SELECT * FROM chunks WHERE book_id = :bookId ORDER BY idx")
    suspend fun getChunks(bookId: Long): List<ChunkEntity>

    @Insert
    suspend fun insertBook(book: BookEntity): Long

    @Insert
    suspend fun insertChunks(chunks: List<ChunkEntity>)

    @Query("UPDATE chunks SET summary = :summary WHERE book_id = :bookId AND idx = :index")
    suspend fun saveSummary(bookId: Long, index: Int, summary: String)

    @Query("UPDATE books SET status = :status WHERE id = :bookId")
    suspend fun updateStatus(bookId: Long, status: BookStatus)

    @Query("UPDATE books SET digest = :digest WHERE id = :bookId")
    suspend fun updateDigest(bookId: Long, digest: String)

    @Query("UPDATE books SET last_chunk = :index WHERE id = :bookId")
    suspend fun updateLastChunk(bookId: Long, index: Int)

    @Query("UPDATE chunks SET summary = NULL WHERE book_id = :bookId")
    suspend fun clearSummaries(bookId: Long)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBook(bookId: Long)

    @Query("SELECT file_path FROM books WHERE id = :bookId")
    suspend fun getFilePath(bookId: Long): String?
}
