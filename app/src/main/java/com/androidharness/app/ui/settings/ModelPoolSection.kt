package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.androidharness.app.R
import com.androidharness.app.llm.ModelPool
import com.androidharness.app.llm.PoolEntry

@Composable
internal fun ModelPoolSection(
    pool: ModelPool,
    onAdd: (String, String, String) -> Unit,
    onRemove: (String) -> Unit,
    onUpdateLabel: (String, String) -> Unit,
) {
    val entries by pool.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val sortedEntries = remember(entries) {
        entries.sortedBy { entry ->
            entry.label.ifBlank { "${entry.providerId}/${entry.modelId}" }
        }
    }
    val uiContext = androidx.compose.ui.platform.LocalContext.current

    SettingsPanel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.settings_anchor_model_pool),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.settings_model_pool_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (sortedEntries.isEmpty()) {
            Text(
                stringResource(R.string.settings_model_pool_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp),
            )
        } else {
            sortedEntries.forEach { entry ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.label.ifBlank { "${entry.providerId}/${entry.modelId}" }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${entry.providerId} • ${entry.modelId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            entry.label.takeIf { it.isNotBlank() } ?: "No label",
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        androidx.compose.material3.IconButton(
                            onClick = { onUpdateLabel(entry.id, "") },
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                            )
                        }
                        androidx.compose.material3.IconButton(
                            onClick = { onRemove(entry.id) },
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Delete,
                                contentDescription = null,
                            )
                        }
                    }
                }
            }
        }
    }
}
