package com.gra.bookdigest.ui

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gra.bookdigest.BuildConfig
import com.gra.bookdigest.core.summary.CompressionLevel
import com.gra.bookdigest.data.Settings
import com.gra.bookdigest.data.SettingsStore
import com.gra.bookdigest.llm.ModelStore
import com.gra.bookdigest.llm.NativeLlm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SettingsStore(app)
    private val modelStore = ModelStore(app)

    val settings: StateFlow<Settings> = store.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Settings())

    private val _importProgress = MutableStateFlow<Float?>(null)
    val importProgress: StateFlow<Float?> = _importProgress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            _error.value = null
            try {
                val file = modelStore.copyIn(uri) { fraction -> _importProgress.value = fraction }
                store.setModelPath(file.absolutePath)
            } catch (e: Exception) {
                _error.value = "Не удалось скопировать модель: ${e.message}"
            } finally {
                _importProgress.value = null
            }
        }
    }

    fun removeModel() {
        viewModelScope.launch {
            modelStore.clear()
            store.setModelPath("")
        }
    }

    fun setCompression(level: CompressionLevel) {
        viewModelScope.launch { store.setCompression(level) }
    }

    fun setPagesPerChunk(pages: Int) {
        viewModelScope.launch { store.setPagesPerChunk(pages) }
    }

    fun setContextSize(size: Int) {
        viewModelScope.launch { store.setContextSize(size) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val importProgress by viewModel.importProgress.collectAsState()
    val error by viewModel.error.collectAsState()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::importModel) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройки") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EngineCard(
                modelPath = settings.modelPath,
                importProgress = importProgress,
                error = error,
                onPick = { picker.launch(arrayOf("*/*")) },
                onRemove = viewModel::removeModel,
            )

            SectionCard("Насколько сжимать") {
                Text(
                    "Определяет, во сколько раз пересказ короче оригинала.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (level in CompressionLevel.entries) {
                        FilterChip(
                            selected = settings.compression == level,
                            onClick = { viewModel.setCompression(level) },
                            label = { Text(levelLabel(level)) },
                        )
                    }
                }
            }

            SectionCard("Размер фрагмента") {
                Text(
                    "Сейчас: ${settings.pagesPerChunk} стр. оригинала на один разворот. " +
                        "При сжатии «${levelLabel(settings.compression)}» это примерно " +
                        "${estimateSummaryPages(settings)} стр. пересказа.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = settings.pagesPerChunk.toFloat(),
                    onValueChange = { viewModel.setPagesPerChunk(it.toInt()) },
                    valueRange = 2f..30f,
                    steps = 27,
                )
                Text(
                    "Новое значение применяется к книгам, добавленным после изменения. " +
                        "Для уже импортированной книги нажмите «Пересчитать» в библиотеке.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Контекст модели") {
                Text(
                    "${settings.contextSize} токенов. Больше — качественнее пересказ длинных " +
                        "фрагментов, но заметно больше расход памяти.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = settings.contextSize.toFloat(),
                    onValueChange = { viewModel.setContextSize((it / 1024).toInt() * 1024) },
                    valueRange = 2048f..16384f,
                    steps = 6,
                )
            }
        }
    }
}

@Composable
private fun EngineCard(
    modelPath: String,
    importProgress: Float?,
    error: String?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    SectionCard("Языковая модель") {
        when {
            !BuildConfig.NATIVE_LLM_ENABLED || !NativeLlm.available -> {
                Text(
                    "Нативная часть не собрана: приложение работает в запасном режиме — " +
                        "пересказ составляется из предложений самой книги. " +
                        "Чтобы включить модель, выполните scripts/fetch_llama.sh и пересоберите APK.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            modelPath.isBlank() -> {
                Text(
                    "Модель не выбрана. Пока её нет, пересказ составляется из предложений " +
                        "самой книги — быстро, но суховато.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            else -> {
                Text(File(modelPath).name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "%.1f ГБ".format(File(modelPath).length() / 1_073_741_824.0),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (importProgress != null) {
            Spacer(Modifier.height(12.dp))
            Text("Копирую модель…", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(
                progress = { importProgress },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPick, enabled = importProgress == null) {
                Text(if (modelPath.isBlank()) "Выбрать .gguf" else "Заменить")
            }
            if (modelPath.isNotBlank()) {
                OutlinedButton(onClick = onRemove, enabled = importProgress == null) {
                    Text("Убрать")
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

private fun levelLabel(level: CompressionLevel): String = when (level) {
    CompressionLevel.BRIEF -> "Кратко (×20)"
    CompressionLevel.MEDIUM -> "Средне (×10)"
    CompressionLevel.DETAILED -> "Подробно (×5)"
}

private fun estimateSummaryPages(settings: Settings): String {
    val pages = settings.pagesPerChunk.toDouble() / settings.compression.ratio
    return "%.1f".format(pages)
}
