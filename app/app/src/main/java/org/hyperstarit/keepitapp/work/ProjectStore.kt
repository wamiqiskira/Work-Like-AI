package org.hyperstarit.keepitapp.work

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Local project database; keepIT's original note cache remains separate and compatible. */
class ProjectStore(context: Context) {
    private val helper = ProjectDatabase(context.applicationContext)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private var owner = "guest"
    private val _projects = MutableStateFlow<List<WorkProject>>(emptyList())
    val projects: StateFlow<List<WorkProject>> = _projects

    suspend fun selectOwner(userId: String?) = withContext(Dispatchers.IO) { mutex.withLock {
        owner = userId ?: "guest"; _projects.value = emptyList(); reload()
    } }
    private fun reload() {
        val result = mutableListOf<WorkProject>()
        helper.readableDatabase.query("projects", arrayOf("document"), "owner=?", arrayOf(owner), null, null, "updated_at DESC").use { cursor ->
            while (cursor.moveToNext()) result += json.decodeFromString<WorkProject>(cursor.getString(0)).also(ProjectRules::validate)
        }
        _projects.value = result
    }
    suspend fun save(project: WorkProject) = withContext(Dispatchers.IO) { mutex.withLock {
        ProjectRules.validate(project)
        helper.readableDatabase.rawQuery("SELECT owner FROM projects WHERE id=?", arrayOf(project.id)).use { cursor ->
            require(!cursor.moveToFirst() || cursor.getString(0) == owner) { "This project belongs to a different workspace." }
        }
        val document = project.copy(updatedAt = System.currentTimeMillis())
        val values = ContentValues().apply {
            put("id", document.id); put("owner", owner); put("document", json.encodeToString(document)); put("updated_at", document.updatedAt)
        }
        helper.writableDatabase.insertWithOnConflict("projects", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        reload()
    } }
    suspend fun remove(id: String) = withContext(Dispatchers.IO) { mutex.withLock {
        helper.writableDatabase.delete("projects", "id=? AND owner=?", arrayOf(id, owner)); reload()
    } }
    suspend fun guestCount(): Int = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT count(*) FROM projects WHERE owner='guest'", null).use { it.moveToFirst(); it.getInt(0) }
    }
    suspend fun adoptGuestProjects() = withContext(Dispatchers.IO) { mutex.withLock {
        require(owner != "guest")
        helper.writableDatabase.update("projects", ContentValues().apply { put("owner", owner) }, "owner='guest'", null)
        reload()
    } }
    suspend fun eraseCurrent() = withContext(Dispatchers.IO) { mutex.withLock {
        helper.writableDatabase.delete("projects", "owner=?", arrayOf(owner)); reload()
    } }
    suspend fun eraseOwner(userId: String) = withContext(Dispatchers.IO) { mutex.withLock {
        helper.writableDatabase.delete("projects", "owner=?", arrayOf(userId)); reload()
    } }
    fun export(): String = json.encodeToString(ProjectArchive(projects = _projects.value))
    suspend fun importCopies(text: String) {
        require(text.length <= 5_000_000) { "Choose a backup smaller than 5 MB." }
        val archive = json.decodeFromString<ProjectArchive>(text)
        require(archive.schemaVersion == 1 && archive.projects.size <= 500) { "Unsupported project backup." }
        archive.projects.forEach(ProjectRules::validate)
        withContext(Dispatchers.IO) { mutex.withLock {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                for (original in archive.projects) {
                    val copy = original.copy(id = UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis())
                    db.insertOrThrow("projects", null, ContentValues().apply {
                        put("id", copy.id); put("owner", owner); put("document", json.encodeToString(copy)); put("updated_at", copy.updatedAt)
                    })
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            reload()
        } }
    }
}

private class ProjectDatabase(context: Context) : SQLiteOpenHelper(context, "worklikeai-projects.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE projects(id TEXT PRIMARY KEY,owner TEXT NOT NULL,document TEXT NOT NULL,updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX project_owner ON projects(owner,updated_at DESC)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Add ordered migrations here when schema version increases; never recreate user data.
        error("Unsupported database upgrade: $oldVersion to $newVersion")
    }
}
