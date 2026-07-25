package com.gra.bookdigest.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gra.bookdigest.core.summary.CompressionLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Пользовательские настройки пересказа. */
data class Settings(
    /** Путь к GGUF-файлу внутри приложения; пусто — модель не выбрана. */
    val modelPath: String = "",
    val compression: CompressionLevel = CompressionLevel.MEDIUM,
    /** Сколько страниц оригинала попадает в один фрагмент. */
    val pagesPerChunk: Int = 8,
    val contextSize: Int = 4096,
) {
    val hasModel: Boolean get() = modelPath.isNotBlank()
}

class SettingsStore(private val context: Context) {

    val settings: Flow<Settings> = context.dataStore.data.map { prefs -> prefs.toSettings() }

    suspend fun setModelPath(path: String) = edit { it[MODEL_PATH] = path }

    suspend fun setCompression(level: CompressionLevel) = edit { it[COMPRESSION] = level.name }

    suspend fun setPagesPerChunk(pages: Int) = edit { it[PAGES_PER_CHUNK] = pages.coerceIn(1, 40) }

    suspend fun setContextSize(size: Int) = edit { it[CONTEXT_SIZE] = size.coerceIn(1024, 32768) }

    suspend fun current(): Settings = settings.first()

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private fun Preferences.toSettings() = Settings(
        modelPath = this[MODEL_PATH].orEmpty(),
        compression = this[COMPRESSION]
            ?.let { runCatching { CompressionLevel.valueOf(it) }.getOrNull() }
            ?: CompressionLevel.MEDIUM,
        pagesPerChunk = this[PAGES_PER_CHUNK] ?: 8,
        contextSize = this[CONTEXT_SIZE] ?: 4096,
    )

    private companion object {
        val MODEL_PATH = stringPreferencesKey("model_path")
        val COMPRESSION = stringPreferencesKey("compression")
        val PAGES_PER_CHUNK = intPreferencesKey("pages_per_chunk")
        val CONTEXT_SIZE = intPreferencesKey("context_size")
    }
}
