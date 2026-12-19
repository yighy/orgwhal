package io.github.yighy.orgwhal

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tells other apps when Orgwhal is opened and when it is left, so that one that syncs or backs up
 * the notes folder can do it then: get the changes made elsewhere as Orgwhal opens, send the ones
 * just saved once it is left, and send a file soon after it is saved, Orgwhal open or not (a
 * reminder done from its notification). These are the shared announcements [OPENED], [LEFT] and
 * [FILE_CHANGED], which any app may send: the sender names itself in [EXTRA_PACKAGE] and
 * [EXTRA_APP_NAME]; Orgwhal adds the folder's URI in [EXTRA_FOLDER], and the file's in
 * [EXTRA_FILE]. Orgwhal does not wait between saves: the listener gathers them. They go to every app that declares a receiver for them in its
 * manifest, and to receivers registered while running (Tasker, Automate). Off by default: any app
 * running could listen, so nothing is sent until *Settings → Advanced* turns it on.
 */
object AppEvents {
    const val OPENED = "io.github.yighy.action.APP_OPENED"
    const val LEFT = "io.github.yighy.action.APP_LEFT"
    const val FILE_CHANGED = "io.github.yighy.action.FILE_CHANGED"
    const val EXTRA_PACKAGE = "io.github.yighy.extra.PACKAGE"
    const val EXTRA_APP_NAME = "io.github.yighy.extra.APP_NAME"
    const val EXTRA_FOLDER = "io.github.yighy.extra.FOLDER"
    const val EXTRA_FILE = "io.github.yighy.extra.FILE"

    // Long enough for the note being edited to be saved once the app is left
    private const val AFTER_LEAVING_MS = 3_000L

    fun follow(app: Application, scope: CoroutineScope, on: () -> Boolean, folder: () -> Uri?) {
        fileChanged = { file -> if (on()) send(app, FILE_CHANGED, folder(), file) }
        var leaving: Job? = null
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                leaving?.cancel()
                if (on()) send(app, OPENED, folder())
            }

            override fun onStop(owner: LifecycleOwner) {
                leaving = scope.launch { delay(AFTER_LEAVING_MS); if (on()) send(app, LEFT, folder()) }
            }
        })
    }

    /** To call once a file of the folder was written, created, renamed or deleted. */
    var fileChanged: (Uri) -> Unit = {}
        private set

    private fun send(context: Context, action: String, folder: Uri?, file: Uri? = null) {
        fun intent() = Intent(action)
            .putExtra(EXTRA_PACKAGE, context.packageName)
            .putExtra(EXTRA_APP_NAME, context.getString(R.string.app_name))
            .apply { folder?.let { putExtra(EXTRA_FOLDER, it.toString()) } }
            .apply { file?.let { putExtra(EXTRA_FILE, it.toString()) } }
        // Receivers declared in a manifest only get a broadcast sent to their app; the manifest's
        // <queries> lets Orgwhal see the apps that have one
        val apps = runCatching {
            context.packageManager.queryBroadcastReceivers(intent(), 0).map { it.activityInfo.packageName }.distinct()
        }.getOrDefault(emptyList())
        apps.forEach {
            // Reaches the app even when it was stopped (swiped away on some phones, force-stopped)
            runCatching { context.sendBroadcast(intent().setPackage(it).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)) }
        }
        // Receivers registered while their app runs
        runCatching { context.sendBroadcast(intent()) }
    }
}
