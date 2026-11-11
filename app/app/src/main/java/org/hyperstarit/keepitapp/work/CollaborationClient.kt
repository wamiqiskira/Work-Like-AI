package org.hyperstarit.keepitapp.work

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * The collaboration engine, seen from the app.
 *
 * Every call goes through the same signed-in session as the rest of the workspace, so a person
 * only ever sees the workspaces, notes and tasks they are allowed to see. The service holds the
 * real identities; the app only knows usernames, characters and colours.
 */
@Serializable
data class MyProfile(
    val id: String = "",
    val username: String? = null,
    val displayName: String = "",
    val character: String = "ember",
    val color: Int = 0,
    val hasUsername: Boolean = false,
)

/** Somebody in the workspace: a friend, a member, or a person you found by name. */
@Serializable
data class Person(
    val id: String = "",
    val username: String? = null,
    val displayName: String = "",
    val character: String = "ember",
    val color: Int = 0,
    val isFriend: Boolean = false,
    val requestSent: Boolean = false,
)

@Serializable
data class Workspace(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val ownerId: String = "",
    val role: String = "member",
    val members: Int = 0,
    val openTasks: Int = 0,
    val isOwner: Boolean = false,
)

@Serializable
data class Invitation(
    val id: String = "",
    val workspaceId: String = "",
    val workspaceName: String = "",
    val username: String = "",
    val role: String = "member",
)

/** A piece of work that can belong to somebody. */
@Serializable
data class SharedTask(
    val id: String = "",
    val workspaceId: String = "",
    val title: String = "",
    val description: String = "",
    val assignmentStatus: String = "unassigned",
    val assignedTo: String? = null,
    val deadline: Long? = null,
    val milestone: Int = 0,
    val source: String = "manual",
    val assignee: Person? = null,
    val creator: Person? = null,
    val blockedBy: List<Blocker> = emptyList(),
    val isBlocked: Boolean = false,
)

/** Something a task waits for, and who holds it. */
@Serializable
data class Blocker(
    val id: String = "",
    val title: String = "",
    val assignedTo: String? = null,
    val assignmentStatus: String = "",
)

@Serializable
data class MilestoneProgress(val milestone: Int = 0, val total: Int = 0, val completed: Int = 0)

@Serializable
data class Progress(val total: Int = 0, val completed: Int = 0, val milestones: List<MilestoneProgress> = emptyList())

@Serializable
data class Subagents(
    val friends: List<Person> = emptyList(),
    val requests: List<Person> = emptyList(),
    val outbox: List<Person> = emptyList(),
)

@Serializable
data class TaskBoard(
    val tasks: List<SharedTask> = emptyList(),
    val members: List<Person> = emptyList(),
    val progress: Progress = Progress(),
)

@Serializable
data class MyTasks(
    val tasks: List<SharedTask> = emptyList(),
    val workspaces: List<Workspace> = emptyList(),
    val pending: List<SharedTask> = emptyList(),
    val accepted: List<SharedTask> = emptyList(),
    val blocked: List<SharedTask> = emptyList(),
)

@Serializable
data class CrewMember(val userId: String = "", val role: String = "member", val joinedAt: Long = 0)

@Serializable
data class WorkspaceDetail(
    val workspace: Workspace = Workspace(),
    val role: String = "member",
    val members: List<Person> = emptyList(),
    val invitations: List<Invitation> = emptyList(),
    val invitationsForMe: List<Invitation> = emptyList(),
)

@Serializable
data class SharedNote(
    val id: String = "",
    val workspaceId: String = "",
    val title: String = "",
    val body: String = "",
    val visibility: String = "private",
    val permission: String = "read",
)

@Serializable
data class MentionReport(
    val resolved: List<Username> = emptyList(),
    val unknown: List<String> = emptyList(),
    val ambiguous: List<AmbiguousMention> = emptyList(),
)

/** What a scheduling review found. A finding is a suggestion, never a change. */
@Serializable
data class Suggestion(val kind: String = "", val taskId: String = "", val personId: String? = null)

@Serializable
data class ConflictFinding(
    val kind: String = "",
    val severity: String = "medium",
    val taskId: String = "",
    val title: String = "",
    val detail: String = "",
    val personId: String? = null,
    val suggestion: Suggestion? = null,
)

@Serializable
data class ConflictReport(
    val findings: List<ConflictFinding> = emptyList(),
    val tasks: Int = 0,
    val openTasks: Int = 0,
    val members: List<Person> = emptyList(),
)

@Serializable
data class Username(val username: String = "")

@Serializable
data class AmbiguousMention(val mention: String = "", val candidates: List<Username> = emptyList())

/** The typed calls the collaboration engine offers. */
class CollaborationClient(private val cloud: PlanningClient) {
    private val json get() = cloud.json

