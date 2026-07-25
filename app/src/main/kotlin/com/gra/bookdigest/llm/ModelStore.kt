package com.gra.bookdigest.llm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Хранит GGUF-модель внутри приложения.
 *
 * Копирование нужно потому, что llama.cpp открывает модель по обычному пути и
 * mmap-ит её; content-URI из системного выбора файлов для этого не годится.
 * Файл большой (гигабайты), поэтому копирование идёт с прогрессом и держится
 * только одна модель за раз.
 */
class ModelStore(private val context: Context) {

    private val dir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    fun current(): File? = dir.listFiles()?.firstOrNull { it.isFile && it.extension == "gguf" }

    suspend fun copyIn(uri: Uri, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val name = displayName(uri).ifBlank { "model.gguf" }
        val total = sizeOf(uri)
        clear()

        val target = File(dir, sanitize(name))
        val temp = File(dir, sanitize(name) + ".part")

        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().buffered().use { output ->
                val buffer = ByteArray(1 shl 20)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (total > 0) onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        } ?: error("не удалось открыть файл модели")

        if (!temp.renameTo(target)) {
            temp.delete()
            error("не удалось сохранить модель")
        }
        target
    }

    /** Удаляет всё содержимое папки моделей, включая недокопированные `.part`. */
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount > 0) {
                    cursor.getString(0)?.let { return it }
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    private fun sizeOf(uri: Uri): Long {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount > 0 && !cursor.isNull(0)) {
                    return cursor.getLong(0)
                }
            }
        return -1
    }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        return if (cleaned.endsWith(".gguf")) cleaned else "$cleaned.gguf"
    }
}
