package org.hyperstarit.keepitapp.work

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.hyperstarit.keepitapp.ui.theme.*

/**
 * A workspace board.
 *
 * Work is coloured by who holds it. A task that is waiting for somebody else says so, and the
 * person who owns it is named. Nothing is done on somebody's behalf: an assignment waits for them
 * to accept it, and only then does it become their work.
 */
@Composable
internal fun CrewScreen(
    collab: CollaborationClient,
    workspaceId: String,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var board by remember { mutableStateOf(TaskBoard()) }
    var detail by remember { mutableStateOf<WorkspaceDetail?>(null) }
    var notes by remember { mutableStateOf<List<SharedNote>>(emptyList()) }
    var conflicts by remember { mutableStateOf(ConflictReport()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showNote by remember { mutableStateOf(false) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var newTitle by remember { mutableStateOf("") }
    var newAssignee by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        board = collab.board(workspaceId)
        detail = collab.workspace(workspaceId)
        notes = runCatching { collab.notes(workspaceId) }.getOrDefault(emptyList())
        conflicts = runCatching { collab.conflicts(workspaceId) }.getOrDefault(ConflictReport())
    }

    LaunchedEffect(workspaceId) {
        try { refresh() } catch (error: CancellationException) { throw error }
        catch (error: Exception) { message = error.message ?: "The workspace could not be loaded." }
    }

    fun perform(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block(); refresh() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { message = error.message ?: "That did not work. Please try again." }
            finally { busy = false }
        }
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Eyebrow("Workspace")
                Text(detail?.workspace?.name ?: "Workspace", style = MaterialTheme.typography.headlineMedium)
                val progress = board.progress
                if (progress.total > 0) {
                    LinearProgressIndicator(
                        progress = { progress.completed.toFloat() / progress.total },
                        modifier = Modifier.fillMaxWidth().height(5.dp),
                    )
                    Text(
                        "${progress.completed} of ${progress.total} done",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (board.members.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(board.members, key = { it.id }) { member ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(74.dp)) {
                            ClayCharacter(member.character, member.color, Modifier.size(44.dp))
                            Text(
                                member.displayName.ifBlank { member.username.orEmpty() },
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Work", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text("${board.tasks.count { it.assignmentStatus == "pending" }} to accept", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (board.tasks.isEmpty()) {
            item {
                QuietCard {
                    Text("Nothing shared yet.", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Add a task and give it to someone. They decide whether to take it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(board.tasks, key = { it.id }) { task ->
            TaskCard(task, busy, onAct = { action, assignee ->
                perform { collab.act(task.id, action, assignee) }
            })
        }

        item {
            Button(
                onClick = { showAdd = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Add a task")
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Shared notes", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showNote = true }) { Text("New") }
            }
        }
        if (notes.isEmpty()) {
            item {
                QuietCard {
                    Text("Nothing shared yet.", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "A shared note is visible to everyone in this workspace — and to nobody else.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(notes, key = { it.id }) { note ->
            QuietCard {
                Text(note.title.ifBlank { "Untitled note" }, style = MaterialTheme.typography.titleMedium)
                if (note.body.isNotBlank()) {
                    Text(note.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (note.permission == "edit") "Everyone here can edit it" else "Everyone here can read it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (conflicts.findings.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Worth a look", style = MaterialTheme.typography.titleLarge)
                    Text("Suggestions only — nothing has been changed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            itemsIndexed(conflicts.findings) { _, finding ->
                QuietCard {
                    Text(
                        when (finding.kind) {
                            "blocked_by_other" -> "Blocked by somebody else"
                            "unassigned" -> "Nobody owns this"
                            "conflicting_deadline" -> "Two deadlines at once"
                            "excessive_workload" -> "Too much on one person"
                            "unrealistic_schedule" -> "The order looks tight"
                            else -> finding.kind
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(finding.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        message?.let {
            item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("New task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        singleLine = true,
                        label = { Text("What needs doing") },
                    )
                    Text("Give it to", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            FilterChip(
                                selected = newAssignee == null,
                                onClick = { newAssignee = null },
                                label = { Text("Nobody yet") },
                            )
                        }
                        items(board.members, key = { it.id }) { member ->
                            FilterChip(
                                selected = newAssignee == member.username,
                                onClick = { newAssignee = member.username },
                                label = { Text(member.displayName.ifBlank { member.username.orEmpty() }) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showAdd = false
                    perform { collab.createTask(workspaceId, newTitle.trim(), newAssignee); newTitle = ""; newAssignee = null }
                }, enabled = newTitle.isNotBlank()) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } },
        )
    }

    if (showNote) {
        AlertDialog(
            onDismissRequest = { showNote = false },
            title = { Text("Shared note") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = noteTitle,
                        onValueChange = { noteTitle = it },
                        singleLine = true,
                        label = { Text("Title") },
                    )
                    OutlinedTextField(
                        value = noteBody,
                        onValueChange = { noteBody = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
                        label = { Text("What people need to know") },
                    )
                    Text(
                        "Everyone in this workspace can read it. Your private notes stay private.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showNote = false
                    perform { collab.createSharedNote(workspaceId, noteTitle.trim(), noteBody.trim()); noteTitle = ""; noteBody = "" }
                }, enabled = noteTitle.isNotBlank() || noteBody.isNotBlank()) { Text("Share") }
            },
            dismissButton = { TextButton(onClick = { showNote = false }) { Text("Cancel") } },
        )
    }
}

/** One piece of shared work, with the colour of the person who holds it. */
@Composable
private fun TaskCard(
    task: SharedTask,
    busy: Boolean,
    onAct: (String, String?) -> Unit,
) {
    QuietCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val assignee = task.assignee
            if (assignee != null) {
                ClayCharacter(assignee.character, assignee.color, Modifier.size(38.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        assignee.displayName.ifBlank { assignee.username.orEmpty() },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Nobody owns this yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            StatusChip(task.assignmentStatus)
        }
        if (task.isBlocked && task.blockedBy.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text(
                    "Waiting for ${task.blockedBy.joinToString { it.title }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (task.source == "ai") {
            Text("Proposed by AI — a person still has to accept it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (task.assignmentStatus) {
                "pending" -> {
                    Button(onClick = { onAct("accept", null) }, enabled = !busy) { Text("Accept") }
                    OutlinedButton(onClick = { onAct("reject", null) }, enabled = !busy) { Text("Decline") }
                }
                "accepted" -> OutlinedButton(onClick = { onAct("start", null) }, enabled = !busy) { Text("Start") }
                "in_progress" -> Button(onClick = { onAct("complete", null) }, enabled = !busy) { Text("Done") }
                else -> Unit
            }
        }
    }
}

/** A small coloured label for the state of an assignment. */
@Composable
private fun StatusChip(status: String) {
    val (label, tone) = when (status) {
        "pending" -> "To accept" to clayTone(4)
        "accepted" -> "Accepted" to clayTone(1)
        "in_progress" -> "In progress" to clayTone(6)
        "completed" -> "Done" to clayTone(2)
        "rejected" -> "Declined" to clayTone(5)
        "cancelled" -> "Cancelled" to clayTone(8)
        else -> "Unassigned" to clayTone(9)
    }
    Surface(shape = RoundedCornerShape(12.dp), color = tone) {
        Text(
            label,
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
