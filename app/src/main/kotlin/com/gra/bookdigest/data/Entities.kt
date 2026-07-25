package com.gra.bookdigest.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Состояние пересказа книги. */
enum class BookStatus {
    /** Импортирована, пересказ ещё не запускался. */
    IMPORTED,

    /** Пересказ идёт прямо сейчас. */
    SUMMARIZING,

    /** Пересказаны все фрагменты. */
    READY,

    /** Часть фрагментов не удалась — книгу можно дочитать и досчитать позже. */
    PARTIAL,
}

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String,
    val language: String,
    /** Копия .epub внутри приложения: исходный URI может стать недоступным. */
    @ColumnInfo(name = "file_path") val filePath: String,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "chunk_count") val chunkCount: Int,
    @ColumnInfo(name = "char_count") val charCount: Int,
    @ColumnInfo(name = "pages_per_chunk") val pagesPerChunk: Int,
    @ColumnInfo(name = "compression") val compression: String,
    val status: BookStatus,
    /** Обзор всей книги — появляется после пересказа всех фрагментов. */
    val digest: String? = null,
    /** На каком фрагменте читатель остановился. */
    @ColumnInfo(name = "last_chunk") val lastChunk: Int = 0,
)

@Entity(
    tableName = "chunks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("book_id"), Index(value = ["book_id", "idx"], unique = true)],
)
data class ChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    /** Порядковый номер фрагмента в книге, начиная с нуля. */
    val idx: Int,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String,
    val text: String,
    val summary: String? = null,
)

/** Строка списка книг: без текста фрагментов, чтобы список открывался мгновенно. */
data class BookSummaryRow(
    val id: Long,
    val title: String,
    val author: String,
    @ColumnInfo(name = "chunk_count") val chunkCount: Int,
    @ColumnInfo(name = "char_count") val charCount: Int,
    val status: BookStatus,
    @ColumnInfo(name = "last_chunk") val lastChunk: Int,
    @ColumnInfo(name = "summarized_count") val summarizedCount: Int,
    @ColumnInfo(name = "added_at") val addedAt: Long,
)
