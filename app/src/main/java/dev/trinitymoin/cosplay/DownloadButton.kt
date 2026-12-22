package dev.trinitymoin.cosplay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager

@Composable
internal fun DownloadButton(target: DownloadTarget, enabled: Boolean, plate: Color = Color.Transparent) {
    key(target.id) { DownloadControl(target, enabled, plate) }
}

@Composable
private fun DownloadControl(target: DownloadTarget, enabled: Boolean, plate: Color) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val manager = remember(context) { WorkManager.getInstance(context) }
    val jobs by remember(manager, target.id) {
        manager.getWorkInfosForUniqueWorkFlow(target.id)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val job = jobs.firstOrNull { !it.state.isFinished } ?: jobs.lastOrNull()
    val running = job != null && !job.state.isFinished
    val percent = job?.progress?.getInt(PROGRESS, 0) ?: 0
    val status = when (job?.state) {
        WorkInfo.State.RUNNING -> if (percent > 0) "Downloading · $percent%" else "Preparing download"
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> "Waiting for a connection"
        else -> null
    }
    var details by rememberSaveable { mutableStateOf(false) }
    var localProblem by rememberSaveable { mutableStateOf<String?>(null) }
    var watched by rememberSaveable { mutableStateOf<String?>(null) }
    val success = job?.state == WorkInfo.State.SUCCEEDED
    val failure = job?.state == WorkInfo.State.FAILED
    val where = job?.outputData?.getString(FILE_LOCATION)
    val problem = localProblem ?: job?.outputData?.getString(DOWNLOAD_ERROR)
    val notified = watched != null && watched == job?.id.toString()
    LaunchedEffect(job?.id, job?.state) {
        if (running) watched = job.id.toString()
        if (notified && failure) details = true
    }

    fun enqueue(folder: String?) {
        val work = target.request(folder)
        localProblem = null
        details = false
        watched = work.id.toString()
        manager.enqueueUniqueWork(target.id, ExistingWorkPolicy.KEEP, work)
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                enqueue(uri.toString())
            } catch (_: SecurityException) {
                localProblem = "Access denied. Choose another folder."
                details = true
            }
        }
    }
    fun begin(pick: Boolean = false) {
        try {
            if (pick || Build.VERSION.SDK_INT < 29) choose.launch(null)
            else enqueue(null)
        } catch (_: RuntimeException) {
            localProblem = "Cannot start the download. Check the Files app and retry."
            details = true
        }
    }

    val done = notified && success
    val action = when {
        running -> "Download progress"
        done -> "Saved to $where"
        failure || localProblem != null -> "Retry download"
        else -> "Download ${target.item}"
    }
    Box(contentAlignment = Alignment.Center) {
        val icon = when {
            done -> Art.Check
            failure || localProblem != null -> Art.Retry
            else -> Art.Download
        }
        Tool(icon, action, plate = plate, enabled = enabled || running || done,
            tint = when {
                running || done -> Mint
                failure || localProblem != null -> ErrorInk
                else -> Ink
            }, modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (status != null) stateDescription = status
            }) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (running || done || failure || localProblem != null) details = true else begin()
        }
        if (running) DownloadLine(percent, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).width(25.dp))
    }
    if (!details) return
    val title = when {
        running -> "Downloading ${target.item}"
        problem != null -> "Download failed"
        success -> "Download complete"
        else -> "Download ${target.item}"
    }
    PanelDialog(title, { details = false }) {
        val fill = Modifier.fillMaxWidth()
        when {
            running -> {
                Text(status.orEmpty(), color = Subtle)
                DownloadLine(percent, fill)
                NotificationOption()
                Action("Cancel download", fill, Art.Close) {
                    manager.cancelWorkById(job.id)
                    details = false
                }
            }
            problem != null -> {
                Text(problem, color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
                Action("Try again", fill, Art.Retry) { begin() }
                if (Build.VERSION.SDK_INT >= 29) Action("Choose folder", fill, Art.Files) { begin(true) }
            }
            success -> {
                Text("Saved to $where", color = Subtle)
                Action("Open file", fill, Art.External) {
                    val uri = job.outputData.getString(FILE_URI)
                    try {
                        if (uri != null) context.startActivity(viewDownloadedFile(uri))
                        details = false
                    } catch (_: RuntimeException) {
                        localProblem = "Cannot open this file. Check $where in Files."
                    }
                }
                Action("Download again", fill, Art.Download) { begin() }
            }
            else -> Action("Download", fill, Art.Download, enabled = enabled) { begin() }
        }
    }
}

@Composable
private fun DownloadLine(percent: Int, modifier: Modifier) {
    Box(modifier.height(3.dp).background(Rule, Smooth(1.dp))) {
        if (percent == 0) LoadingLine()
        else Box(Modifier.fillMaxWidth(percent / 100f).fillMaxHeight().background(Mint, Smooth(1.dp)))
    }
}

@Composable
private fun NotificationOption() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val permission = Manifest.permission.POST_NOTIFICATIONS
    var show by remember { mutableStateOf(context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { show = false }
    if (show) Action("Show notifications", Modifier.fillMaxWidth()) { notify.launch(permission) }
}
