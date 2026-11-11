package org.hyperstarit.keepitapp.work

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.hyperstarit.keepitapp.data.ChecklistItemDto
import org.hyperstarit.keepitapp.data.NoteDto
import org.hyperstarit.keepitapp.ui.theme.ClayCharacter
import org.hyperstarit.keepitapp.ui.theme.ClayDot

@Composable
internal fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun QuietCard(modifier: Modifier = Modifier, highlighted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .7f)),
    ) { Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

@Composable
internal fun ProjectCard(project: WorkProject, onClick: () -> Unit) {
    val leaves = ProjectRules.leaves(project.tasks)
    val done = leaves.count { it.status == "done" }
    val progress by animateFloatAsState(ProjectRules.progress(project.tasks), tween(if (LocalReducedMotion.current) 0 else 450), label = "project progress")
    QuietCard(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Icon(Icons.Outlined.AccountTree, null, Modifier.padding(12.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.weight(1f))
            Text(if (leaves.isNotEmpty() && done == leaves.size) "Complete" else "In your own time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.padding(start = 10.dp).size(18.dp))
        }
        Text(project.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (project.goal.isNotBlank()) Text(project.goal, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), trackColor = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$done of ${leaves.size} steps", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun ProjectHome(
    projects: List<WorkProject>, nextSteps: List<Pair<NoteDto, ChecklistItemDto>>, userName: String?,
    sharedTasks: List<SharedTask> = emptyList(),
    onOpenWorkspace: (String) -> Unit = {},
    query: String, onQuery: (String) -> Unit, onNewNote: () -> Unit, onNew: () -> Unit,
    onOpen: (WorkProject) -> Unit, onOpenNote: (String) -> Unit,
    onCompleteNext: (NoteDto, ChecklistItemDto) -> Unit, modifier: Modifier = Modifier,
) {
    val filtered = projects.filter { query.isBlank() || it.title.contains(query, true) || it.goal.contains(query, true) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Eyebrow(if (userName == null) "A little structure. A lot more space." else "A fresh perspective, ${userName.substringBefore(' ')}.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Big ideas.\nSmall steps.", Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
                    PlanIllustration(Modifier.width(115.dp).height(125.dp))
                }
                Text("Write a note, then let AI turn it into smaller steps.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onNewNote, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.EditNote, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Start a new note")
                }
                OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Start a project")
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        if (nextSteps.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Next steps", style = MaterialTheme.typography.titleLarge)
                    Text("The next thing from each of your notes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(nextSteps, key = { "${it.first.id}:${it.second.id}" }) { (note, step) ->
                        NextStepCard(
                            note = note,
                            step = step,
                            onOpen = { onOpenNote(note.id) },
                            onComplete = { onCompleteNext(note, step) },
                        )
                    }
                }
            }
        }
        if (sharedTasks.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Current tasks", style = MaterialTheme.typography.titleLarge)
                    Text("Work your crew has shared with you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(sharedTasks, key = { it.id }) { task ->
                SharedTaskRow(task) { onOpenWorkspace(task.workspaceId) }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Your projects", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text("${projects.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (projects.isNotEmpty()) item {
            OutlinedTextField(query, onQuery, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Find a project") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(16.dp))
        }
        if (filtered.isEmpty()) item {
            QuietCard {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                Text(if (query.isBlank()) "Something good starts here." else "No projects found.", style = MaterialTheme.typography.titleMedium)
                Text(if (query.isBlank()) "A personal goal, a big project, or a thought you keep putting off. Start small and build from there." else "Try a different name or clear the search.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(filtered, key = { it.id }) { ProjectCard(it) { onOpen(it) } }
        item { Text("A clear next step is enough for today.", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * One piece of shared work on the front page: whose it is, in their colour, and whether it is
 * waiting on somebody else.
 */
@Composable
internal fun SharedTaskRow(task: SharedTask, onOpen: () -> Unit) {
    val assignee = task.assignee
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .7f)),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (assignee != null) {
                ClayCharacter(assignee.character, assignee.color, Modifier.size(40.dp))
            } else {
                ClayDot(9, diameter = 40.dp)
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val note = when {
                    task.isBlocked && task.blockedBy.isNotEmpty() -> "Waiting for ${task.blockedBy.first().title}"
                    task.assignmentStatus == "pending" -> "Waiting for you to accept"
                    task.assignmentStatus == "accepted" -> "Accepted"
                    task.assignmentStatus == "in_progress" -> "In progress"
                    else -> assignee?.displayName ?: "Nobody owns this yet"
                }
                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (assignee != null) ClayDot(assignee.color, diameter = 12.dp)
        }
    }
}

/** One note's next unfinished checklist item: complete it here without opening the note. */@Composable
private fun NextStepCard(note: NoteDto, step: ChecklistItemDto, onOpen: () -> Unit, onComplete: () -> Unit) {
    Surface(
        modifier = Modifier.width(265.dp).heightIn(min = 96.dp).clickable(onClick = onOpen),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .7f)),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 16.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = false,
                onCheckedChange = { onComplete() },
                modifier = Modifier.semantics { contentDescription = "Complete ${step.text}" },
            )
            Column(Modifier.padding(start = 4.dp)) {
                Text(
                    note.title?.takeIf { it.isNotBlank() } ?: "Untitled note",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    step.text,
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ProjectDetail(
    project: WorkProject, collapsed: Set<String>, onCollapse: (String) -> Unit,
    onTask: (WorkTask) -> Unit, onToggle: (WorkTask) -> Unit, onAdd: () -> Unit,
    onDelete: () -> Unit, modifier: Modifier = Modifier,
) {
    val next = ProjectRules.next(project.tasks)
    val progress by animateFloatAsState(ProjectRules.progress(project.tasks), tween(if (LocalReducedMotion.current) 0 else 450), label = "completion")
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Eyebrow("Your project")
            Text(project.title, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.headlineLarge)
            if (project.goal.isNotBlank()) Text(project.goal, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f).height(5.dp).clip(CircleShape), trackColor = MaterialTheme.colorScheme.outlineVariant)
                Text("${(progress * 100).toInt()}%", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (next != null) item {
            QuietCard(Modifier.padding(vertical = 10.dp).clickable { onTask(next) }, highlighted = true) {
                Eyebrow("A good next step")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(next.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(20.dp))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("The breakdown", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onAdd) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Text(" Add task") }
            }
        }
        if (project.tasks.isEmpty()) item { QuietCard {
            Text("One step is a start.", style = MaterialTheme.typography.titleMedium)
            Text("Add your first task, then split it into smaller steps whenever you need.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
        items(ProjectRules.rows(project.tasks, collapsed), key = { it.task.id }) { row ->
            Surface(
                Modifier.padding(start = (row.depth.coerceAtMost(3) * 12).dp).fillMaxWidth().animateContentSize(tween(if (LocalReducedMotion.current) 0 else 200)),
                shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
            ) {
                Row(Modifier.clickable { onTask(row.task) }.padding(end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = row.task.status == "done", onCheckedChange = { onToggle(row.task) }, modifier = Modifier.semantics { contentDescription = if (row.task.status == "done") "Reopen ${row.task.title}" else "Complete ${row.task.title}" })
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(row.task.title, style = MaterialTheme.typography.bodyMedium,
                            textDecoration = if (row.task.status == "done") TextDecoration.LineThrough else null,
                            color = if (row.task.status == "done") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        if (row.task.status in listOf("blocked", "in_progress")) Text(statusLabel(row.task.status), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (row.hasChildren) IconButton(onClick = { onCollapse(row.task.id) }) {
                        Icon(if (row.task.id in collapsed) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, if (row.task.id in collapsed) "Show steps" else "Hide steps")
                    }
                }
            }
        }
        item { TextButton(onClick = onDelete, modifier = Modifier.padding(top = 24.dp)) { Text("Delete project", color = MaterialTheme.colorScheme.error) } }
    }
}

internal fun statusLabel(status: String): String = when (status) {
    "in_progress" -> "In progress"; "blocked" -> "Blocked"; "done" -> "Done"; else -> "To do"
}
