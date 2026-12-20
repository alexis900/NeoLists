package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.alexis900.neolists.core.domain.HelpRepository
import io.alexis900.neolists.core.model.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

data class HelpUiState(
    val content: String = "",
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: Boolean = false
)

@HiltViewModel
class HelpViewModel @Inject constructor(
    private val repository: HelpRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(HelpUiState())
    val uiState: StateFlow<HelpUiState> = _uiState.asStateFlow()
    private var loadedLang: String? = null

    fun load(language: AppLanguage) {
        val lang = when (language) {
            AppLanguage.SPANISH -> "es"
            AppLanguage.ENGLISH -> "en"
            AppLanguage.SYSTEM -> if (Locale.getDefault().language == "es") "es" else "en"
        }
        viewModelScope.launch {
            if (loadedLang != lang) {
                loadedLang = lang
                val cached = repository.cachedHelp(lang)
                _uiState.value = HelpUiState(
                    content = cached.orEmpty(),
                    loading = cached.isNullOrBlank(),
                    refreshing = true,
                    error = false
                )
            } else {
                _uiState.update { it.copy(refreshing = true, error = false) }
            }
            repository.refreshHelp(lang).fold(
                onSuccess = { markdown ->
                    _uiState.value = HelpUiState(
                        content = markdown,
                        loading = false,
                        refreshing = false,
                        error = false
                    )
                },
                onFailure = {
                    _uiState.update { it.copy(loading = false, refreshing = false, error = true) }
                }
            )
        }
    }
}

internal sealed interface HelpBlock {
    data class Heading(val text: String) : HelpBlock
    data class Paragraph(val text: String) : HelpBlock
    data class Bullet(val text: String) : HelpBlock
}

internal data class HelpSectionData(val title: String, val blocks: List<HelpBlock>)

internal data class HelpDocument(val title: String?, val sections: List<HelpSectionData>)

internal fun parseHelpDocument(markdown: String): HelpDocument {
    var title: String? = null
    val sections = mutableListOf<HelpSectionData>()
    var sectionTitle: String? = null
    val blocks = mutableListOf<HelpBlock>()
    val paragraph = StringBuilder()

    fun flushParagraph() {
        if (paragraph.isNotBlank()) {
            blocks.add(HelpBlock.Paragraph(paragraph.toString().trim()))
            paragraph.clear()
        }
    }

    fun flushSection() {
        flushParagraph()
        val current = sectionTitle
        if (current != null) {
            sections.add(HelpSectionData(current, blocks.toList()))
        } else if (blocks.isNotEmpty()) {
            sections.add(HelpSectionData("", blocks.toList()))
        }
        blocks.clear()
    }

    markdown.lineSequence().forEach { raw ->
        val line = raw.trimEnd()
        when {
            line.startsWith("# ") -> {
                flushSection()
                sectionTitle = null
                title = line.removePrefix("# ").trim()
            }
            line.startsWith("## ") -> {
                flushSection()
                sectionTitle = line.removePrefix("## ").trim()
            }
            line.startsWith("### ") -> {
                flushParagraph()
                blocks.add(HelpBlock.Heading(line.removePrefix("### ").trim()))
            }
            line.startsWith("- ") || line.startsWith("* ") -> {
                flushParagraph()
                blocks.add(HelpBlock.Bullet(line.drop(2).trim()))
            }
            line.isBlank() -> flushParagraph()
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
    }
    if (sectionTitle != null) {
        flushSection()
    } else if (blocks.isNotEmpty() || paragraph.isNotEmpty()) {
        flushParagraph()
        sections.add(HelpSectionData(title ?: "", blocks.toList()))
        blocks.clear()
    }
    return HelpDocument(title, sections)
}

private fun inlineMarkdown(text: String, codeBackground: Color): AnnotatedString =
    buildAnnotatedString {
        var index = 0
        while (index < text.length) {
            if (text.startsWith("**", index)) {
                val end = text.indexOf("**", index + 2)
                if (end > index + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(text.substring(index + 2, end))
                    }
                    index = end + 2
                    continue
                }
            }
            if (text[index] == '`') {
                val end = text.indexOf('`', index + 1)
                if (end > index + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBackground
                        )
                    ) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                    continue
                }
            }
            append(text[index])
            index++
        }
    }

@Composable
private fun MarkdownText(text: String, style: TextStyle) {
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val annotated = remember(text, codeBackground) { inlineMarkdown(text, codeBackground) }
    Text(text = annotated, style = style)
}

@Composable
internal fun HelpSection(
    language: AppLanguage,
    modifier: Modifier = Modifier,
    viewModel: HelpViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val document = remember(state.content) { parseHelpDocument(state.content) }

    LaunchedEffect(language) {
        viewModel.load(language)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = document.title ?: stringResource(R.string.settings_help),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { viewModel.load(language) }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.settings_help_refresh)
                    )
                }
            }
        }
        if (state.error) {
            item {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(
                                if (state.content.isBlank()) {
                                    R.string.settings_help_error
                                } else {
                                    R.string.settings_help_cached_notice
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.load(language) }) {
                            Text(stringResource(R.string.settings_help_retry))
                        }
                    }
                }
            }
        }
        if (state.loading && state.content.isBlank()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.settings_help_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        items(document.sections) { section ->
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (section.title.isNotBlank()) {
                        MarkdownText(
                            text = section.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                    section.blocks.forEach { block ->
                        when (block) {
                            is HelpBlock.Heading -> MarkdownText(
                                text = block.text,
                                style = MaterialTheme.typography.titleSmall
                            )
                            is HelpBlock.Paragraph -> MarkdownText(
                                text = block.text,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                            is HelpBlock.Bullet -> Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                    MarkdownText(
                                        text = block.text,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
