package com.gra.bookdigest.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gra.bookdigest.core.epub.EpubFormatException
import com.gra.bookdigest.data.BookSummaryRow
import com.gra.bookdigest.data.LibraryRepository
import com.gra.bookdigest.data.SettingsStore
import com.gra.bookdigest.summary.SummaryService
import com.gra.bookdigest.summary.SummaryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = LibraryRepository(app)
    private val settingsStore = SettingsStore(app)

    val books: StateFlow<List<BookSummaryRow>> = repository.observeLibrary()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val summaryState: StateFlow<SummaryState> = SummaryService.controller(app).state

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun import(uri: Uri, startSummarizing: Boolean) {
        viewModelScope.launch {
            _importing.value = true
            try {
                val settings = settingsStore.current()
                val result = repository.importEpub(uri, settings.pagesPerChunk, settings.compression)
                _message.value = "«${result.title}»: ${result.chunkCount} фрагментов"
                if (startSummarizing) {
                    SummaryService.start(getApplication(), result.bookId)
                }
            } catch (e: EpubFormatException) {
                _message.value = e.message ?: "Не удалось разобрать книгу"
            } catch (e: Exception) {
                _message.value = "Не удалось импортировать: ${e.message}"
            } finally {
                _importing.value = false
            }
        }
    }

    fun summarize(bookId: Long) = SummaryService.start(getApplication(), bookId)

    fun stopSummarizing() = SummaryService.stop(getApplication())

    fun delete(bookId: Long) {
        viewModelScope.launch { repository.deleteBook(bookId) }
    }

    fun resummarize(bookId: Long) {
        viewModelScope.launch {
            repository.resetSummaries(bookId)
            SummaryService.start(getApplication(), bookId)
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
