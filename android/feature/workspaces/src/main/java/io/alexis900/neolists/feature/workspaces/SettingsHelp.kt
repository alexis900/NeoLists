package io.alexis900.neolists.feature.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun HelpSection(modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HelpCard(
                title = stringResource(R.string.settings_help_natural_dates_title),
                lines = listOf(
                    stringResource(R.string.settings_help_natural_dates_intro),
                    stringResource(R.string.settings_help_natural_dates_examples),
                    stringResource(R.string.settings_help_natural_dates_recurrence)
                )
            )
        }
        item {
            HelpCard(
                title = stringResource(R.string.settings_help_quick_add_title),
                lines = listOf(
                    stringResource(R.string.settings_help_quick_add_body)
                )
            )
        }
        item {
            HelpCard(
                title = stringResource(R.string.settings_help_stats_title),
                lines = listOf(
                    stringResource(R.string.settings_help_stats_body)
                )
            )
        }
        item {
            HelpCard(
                title = stringResource(R.string.settings_help_sync_title),
                lines = listOf(
                    stringResource(R.string.settings_help_sync_body)
                )
            )
        }
    }
}

@Composable
private fun HelpCard(title: String, lines: List<String>) {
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
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            lines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
