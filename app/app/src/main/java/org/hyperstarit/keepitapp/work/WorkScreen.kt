package org.hyperstarit.keepitapp.work

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hyperstarit.keepitapp.AppContainer
import org.hyperstarit.keepitapp.R
import org.hyperstarit.keepitapp.data.ThemePref

/** Project-first workspace. All persistence and networking go through app-scoped repositories. */
@Composable
fun WorkScreen(container: AppContainer, onOpenNotes: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("worklikeai_ui", Context.MODE_PRIVATE) }
    val store = container.projects
    val cloud = container.planning
    val projects by store.projects.collectAsState()
    val session by cloud.session.collectAsState()
    val account by cloud.account.collectAsState()
    val config by cloud.config.collectAsState()
    val products by container.subscriptions.products.collectAsState()
    val billingMessage by container.subscriptions.message.collectAsState()
    val pref by container.appearance.theme.collectAsState()
    var reducedMotion by rememberSaveable { mutableStateOf(prefs.getBoolean("reduceMotion", false)) }
    var page by rememberSaveable { mutableStateOf("projects") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var loadedOwner by rememberSaveable { mutableStateOf(session?.user?.id) }
    val project = projects.firstOrNull { it.id == selectedId }
    var selectedTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val task = project?.tasks?.firstOrNull { it.id == selectedTaskId }
    var query by rememberSaveable { mutableStateOf("") }
    var collapsed by remember { mutableStateOf(emptySet<String>()) }
    var showBrief by rememberSaveable { mutableStateOf(false) }
    var ideaTitle by rememberSaveable { mutableStateOf("") }
    var ideaGoal by rememberSaveable { mutableStateOf("") }
    var ideaContext by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var savedDraft by remember { mutableStateOf<SavedDraft?>(null) }
    var showDraft by remember { mutableStateOf(false) }
    var showAddTask by rememberSaveable { mutableStateOf(false) }
    var newParentId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteProject by remember { mutableStateOf(false) }
    var deleteTask by remember { mutableStateOf(false) }
    var deleteAccount by remember { mutableStateOf(false) }
    var adoptGuest by remember { mutableStateOf(false) }
    var showLicences by remember { mutableStateOf(false) }
    var renameProject by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    fun action(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (error is CloudProblem && error.code == "quota_exceeded") page = "plans"
                snackbar.showSnackbar(if (error is java.io.IOException) "Your workspace could not be reached. Please check your connection." else error.message ?: "Something went wrong. Please try again.")
            }
        }
    }
    suspend fun saveTask(edited: WorkTask): WorkProject {
        val current = requireNotNull(store.projects.value.firstOrNull { it.id == selectedId })
        val content = current.tasks.map { if (it.id == edited.id) it.copy(title = edited.title, description = edited.description, notes = edited.notes) else it }
        val changed = current.copy(tasks = ProjectRules.updateStatus(content, edited.id, edited.status))
        store.save(changed)
        return changed
    }
    fun generate(goal: String, details: String, projectId: String? = null, parentId: String? = null) {
        if (session == null) {
            page = "account"; showBrief = false; selectedTaskId = null
            action { snackbar.showSnackbar("Sign in with Google to plan this idea. Your draft text is kept here.") }
            return
        }
        showBrief = false; selectedTaskId = null; busy = true
        action {
            try {
                cloud.generate(if (parentId == null) "project" else "expand", goal, details, projectId, parentId)
                savedDraft = cloud.savedDraft(); showDraft = true
            } finally { busy = false }
        }
    }

    LaunchedEffect(session?.user?.id) {
        if (loadedOwner != session?.user?.id) {
            selectedId = null; selectedTaskId = null; collapsed = emptySet()
        }
        loadedOwner = session?.user?.id
        try {
            store.selectOwner(session?.user?.id)
            savedDraft = cloud.savedDraft()
            if (session != null && store.guestCount() > 0) adoptGuest = true
            if (session != null) cloud.refreshAccount()
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { snackbar.showSnackbar(error.message ?: "The workspace could not be loaded.") }
    }
    LaunchedEffect(cloud.baseUrl) {
        if (cloud.baseUrl.isNotBlank()) {
            try { cloud.loadConfig(); container.subscriptions.connect() }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { /* Manual work remains available; connection status lives in Account. */ }
        }
    }
    LaunchedEffect(billingMessage) {
        billingMessage?.let { snackbar.showSnackbar(it); container.subscriptions.clearMessage() }
    }
    BackHandler(enabled = selectedId != null || page != "projects") {
        if (selectedId != null) selectedId = null else page = "projects"
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) action {
            val text = store.export()
            withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(text) } }
            snackbar.showSnackbar("Your project backup is saved.")
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) action {
            val text = withContext(Dispatchers.IO) {
                val bytes = requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readNBytes(5_000_001) }
                require(bytes.size <= 5_000_000) { "Choose a backup smaller than 5 MB." }
                bytes.toString(Charsets.UTF_8)
            }
            store.importCopies(text); page = "projects"; snackbar.showSnackbar("Projects imported as new copies.")
        }
    }

    WorkTheme(pref, reducedMotion) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (project != null || page == "plans") IconButton(onClick = { if (project != null) selectedId = null else page = "account" }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                    else Surface(shape = RoundedCornerShape(11.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Icon(Icons.Outlined.AccountTree, null, Modifier.padding(10.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    Text("work like AI", Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (project != null) IconButton(onClick = { renameProject = true }) { Icon(Icons.Outlined.Edit, "Edit project brief") }
                    else if (account != null) TextButton(onClick = { page = "plans" }) { Text("${account!!.usage.remaining} credits", style = MaterialTheme.typography.labelMedium) }
                }
            },
            bottomBar = {
                Column {
                    if (savedDraft != null && !showDraft) Surface(color = MaterialTheme.colorScheme.primaryContainer, onClick = { showDraft = true }) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Your AI draft is ready"); Text("Review →", style = MaterialTheme.typography.labelLarge) }
                    }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                        NavigationBarItem(selected = page == "projects", onClick = { page = "projects"; selectedId = null }, icon = { Icon(Icons.Outlined.AccountTree, null) }, label = { Text("Projects") })
                        NavigationBarItem(selected = false, onClick = onOpenNotes, icon = { Icon(Icons.Outlined.Description, null) }, label = { Text("Device notes") })
                        NavigationBarItem(selected = page in listOf("account", "plans"), onClick = { page = "account"; selectedId = null }, icon = { Icon(Icons.Outlined.PersonOutline, null) }, label = { Text("You") })
                    }
                }
            },
        ) { padding ->
            Crossfade(targetState = if (project != null && page == "projects") "detail" else page, modifier = Modifier.padding(padding), animationSpec = tween(if (reducedMotion) 0 else 180), label = "workspace page") { target ->
                when (target) {
                    "detail" -> project?.let { current -> ProjectDetail(current, collapsed,
                        onCollapse = { collapsed = if (it in collapsed) collapsed - it else collapsed + it },
                        onTask = { selectedTaskId = it.id },
                        onToggle = { row -> action { store.save(current.copy(tasks = ProjectRules.updateStatus(current.tasks, row.id, if (row.status == "done") "todo" else "done"))) } },
                        onAdd = { newParentId = null; showAddTask = true }, onDelete = { deleteProject = true }) }
                    "account" -> AccountPanel(session, account, cloud.baseUrl, pref, reducedMotion,
                        onSignIn = { connecting = true; action { try { signInWithGoogle(requireNotNull(context.activity()), cloud); container.subscriptions.connect() } finally { connecting = false } } },
                        onSignOut = { action { cloud.signOut() } },
                        onConnect = { address -> action { cloud.configure(address); cloud.loadConfig(); container.subscriptions.connect(); snackbar.showSnackbar("Your workspace is connected.") } },
                        onRefresh = { action { cloud.refreshAccount() } }, onPlans = { page = "plans" },
                        onTheme = { container.appearance.setTheme(if (it) ThemePref.Dark else ThemePref.Light) },
                        onMotion = { reducedMotion = it; prefs.edit().putBoolean("reduceMotion", it).apply() },
                        onExport = { export.launch("work-like-ai-projects.json") }, onImport = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        onDeleteAccount = { deleteAccount = true }, onLicences = { showLicences = true })
                    "plans" -> PlansPanel(account, config.billingEnabled, products, config.plans,
                        onChoose = { product -> context.activity()?.let { container.subscriptions.purchase(it, product) } },
                        onSignIn = { page = "account" }, onRestore = { container.subscriptions.restore() })
                    else -> ProjectHome(projects, session?.user?.name, query, { query = it }, onNew = { showBrief = true }, onOpen = { selectedId = it.id; collapsed = emptySet() })
                }
            }
        }

        if (showBrief) ProjectBriefSheet(ideaTitle, ideaGoal, ideaContext, { ideaTitle = it }, { ideaGoal = it }, { ideaContext = it },
            onManual = { action {
                val created = WorkProject(title = ideaTitle.trim().ifBlank { ideaGoal.trim().take(160) }, goal = ideaGoal.trim())
                store.save(created); selectedId = created.id; page = "projects"; showBrief = false
                ideaTitle = ""; ideaGoal = ""; ideaContext = ""
            } },
            onPlan = { generate(ideaGoal, listOf(ideaTitle.takeIf { it.isNotBlank() }?.let { "Project name: $it" }, ideaContext).filterNotNull().joinToString("\n")) }, onDismiss = { showBrief = false })
        if (busy) PlanningDialog()
        if (connecting) AlertDialog(onDismissRequest = {}, title = { Text("Connecting your workspace") }, text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
        val preview = savedDraft
        if (preview != null && showDraft) DraftSheet(preview.draft, preview.request.parentId != null,
            onChange = { savedDraft = preview.copy(draft = it); cloud.updateDraft(requireNotNull(savedDraft)) }, onDismiss = { showDraft = false },
            onDiscard = { cloud.clearDraft(); savedDraft = null; showDraft = false },
            onApply = { action {
                val destination = preview.request.projectId
                val changed = if (destination != null) {
                    val current = requireNotNull(store.projects.value.firstOrNull { it.id == destination }) { "The project was removed. Export or discard this draft to continue." }
                    ProjectRules.appendDraft(current, preview.draft, preview.request.parentId)
                } else WorkProject(title = preview.draft.title, goal = preview.request.goal, tasks = preview.draft.tasks)
                store.save(changed); selectedId = changed.id; page = "projects"
                cloud.clearDraft(); savedDraft = null; showDraft = false; ideaTitle = ""; ideaGoal = ""; ideaContext = ""
            } })
        if (task != null) TaskSheet(task,
            onSave = { edited -> action { saveTask(edited); selectedTaskId = null } },
            onExpand = { edited -> action {
                val current = saveTask(edited)
                generate(edited.title, "Project: ${current.title}\nGoal: ${current.goal}\nTask context: ${edited.description}\nWorking notes: ${edited.notes}".take(12000), current.id, edited.id)
            } },
            onChild = { edited -> action { saveTask(edited); newParentId = edited.id; selectedTaskId = null; showAddTask = true } },
            onMove = { direction -> action {
                val current = requireNotNull(project)
                val siblings = current.tasks.filter { it.parentId == task.parentId }.sortedBy { it.order }
                val index = siblings.indexOfFirst { it.id == task.id }; val adjacent = siblings.getOrNull(index + direction)
                if (adjacent != null) store.save(current.copy(tasks = current.tasks.map { when (it.id) { task.id -> it.copy(order = adjacent.order); adjacent.id -> it.copy(order = task.order); else -> it } }))
            } }, onDelete = { deleteTask = true }, onDismiss = { selectedTaskId = null })
        if (showAddTask && project != null) AddTaskDialog(newParentId != null, onDismiss = { showAddTask = false }, onAdd = { title -> action {
            val existing = newParentId?.let { ProjectRules.updateStatus(project.tasks, it, "todo") } ?: project.tasks
            store.save(project.copy(tasks = existing + WorkTask(title = title, parentId = newParentId, order = (existing.maxOfOrNull { it.order } ?: -1) + 1)))
            showAddTask = false
        } })
        if (deleteProject && project != null) ConfirmDelete("Delete this project?", "Its tasks and working notes will be removed from this phone.", { deleteProject = false }) {
            action { store.remove(project.id); selectedId = null; deleteProject = false }
        }
        if (deleteTask && task != null && project != null) ConfirmDelete("Delete this task?", "Its smaller steps and working notes will be removed too.", { deleteTask = false }) {
            action { store.save(project.copy(tasks = ProjectRules.removeSubtree(project.tasks, task.id))); selectedTaskId = null; deleteTask = false }
        }
        if (deleteAccount) ConfirmDelete("Delete your cloud account?", "This removes your cloud identity, credits and this account’s local projects. Export your projects first. Manage or cancel an active subscription in Google Play separately.", { deleteAccount = false }) {
            action { val ownerId = requireNotNull(session).user.id; cloud.deleteAccount(); store.eraseOwner(ownerId); deleteAccount = false; snackbar.showSnackbar("Your account has been deleted.") }
        }
        if (adoptGuest) AlertDialog(onDismissRequest = { adoptGuest = false }, title = { Text("Bring your projects with you?") },
            text = { Text("Move this phone’s guest projects into the signed-in workspace. They stay on this phone and are not uploaded.") },
            confirmButton = { TextButton(onClick = { action { store.adoptGuestProjects(); adoptGuest = false } }) { Text("Move projects") } },
            dismissButton = { TextButton(onClick = { adoptGuest = false }) { Text("Leave in guest workspace") } })
        if (renameProject && project != null) EditProjectDialog(project, onDismiss = { renameProject = false }, onSave = { changed -> action { store.save(changed); renameProject = false } })
        if (showLicences) {
            val text = remember { listOf(R.raw.keepit_license, R.raw.manrope_license, R.raw.sora_license).joinToString("\n\n") { context.resources.openRawResource(it).bufferedReader().use { reader -> reader.readText() } } }
            AlertDialog(onDismissRequest = { showLicences = false }, title = { Text("Built on open source") },
                text = { Text("Work Like AI is based on keepIT. The interface uses Sora and Manrope. AndroidX and Kotlin are Apache 2.0; OkHttp/Retrofit are Apache 2.0; the Google SDKs are subject to Google SDK terms.\n\n$text", Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
                confirmButton = { TextButton(onClick = { showLicences = false }) { Text("Close") } })
        }
    }
}

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

@Composable
private fun ConfirmDelete(title: String, message: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton(onClick = confirm) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun EditProjectDialog(project: WorkProject, onDismiss: () -> Unit, onSave: (WorkProject) -> Unit) {
    var title by rememberSaveable(project.id) { mutableStateOf(project.title) }
    var goal by rememberSaveable(project.id) { mutableStateOf(project.goal) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Project brief") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(title, { title = it.take(160) }, label = { Text("Project name") })
            OutlinedTextField(goal, { goal = it.take(6000) }, label = { Text("What would you like to achieve?") }, minLines = 3, maxLines = 6)
        }
    }, confirmButton = { TextButton(onClick = { onSave(project.copy(title = title.trim(), goal = goal)) }, enabled = title.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
