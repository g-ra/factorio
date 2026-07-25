package com.gra.bookdigest.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.data.BookEntity
import com.gra.bookdigest.data.ChunkEntity
import com.gra.bookdigest.data.LibraryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Один «разворот» читалки: пересказ фрагмента плюс его оригинал. */
data class ReaderPage(
    val index: Int,
    val chapterTitle: String,
    val summary: String?,
    val original: String,
) {
    val originalPages: Double get() = original.length.toDouble() / Chunk.CHARS_PER_PAGE
}

class ReaderViewModel(app: Application, private val bookId: Long) : AndroidViewModel(app) {

    private val repository = LibraryRepository(app)

    val book: StateFlow<BookEntity?> = repository.observeBook(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val pages: StateFlow<List<ReaderPage>> = repository.observeChunks(bookId)
        .map { chunks -> chunks.map(ChunkEntity::toPage) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _showOriginal = MutableStateFlow(false)
    val showOriginal: StateFlow<Boolean> = _showOriginal.asStateFlow()

    private val _fontScale = MutableStateFlow(1.0f)
    val fontScale: StateFlow<Float> = _fontScale.asStateFlow()

    fun toggleOriginal() {
        _showOriginal.value = !_showOriginal.value
    }

    fun setFontScale(scale: Float) {
        _fontScale.value = scale.coerceIn(0.8f, 1.6f)
    }

    /** Запоминаем позицию чтения, чтобы книга открывалась там же. */
    fun rememberPosition(index: Int) {
        viewModelScope.launch { repository.updateLastChunk(bookId, index) }
    }

    companion object {
        fun factory(bookId: Long): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ReaderViewModel(this[APPLICATION_KEY] as Application, bookId)
            }
        }
    }
}

private fun ChunkEntity.toPage() = ReaderPage(
    index = idx,
    chapterTitle = chapterTitle,
    summary = summary,
    original = text,
)