    private inline fun <reified T> decode(text: String): T = json.decodeFromString(text)

    suspend fun profile(): MyProfile = field(cloud.call("/v1/users/me"), "profile")

    suspend fun saveProfile(username: String? = null, displayName: String? = null): MyProfile {
        val payload = buildString {
            append("{")
            if (displayName != null) append("\"displayName\":${json.encodeToString(String.serializer(), displayName)},")
            if (username != null) append("\"username\":${json.encodeToString(String.serializer(), username)}")
            append("}")
        }
        return field(cloud.call("/v1/users/me", "PATCH", payload), "profile")
    }

    suspend fun search(query: String): List<Person> =
        field(cloud.call("/v1/users/search?q=" + java.net.URLEncoder.encode(query, "UTF-8")), "results")

    suspend fun subagents(): Subagents = decode(cloud.call("/v1/subagents"))

    suspend fun requestSubagent(username: String) {
        cloud.call("/v1/subagents/requests", "POST", "{\"username\":${json.encodeToString(String.serializer(), username)}}")
    }

    suspend fun answerRequest(requestId: String, accept: Boolean) {
        cloud.call("/v1/subagents/requests/$requestId/${if (accept) "accept" else "decline"}", "POST", "{}")
    }

    suspend fun removeSubagent(id: String) { cloud.call("/v1/subagents/$id", "DELETE") }

    suspend fun workspaces(): List<Workspace> = field(cloud.call("/v1/workspaces"), "workspaces")

    suspend fun workspace(id: String): WorkspaceDetail = decode(cloud.call("/v1/workspaces/$id"))

    suspend fun createWorkspace(name: String): WorkspaceDetail =
        decode(cloud.call("/v1/workspaces", "POST", "{\"name\":${json.encodeToString(String.serializer(), name)}}"))

    suspend fun invite(workspaceId: String, username: String) {
        cloud.call("/v1/workspaces/$workspaceId/invitations", "POST", "{\"username\":${json.encodeToString(String.serializer(), username)}}")
    }

    suspend fun answerInvitation(id: String, accept: Boolean) {
        cloud.call("/v1/invitations/$id/${if (accept) "accept" else "decline"}", "POST", "{}")
    }

    suspend fun invitations(): List<Invitation> = field(cloud.call("/v1/invitations"), "invitations")

    suspend fun board(workspaceId: String): TaskBoard = decode(cloud.call("/v1/workspaces/$workspaceId/tasks"))

    suspend fun notes(workspaceId: String): List<SharedNote> =
        field(cloud.call("/v1/workspaces/$workspaceId/notes"), "notes")

    suspend fun createTask(workspaceId: String, title: String, assignee: String?): SharedTask {
        val payload = buildString {
            append("{\"title\":${json.encodeToString(String.serializer(), title)}")
            if (!assignee.isNullOrBlank()) append(",\"assignedTo\":${json.encodeToString(String.serializer(), assignee)}")
            append("}")
        }
        return field(cloud.call("/v1/workspaces/$workspaceId/tasks", "POST", payload), "task")
    }

    suspend fun act(taskId: String, action: String, assignedTo: String? = null) {
        val payload = buildString {
            append("{\"action\":${json.encodeToString(String.serializer(), action)}")
            if (!assignedTo.isNullOrBlank()) append(",\"assignedTo\":${json.encodeToString(String.serializer(), assignedTo)}")
            append("}")
        }
        cloud.call("/v1/tasks/$taskId", "PATCH", payload)
    }

    suspend fun myTasks(): MyTasks = decode(cloud.call("/v1/tasks/mine"))

    /** The scheduling review: what looks wrong, and who is involved. Nothing is changed. */
    suspend fun conflicts(workspaceId: String): ConflictReport = decode(cloud.call("/v1/workspaces/$workspaceId/conflicts"))

    /** A note shared with the workspace, so everyone in it can read it. */
    suspend fun createSharedNote(workspaceId: String, title: String, body: String): SharedNote {
        val payload = "{\"title\":${json.encodeToString(String.serializer(), title)},\"body\":${json.encodeToString(String.serializer(), body)}}"
        return field(cloud.call("/v1/workspaces/$workspaceId/notes", "POST", payload), "note")
    }

    suspend fun shareNote(noteId: String, username: String, permission: String) {
        cloud.call("/v1/notes/$noteId/share", "POST",
            "{\"username\":${json.encodeToString(String.serializer(), username)},\"permission\":${json.encodeToString(String.serializer(), permission)}}")
    }

    /** Reads one field out of a wrapper object such as `{"profile": {...}}`. */
    private inline fun <reified T> field(text: String, name: String): T {
        val element = json.parseToJsonElement(text).jsonObject[name] ?: error("The workspace did not answer as expected.")
        return json.decodeFromJsonElement(element)
    }
}
