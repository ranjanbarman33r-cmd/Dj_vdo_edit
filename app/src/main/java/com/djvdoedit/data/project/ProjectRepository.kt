package com.djvdoedit.data.project

import android.content.Context
import com.djvdoedit.domain.model.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

interface ProjectRepository {
    suspend fun list(): List<Project>
    suspend fun load(id: String): Project?
    suspend fun save(project: Project)
    suspend fun delete(id: String)
}

/** One JSON file per project in app-private storage. Writes are atomic (temp file + rename). */
class JsonProjectRepository(context: Context) : ProjectRepository {
    private val dir = File(context.filesDir, "projects").apply { mkdirs() }
    private val lock = Mutex()

    private fun fileFor(id: String) = File(dir, "$id.json")

    override suspend fun list(): List<Project> = withContext(Dispatchers.IO) {
        lock.withLock {
            dir.listFiles { f -> f.extension == "json" }
                ?.mapNotNull { f -> runCatching { ProjectJson.projectFromString(f.readText()) }.getOrNull() }
                ?.sortedByDescending { it.updatedAt }
                ?: emptyList()
        }
    }

    override suspend fun load(id: String): Project? = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = fileFor(id)
            if (!f.exists()) null else runCatching { ProjectJson.projectFromString(f.readText()) }.getOrNull()
        }
    }

    override suspend fun save(project: Project) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val tmp = File(dir, "${project.id}.json.tmp")
                tmp.writeText(ProjectJson.projectToString(project))
                val target = fileFor(project.id)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                }
            }
        }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { lock.withLock { fileFor(id).delete() } }
    }
}
