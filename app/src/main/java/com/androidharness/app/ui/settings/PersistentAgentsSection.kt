package com.androidharness.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.androidharness.app.R
import com.androidharness.app.agent.PersistentAgent
import com.androidharness.app.agent.PersistentAgents

@Composable
internal fun PersistentAgentsSection(
    runs: PersistentAgents,
    onAgentMessage: (String, String) -> Unit,
    onAgentToggle: (String, Boolean) -> Unit,
    onAgentDelete: (String) -> Unit,
    onOpenCreateDialog: () -> Unit,
) {
    val agents by runs.agents.collectAsState().derived { it.sortedBy { it.name } }
    val uiContext = androidx.compose.ui.platform.LocalContext.current

    SettingsPanel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.settings_anchor_persistent_agents),
                style = MaterialTheme.typography.titleMedium,
            )
            androidx.compose.material3.IconButton(
                onClick = onOpenCreateDialog,
                modifier = Modifier.size(32.dp),
            ) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                )
            }
        }
        if (agents.isEmpty()) {
            Text(
                stringResource(R.string.settings_persistent_agents_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp),
            )
        } else {
            agents.forEach { agent ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable(enabled = agent.enabled, onClick = { onAgentMessage(agent.id, "") })
                        .alpha(if (agent.enabled) 1f else .5f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(agent.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "[${agent.role.take(30)}]",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            modelLabel(agent),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            lastActiveLabel(agent),
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Switch(
                            checked = agent.enabled,
                            onCheckedChange = { onAgentToggle(agent.id, it) },
                            enabled = agent.enabled,
                        )
                        androidx.compose.material3.IconButton(
                            onClick = { onAgentMessage(agent.id, "") },
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Default.Message,
                                contentDescription = null,
                            )
                        }
                        androidx.compose.material3.IconButton(
                            onClick = { onAgentDelete(agent.id) },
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

@Composable
private fun modelLabel(agent: PersistentAgent): String =
    when {
        agent.model.isNotBlank() -> "Model: ${agent.model}"
        agent.providerId.isNotBlank() -> "Provider: ${agent.providerId}"
        else -> "Model: inherit leader"
    }

@Composable
private fun lastActiveLabel(agent: PersistentAgent): String {
    val ago = System.currentTimeMillis() - agent.lastActiveAt
    val minutes = ago / 60_000
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 1440 -> "${minutes / 60}h ago"
        else -> "Long ago"
    }
}
