package org.hyperstarit.keepitapp.work

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectBriefSheet(
    title: String, goal: String, context: String, onTitle: (String) -> Unit, onGoal: (String) -> Unit, onContext: (String) -> Unit,
    onManual: () -> Unit, onPlan: () -> Unit, onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Eyebrow("Start where you are")
            Text("What’s on\nyour mind?", style = MaterialTheme.typography.headlineLarge)
            Text("A little context helps turn a big idea into a useful plan.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(title, { onTitle(it.take(160)) }, Modifier.fillMaxWidth(), label = { Text("Project name") }, placeholder = { Text("My next idea") }, singleLine = true)
            OutlinedTextField(goal, { onGoal(it.take(6000)) }, Modifier.fillMaxWidth(), label = { Text("What would you like to achieve?") }, minLines = 3, maxLines = 7)
            OutlinedTextField(context, { onContext(it.take(6000)) }, Modifier.fillMaxWidth(), label = { Text("Deadline, time available, or anything else") }, minLines = 2, maxLines = 5)
            Button(onClick = onPlan, enabled = goal.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Plan with AI · 1 credit")
            }
            OutlinedButton(onClick = onManual, enabled = title.isNotBlank() || goal.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Build the plan myself") }
            Text("Review the plan before saving. Manual tasks are unlimited. One valid AI draft uses one credit, even if you discard it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DraftSheet(draft: PlanDraft, expanding: Boolean, onChange: (PlanDraft) -> Unit, onApply: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).padding(horizontal = 24.dp)) {
            Eyebrow("A starting point, shaped by you")
            Text(if (expanding) "A little more clarity." else "Your idea, in steps.", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.headlineMedium)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(draft.title, { onChange(draft.copy(title = it.take(160))) }, Modifier.fillMaxWidth(), label = { Text("Plan title") })
                if (draft.assumptions.isNotEmpty()) QuietCard {
                    Eyebrow("Assumptions to review")
                    draft.assumptions.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
                ProjectRules.rows(draft.tasks).forEach { row ->
                    Row(Modifier.padding(start = (row.depth.coerceAtMost(3) * 10).dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(row.task.title, { title -> onChange(draft.copy(tasks = draft.tasks.map { if (it.id == row.task.id) it.copy(title = title.take(200)) else it })) },
                            Modifier.weight(1f), textStyle = MaterialTheme.typography.bodyMedium, maxLines = 3)
                        IconButton(onClick = { onChange(draft.copy(tasks = ProjectRules.removeSubtree(draft.tasks, row.task.id))) }) { Icon(Icons.Outlined.Close, "Remove this task and its steps") }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Button(onClick = onApply, enabled = draft.title.isNotBlank() && draft.tasks.isNotEmpty() && draft.tasks.all { it.title.isNotBlank() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp)) {
                Text(if (expanding) "Add these steps" else "Save project")
            }
            TextButton(onClick = onDiscard, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp)) { Text("Discard draft") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TaskSheet(task: WorkTask, onSave: (WorkTask) -> Unit, onExpand: (WorkTask) -> Unit, onChild: (WorkTask) -> Unit,
    onMove: (Int) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable(task.id) { mutableStateOf(task.title) }
    var description by rememberSaveable(task.id) { mutableStateOf(task.description) }
    var notes by rememberSaveable(task.id) { mutableStateOf(task.notes) }
    var status by rememberSaveable(task.id) { mutableStateOf(task.status) }
    fun edited() = task.copy(title = title.trim(), description = description, notes = notes, status = status)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Eyebrow("One step at a time")
            OutlinedTextField(title, { title = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Task") }, textStyle = MaterialTheme.typography.titleLarge, maxLines = 4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProjectRules.statuses.forEach { value -> FilterChip(selected = status == value, onClick = { status = value }, label = { Text(statusLabel(value)) }) }
            }
            if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(notes, { notes = it.take(50000) }, Modifier.fillMaxWidth(), label = { Text("Your working notes") }, minLines = 3, maxLines = 9)
            Button(onClick = { onSave(edited()) }, enabled = title.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Save changes") }
            OutlinedButton(onClick = { onExpand(edited()) }, enabled = title.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Break down further · 1 credit")
            }
            TextButton(onClick = { onChild(edited()) }, enabled = title.isNotBlank()) { Icon(Icons.Outlined.Add, null); Text(" Add a step myself") }
            Row {
                TextButton(onClick = { onMove(-1) }) { Icon(Icons.Outlined.ArrowUpward, null, Modifier.size(16.dp)); Text(" Move up") }
                TextButton(onClick = { onMove(1) }) { Icon(Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp)); Text(" Move down") }
            }
            TextButton(onClick = onDelete) { Text("Delete task and its steps", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
internal fun AddTaskDialog(isChild: Boolean, onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (isChild) "Add a smaller step" else "Add a task") },
        text = { OutlinedTextField(title, { title = it.take(200) }, label = { Text("What needs to happen?") }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onAdd(title.trim()) }, enabled = title.isNotBlank()) { Text("Add task") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
internal fun PlanningDialog() {
    Dialog(onDismissRequest = {}) {
        QuietCard {
            PlanIllustration(Modifier.fillMaxWidth().height(145.dp), working = true)
            Text("Making the next\nstep clear.", style = MaterialTheme.typography.headlineMedium)
            Text("Preparing a useful plan from your idea. You’ll be able to review and edit every step.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}
