package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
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
    val entries: List<PoolEntry> by pool.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val sortedEntries = remember(entries) {
        entries.sortedBy { entry: PoolEntry ->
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
                "Model Pool",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "Fixed list of models from any providers that agents can choose from",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entries.isEmpty()) {
            Text(
                "No models in pool yet. Add some from any provider.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp),
            )
        } else {
            entries.forEach { entry ->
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
                            style = MaterialTheme.typography.labelSmall,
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
