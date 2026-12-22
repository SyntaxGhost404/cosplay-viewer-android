package dev.trinitymoin.cosplay

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val DOWNLOAD_CHANNEL = "originals"
internal const val FILE_URI = "file"
internal const val FILE_NAME = "name"
internal const val FILE_LOCATION = "location"
internal const val PROGRESS = "percent"
internal const val DOWNLOAD_ERROR = "error"

internal fun DownloadTarget.request(folder: String? = null) = OneTimeWorkRequestBuilder<DownloadWorker>()
    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    .setInputData(workDataOf(
        "kind" to key.kind.path, "slug" to key.slug, "photo" to photoNumber, "source" to photoUrl, "folder" to folder
    ))
    .build()

internal fun Data.downloadTarget(): DownloadTarget {
    val key = requireNotNull(Key.from(getString("kind").orEmpty(), getString("slug").orEmpty()))
    return DownloadTarget(key, getInt("photo", 0), getString("source"))
}

internal fun downloadMessage(e: Exception): String = when {
    e is DownloadProblem -> e.message.orEmpty()
    e is Failure -> e.label
    e is SecurityException -> "Access denied. Choose another folder."
    e.message?.contains("ENOSPC") == true -> "Storage full. Free up space and retry."
    e is IOException -> "Could not save the file. Check storage or choose another folder."
    else -> "Download failed. Try again."
}

internal fun viewDownloadedFile(uri: String) = Intent(Intent.ACTION_VIEW).apply {
    data = uri.toUri()
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

class DownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val notifications by lazy { applicationContext.getSystemService(NotificationManager::class.java) }
    private val number = id.hashCode().and(0x3fffffff) + 10
    private val target by lazy { inputData.downloadTarget() }
    private val label get() = "Downloading ${target.item}"
    private val registry by lazy { WorkManager.getInstance(applicationContext) }

    private fun notification(title: String) = NotificationCompat.Builder(applicationContext, DOWNLOAD_CHANNEL)
        .setSmallIcon(R.drawable.ic_download)
        .setColor(0xffb5f59e.toInt())
        .setContentTitle(title)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    private fun foreground(percent: Int): ForegroundInfo {
        val intent = Intent(applicationContext, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW).setData(target.key.link.toUri())
        val content = PendingIntent.getActivity(applicationContext, number, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val visible = notification(label)
            .setOngoing(true)
            .setContentIntent(content)
            .setProgress(100, percent, percent == 0)
            .addAction(0, "Cancel", registry.createCancelPendingIntent(id))
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(number, visible, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(number, visible)
    }

    private fun announce(title: String, body: String, file: DownloadedFile? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val intent = file?.let { viewDownloadedFile(it.uri) }
                ?: Intent(applicationContext, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(target.key.link.toUri())
            val open = PendingIntent.getActivity(applicationContext, number, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val done = notification(title).setContentText(body).setContentIntent(open).setAutoCancel(true).build()
            notifications?.notify(id.toString(), number, done)
        } catch (_: RuntimeException) { /* Notification access changed. The result is still available in the app. */ }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val folder = inputData.getString("folder")?.toUri()
        val where = if (folder == null) "Downloads/Cosplay" else "the selected folder"
        try {
            notifications?.createNotificationChannel(NotificationChannel(
                DOWNLOAD_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW
            ))
            var canPromote = true
            suspend fun show(percent: Int) {
                if (!canPromote) return
                try {
                    setForeground(foreground(percent))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalStateException) {
                    // Android can defer foreground starts when the device reconnects.
                    // WorkManager still owns this job and reports in-app progress.
                    canPromote = false
                }
            }
            show(0)
            val app = applicationContext as ViewerApplication
            val downloads = OriginalDownloads(app.fileSource(), app.cacheDir)
            var last = -1
            var updated = 0L
            val result = downloads.save(target, DownloadStorage(app, folder)) { fraction ->
                val now = SystemClock.elapsedRealtime()
                val percent = (fraction * 100).toInt().coerceIn(0, 99)
                if (percent > last && (now - updated >= 400 || last < 0)) {
                    setProgress(workDataOf(PROGRESS to percent))
                    show(percent)
                    last = percent
                    updated = now
                }
            }
            announce("Download complete", "Saved to $where", result)
            Result.success(workDataOf(FILE_URI to result.uri, FILE_NAME to result.name, FILE_LOCATION to where))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val problem = downloadMessage(e)
            announce("Download failed", problem)
            Result.failure(workDataOf(DOWNLOAD_ERROR to problem))
        }
    }
}
