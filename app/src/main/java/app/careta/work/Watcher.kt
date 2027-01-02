package app.careta.work

import app.careta.core.tr
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.careta.R
import app.careta.data.AppState
import app.careta.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Android starts this when the photo collection changes. It handles the new photos, then waits for the next change. */
class PhotoWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val more = Copier(applicationContext).catchUp()
        Watcher.wait(applicationContext, now = more, ExistingWorkPolicy.APPEND_OR_REPLACE)
        Result.success()
    }
}

/** A safety net every few hours: missed photos, old copies and the monthly change. */
class TidyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val copier = Copier(applicationContext)
        copier.catchUp()
        copier.tidy()
        announce(Store.get(applicationContext))
        Result.success()
    }

    private fun announce(store: Store) {
        val s = store.now
        val today = s.today()
        if (!s.ready || s.toldSlot == today.slot) return
        if (s.toldSlot >= 0 && s.settings.tell) notify(s)
        store.update { it.copy(toldSlot = today.slot) }
    }

    private fun notify(s: AppState) {
        val c = applicationContext
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("change", tr("Identity changes"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName)!!, PendingIntent.FLAG_IMMUTABLE) // as its icon does, so it goes back to what was open
        // The identity stays out of the lock screen; people nearby don't need to know it.
        manager.notify(1, NotificationCompat.Builder(c, "change").setSmallIcon(R.drawable.ic_mask)
            .setContentTitle(tr("You have a new identity")).setContentText(tr("Open Careta to see who you are this month."))
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

object Watcher {
    fun start(context: Context) {
        wait(context, now = true, ExistingWorkPolicy.REPLACE)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "tidy", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<TidyWorker>(6, TimeUnit.HOURS).build(),
        )
    }

    /** A worker must append its next run: replacing its own work would cancel itself. */
    internal fun wait(context: Context, now: Boolean, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<PhotoWorker>()
        if (!now) request.setConstraints(
            Constraints.Builder()
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .apply { if (Store.get(context).now.settings.videos) addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true) }
                .setTriggerContentUpdateDelay(3, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(20, TimeUnit.SECONDS)
                .build(),
        )
        WorkManager.getInstance(context).enqueueUniqueWork("photos", policy, request.build())
    }
}
