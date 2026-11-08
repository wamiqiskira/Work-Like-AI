package org.hyperstarit.keepitapp.work

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class WorkTask(
    val id: String = UUID.randomUUID().toString(),
    val parentId: String? = null,
    val title: String,
    val description: String = "",
    val notes: String = "",
    val status: String = "todo",
    val order: Int = 0,
)

@Serializable
data class WorkProject(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val goal: String = "",
    val tasks: List<WorkTask> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class PlanDraft(val title: String, val assumptions: List<String> = emptyList(), val tasks: List<WorkTask>)

@Serializable
data class ProjectArchive(val schemaVersion: Int = 1, val projects: List<WorkProject>)

data class TaskRow(val task: WorkTask, val depth: Int, val hasChildren: Boolean)

/**
 * A generated plan as bite-sized checklist rows, in the order the plan shows them. Milestones and
 * their steps are all kept: a milestone is still something to tick off, and dropping it would lose
 * the structure the model was asked for.
 */
fun stepsFromPlan(draft: PlanDraft): List<String> =
    ProjectRules.rows(draft.tasks).map { it.task.title.trim() }.filter { it.isNotEmpty() }

/** Pure project rules shared by the local database and UI, without Android dependencies. */
object ProjectRules {
    val statuses = listOf("todo", "in_progress", "blocked", "done")

    fun validate(project: WorkProject) {
        require(project.id.isNotBlank() && project.id.length <= 100)
        require(project.title.isNotBlank() && project.title.length <= 200)
        require(project.goal.length <= 12000 && project.tasks.size <= 5000)
        val byId = project.tasks.associateBy { it.id }
        require(byId.size == project.tasks.size) { "Task identifiers must be unique." }
        for (task in project.tasks) {
            require(task.id.isNotBlank() && task.id.length <= 100 && task.title.isNotBlank() && task.title.length <= 200)
            require(task.description.length <= 12000 && task.notes.length <= 50000 && task.status in statuses)
            val visited = mutableSetOf(task.id)
            var parent = task.parentId
            while (parent != null) {
                require(visited.add(parent) && visited.size <= 20) { "Invalid task hierarchy." }
                parent = requireNotNull(byId[parent]) { "A parent task is missing." }.parentId
            }
        }
    }

    fun rows(tasks: List<WorkTask>, collapsed: Set<String> = emptySet()): List<TaskRow> {
        val children = tasks.groupBy { it.parentId }
        return buildList {
            fun addChildren(parentId: String?, depth: Int) {
                children[parentId].orEmpty().sortedBy { it.order }.forEach { task ->
                    val hasChildren = !children[task.id].isNullOrEmpty()
                    add(TaskRow(task, depth, hasChildren))
                    if (task.id !in collapsed) addChildren(task.id, depth + 1)
                }
            }
            addChildren(null, 0)
        }
    }

    fun leaves(tasks: List<WorkTask>): List<WorkTask> {
        val parents = tasks.mapNotNull { it.parentId }.toSet()
        return rows(tasks).map { it.task }.filter { it.id !in parents }
    }
    fun progress(tasks: List<WorkTask>): Float {
        val leaves = leaves(tasks)
        return if (leaves.isEmpty()) 0f else leaves.count { it.status == "done" }.toFloat() / leaves.size
    }
    fun next(tasks: List<WorkTask>): WorkTask? = leaves(tasks).firstOrNull { it.status == "in_progress" }
        ?: leaves(tasks).firstOrNull { it.status == "todo" }

    fun updateStatus(tasks: List<WorkTask>, id: String, status: String): List<WorkTask> {
        require(status in statuses)
        if (status == "done" && tasks.any { it.parentId == id && it.status != "done" }) {
            throw IllegalArgumentException("Complete this task's steps first.")
        }
        val reopening = status != "done"
        val reopenIds = mutableSetOf<String>()
        if (reopening) {
            var parent = tasks.firstOrNull { it.id == id }?.parentId
            while (parent != null) { reopenIds.add(parent); parent = tasks.firstOrNull { it.id == parent }?.parentId }
        }
        return tasks.map { task -> when {
            task.id == id -> task.copy(status = status)
            task.id in reopenIds && task.status == "done" -> task.copy(status = "todo")
            else -> task
        } }
    }

    fun removeSubtree(tasks: List<WorkTask>, id: String): List<WorkTask> {
        val removed = mutableSetOf(id)
        do { val before = removed.size; tasks.filter { it.parentId in removed }.forEach { removed.add(it.id) } } while (removed.size != before)
        return tasks.filter { it.id !in removed }
    }

    fun appendDraft(project: WorkProject, draft: PlanDraft, parentId: String?): WorkProject {
        require(parentId == null || project.tasks.any { it.id == parentId })
        val ids = draft.tasks.associate { it.id to UUID.randomUUID().toString() }
        val added = draft.tasks.mapIndexed { index, task -> task.copy(
            id = ids.getValue(task.id), parentId = task.parentId?.let { ids.getValue(it) } ?: parentId,
            status = "todo", order = project.tasks.size + index,
        ) }
        val existing = if (parentId != null) updateStatus(project.tasks, parentId, "todo") else project.tasks
        return project.copy(tasks = existing + added, updatedAt = System.currentTimeMillis()).also(::validate)
    }
}
