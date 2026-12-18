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
 * just saved once it is left. The broadcasts [OPENED] and [LEFT] carry the folder's URI in
 * [EXTRA_FOLDER]. They go to every app that declares a receiver for them in its manifest, and to
 * receivers registered while running (Tasker, Automate). Off by default: any app running could
 * listen, so nothing is sent until *Settings → Advanced* turns it on.
 */
object AppEvents {
    const val OPENED = "io.github.yighy.orgwhal.action.OPENED"
    const val LEFT = "io.github.yighy.orgwhal.action.LEFT"
    const val EXTRA_FOLDER = "io.github.yighy.orgwhal.extra.FOLDER"

    // Long enough for the note being edited to be saved once the app is left
    private const val AFTER_LEAVING_MS = 3_000L

    fun follow(app: Application, scope: CoroutineScope, on: () -> Boolean, folder: () -> Uri?) {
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

    private fun send(context: Context, action: String, folder: Uri?) {
        fun intent() = Intent(action).apply { folder?.let { putExtra(EXTRA_FOLDER, it.toString()) } }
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
