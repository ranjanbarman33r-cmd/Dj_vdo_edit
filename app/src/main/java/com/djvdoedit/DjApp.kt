package com.djvdoedit

import android.app.Application
import android.content.Context
import com.djvdoedit.data.media.MediaStoreVideoRepository
import com.djvdoedit.data.media.VideoRepository
import com.djvdoedit.data.project.JsonProjectRepository
import com.djvdoedit.data.project.ProjectRepository
import com.djvdoedit.render.thumbnail.ThumbnailCache
import com.djvdoedit.render.thumbnail.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container (keeps the project free of DI-framework build complexity). */
class AppContainer(val context: Context) {
    /** Lives as long as the process; used for work that must finish even after a screen closes (saves, prefetch). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val videos: VideoRepository = MediaStoreVideoRepository(context)
    val projects: ProjectRepository = JsonProjectRepository(context)

    val thumbnailCache = ThumbnailCache()
    val thumbnails = ThumbnailLoader(context, thumbnailCache, appScope)
}

class DjApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }
}
