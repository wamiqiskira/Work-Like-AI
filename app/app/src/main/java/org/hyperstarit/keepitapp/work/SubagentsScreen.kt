package org.hyperstarit.keepitapp.work

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
 * The Subagents tab.
 *
 * People you work with, drawn as little clay characters. Adding someone is a request they accept;
 * sharing a workspace is a separate invitation. Every piece of work stays with the person who
 * took it — nobody's work is taken on their behalf.
 */
@Composable
internal fun SubagentsScreen(
    collab: CollaborationClient,
    signedIn: Boolean,
    onOpenAccount: () -> Unit,
    onOpenWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<MyProfile?>(null) }
    var crew by remember { mutableStateOf(Subagents()) }
    var workspaces by remember { mutableStateOf<List<Workspace>>(emptyList()) }
    var invitations by remember { mutableStateOf<List<Invitation>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Person>>(emptyList()) }
    var username by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showNewWorkspace by remember { mutableStateOf(false) }
    var newWorkspace by remember { mutableStateOf("") }

    suspend fun refresh() {
        profile = collab.profile()
        crew = collab.subagents()
        workspaces = collab.workspaces()
        invitations = collab.invitations()
    }

    LaunchedEffect(Unit) {
        if (!signedIn) return@LaunchedEffect
        try { refresh() } catch (error: CancellationException) { throw error }
        catch (error: Exception) { message = error.message ?: "The crew could not be loaded." }
    }
    LaunchedEffect(query) {
        if (query.length < 2) { results = emptyList(); return@LaunchedEffect }
        try { results = collab.search(query) } catch (error: CancellationException) { throw error }
        catch (_: Exception) { results = emptyList() }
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
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Eyebrow("Your crew")
                Text("Subagents", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Add the people you work with. Each one accepts the work you give them.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val me = profile
        if (!signedIn) {
            item {
                QuietCard {
                    Icon(Icons.Outlined.Group, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Sign in to bring your crew", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Your subagents live in your workspace: the people you work with, the work you share and who is doing what.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onOpenAccount, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Open You") }
                }
            }
        }
        if (me != null) {
            item {
                ClaySurface(modifier = Modifier.fillMaxWidth(), body = clayTone(me.color)) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ClayCharacter(me.character, me.color, Modifier.size(64.dp))
                            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                                Text(me.displayName.ifBlank { "You" }, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    me.username?.let { "@$it" } ?: "No username yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Your username") },
                            placeholder = { Text("how people will find you") },
                            shape = RoundedCornerShape(16.dp),
                        )
                        Button(
                            onClick = { perform { collab.saveProfile(username = username.trim().lowercase()); username = "" } },
                            enabled = username.trim().length >= 3 && !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                        ) { Text("Save username") }
                    }
                }
            }
        }

        if (signedIn) {
        if (invitations.isNotEmpty()) {
            item { Text("Invitations", style = MaterialTheme.typography.titleLarge) }
            items(invitations, key = { it.id }) { invitation ->
                QuietCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("You were invited to ${invitation.workspaceName}.", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { perform { collab.answerInvitation(invitation.id, true) } }, enabled = !busy) { Text("Join") }
                        OutlinedButton(onClick = { perform { collab.answerInvitation(invitation.id, false) } }, enabled = !busy) { Text("Not now") }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Find someone") },
                placeholder = { Text("search by username") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                shape = RoundedCornerShape(16.dp),
            )
        }

        if (results.isNotEmpty()) {
            item { Text("People", style = MaterialTheme.typography.titleLarge) }
            items(results, key = { it.username ?: it.displayName }) { person ->
                PersonRow(person, busy) {
                    perform { collab.requestSubagent(person.username ?: "") }
                }
            }
        }

        if (crew.requests.isNotEmpty()) {
            item { Text("Waiting for you", style = MaterialTheme.typography.titleLarge) }
            items(crew.requests, key = { it.id }) { person ->
                PersonRow(person, busy, trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { perform { collab.answerRequest(person.id, true) } }, enabled = !busy) { Text("Accept") }
                        OutlinedButton(onClick = { perform { collab.answerRequest(person.id, false) } }, enabled = !busy) { Text("Decline") }
                    }
                })
            }
        }

        if (crew.friends.isNotEmpty()) {
            item { Text("Your crew", style = MaterialTheme.typography.titleLarge) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(crew.friends, key = { it.id }) { person -> CrewCard(person) }
                }
            }
        }

        if (crew.outbox.isNotEmpty()) {
            item { Text("Requests you sent", style = MaterialTheme.typography.titleLarge) }
            items(crew.outbox, key = { it.id }) { person ->
                PersonRow(person, busy, trailing = { Text("Waiting", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) })
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Workspaces", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { showNewWorkspace = true }) { Text("New") }
            }
        }
        if (workspaces.isEmpty()) {
            item {
                QuietCard {
                    Text("No workspace yet.", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "A workspace is where work is shared. Only the people you invite can see it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(workspaces, key = { it.id }) { workspace ->
            QuietCard(Modifier.clickable { onOpenWorkspace(workspace.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Group, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(workspace.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("${workspace.openTasks} open", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "${workspace.members} people · ${workspace.role}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        message?.let {
            item { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        }
    }

    if (showNewWorkspace) {
        AlertDialog(
            onDismissRequest = { showNewWorkspace = false },
            title = { Text("New workspace") },
            text = {
                OutlinedTextField(
                    value = newWorkspace,
                    onValueChange = { newWorkspace = it },
                    singleLine = true,
                    label = { Text("Name") },
                    placeholder = { Text("Studio team") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNewWorkspace = false
                    perform { collab.createWorkspace(newWorkspace.trim()); newWorkspace = "" }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewWorkspace = false }) { Text("Cancel") } },
        )
    }
}

/** One person in the crew: their character, their name and how to reach them. */
@Composable
private fun PersonRow(person: Person, busy: Boolean, trailing: @Composable (() -> Unit)? = null, onAdd: (() -> Unit)? = null) {
    QuietCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ClayCharacter(person.character, person.color, Modifier.size(46.dp))
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(person.displayName.ifBlank { person.username.orEmpty() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    person.username?.let { "@$it" } ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (trailing != null) {
                trailing()
            } else if (onAdd != null) {
                OutlinedButton(onClick = onAdd, enabled = !busy) { Text("Add") }
            }
        }
    }
}

/** A crew member as a clay character with their colour. */
@Composable
private fun CrewCard(person: Person) {
    ClaySurface(modifier = Modifier.width(132.dp), body = clayTone(person.color)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ClayCharacter(person.character, person.color, Modifier.size(58.dp))
            Text(
                person.displayName.ifBlank { person.username.orEmpty() },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                person.username?.let { "@$it" } ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
