package com.gra.bookdigest.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    bookId: Long,
    onBack: () -> Unit,
) {
    val viewModel: ReaderViewModel = viewModel(factory = ReaderViewModel.factory(bookId))
    val book by viewModel.book.collectAsState()
    val pages by viewModel.pages.collectAsState()
    val showOriginal by viewModel.showOriginal.collectAsState()
    val fontScale by viewModel.fontScale.collectAsState()

    var showDigest by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }

    val pagerState = rememberPagerState(pageCount = { pages.size })

    // Открываем книгу там, где её закрыли. Только один раз за сессию:
    // дальше позицией управляет пользователь.
    var restored by remember { mutableStateOf(false) }
    LaunchedEffect(book?.lastChunk, pages.size) {
        val target = book?.lastChunk ?: return@LaunchedEffect
        if (!restored && pages.isNotEmpty()) {
            restored = true
            if (target in pages.indices) pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { viewModel.rememberPosition(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            book?.title.orEmpty(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (pages.isNotEmpty()) {
                            Text(
                                "Фрагмент ${pagerState.currentPage + 1} из ${pages.size}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    if (!book?.digest.isNullOrBlank()) {
                        IconButton(onClick = { showDigest = true }) {
                            Icon(Icons.Default.MenuBook, contentDescription = "Обзор книги")
                        }
                    }
                    IconButton(onClick = { showFontDialog = true }) {
                        Icon(Icons.Default.FormatSize, contentDescription = "Размер текста")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (pages.isNotEmpty()) {
                LinearProgressIndicator(
                    progress = { (pagerState.currentPage + 1f) / pages.size },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (pages.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Книга ещё не разобрана")
                }
            } else {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { index ->
                    ReaderPageContent(
                        page = pages[index],
                        showOriginal = showOriginal,
                        fontScale = fontScale,
                        onToggleOriginal = viewModel::toggleOriginal,
                    )
                }
            }
        }
    }

    if (showDigest) {
        AlertDialog(
            onDismissRequest = { showDigest = false },
            title = { Text("Обзор книги") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(book?.digest.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDigest = false }) { Text("Закрыть") }
            },
        )
    }

    if (showFontDialog) {
        AlertDialog(
            onDismissRequest = { showFontDialog = false },
            title = { Text("Размер текста") },
            text = {
                Column {
                    Text("Пример текста в выбранном размере.", fontSize = (16 * fontScale).sp)
                    Spacer(Modifier.height(16.dp))
                    Slider(
                        value = fontScale,
                        onValueChange = viewModel::setFontScale,
                        valueRange = 0.8f..1.6f,
                        steps = 7,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFontDialog = false }) { Text("Готово") }
            },
        )
    }
}

@Composable
private fun ReaderPageContent(
    page: ReaderPage,
    showOriginal: Boolean,
    fontScale: Float,
    onToggleOriginal: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text(
            page.chapterTitle,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            compressionLine(page),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !showOriginal,
                onClick = { if (showOriginal) onToggleOriginal() },
                label = { Text("Пересказ") },
            )
            FilterChip(
                selected = showOriginal,
                onClick = { if (!showOriginal) onToggleOriginal() },
                label = { Text("Оригинал") },
            )
        }
        Spacer(Modifier.height(16.dp))

        when {
            showOriginal -> BodyText(page.original, fontScale)

            page.summary == null -> Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Этот фрагмент ещё не пересказан", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Запустите пересказ из библиотеки или переключитесь на оригинал.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            else -> BodyText(page.summary, fontScale)
        }

        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun BodyText(text: String, fontScale: Float) {
    // Абзацы разделены пустой строкой — рисуем их отдельными Text,
    // иначе на длинном фрагменте пропадает воздух между абзацами.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (paragraph in text.split("\n\n")) {
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("## ")) {
                Text(
                    trimmed.removePrefix("## "),
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = (18 * fontScale).sp,
                )
            } else {
                Text(
                    trimmed,
                    style = MaterialTheme.typography.bodyLarge,
                    fontSize = (16 * fontScale).sp,
                    lineHeight = (26 * fontScale).sp,
                )
            }
        }
    }
}

private fun compressionLine(page: ReaderPage): String {
    val original = page.originalPages
    val summary = page.summary?.length?.toDouble()?.div(1800.0)
    val originalText = "${original.roundToInt().coerceAtLeast(1)} стр. оригинала"
    if (summary == null || summary <= 0.0) return originalText
    val ratio = (original / summary).roundToInt().coerceAtLeast(1)
    return "$originalText → ${"%.1f".format(summary)} стр. пересказа (в $ratio раз короче)"
}
