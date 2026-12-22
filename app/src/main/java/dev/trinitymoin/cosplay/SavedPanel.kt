package dev.trinitymoin.cosplay

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp

@Composable
internal fun SavedPanel(status: FileStatus, ui: ViewerState, model: ViewerModel) {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) model.exportSaved { items -> SavedFiles.write(resolver, uri, items) }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importSaved { SavedFiles.read(resolver, uri) }
    }
    fun choose(open: () -> Unit) {
        try { open() } catch (_: RuntimeException) {
            model.filePanel(FileStatus("File picker unavailable. Enable a files app and retry.", error = true))
        }
    }
    PanelDialog("Saved items", { model.filePanel(null) }) {
        Text("Back up saved links. Import adds missing items and keeps your existing ones.",
            color = Subtle, fontSize = 15.sp, lineHeight = 21.sp)
        Action("Export", Modifier.fillMaxWidth(), Art.Export, enabled = ui.saved.isNotEmpty() && !status.busy) {
            choose { export.launch("Cosplay.json") }
        }
        Action("Import", Modifier.fillMaxWidth(), Art.Import, enabled = !status.busy && !ui.sessionOnly) {
            choose { restore.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
        }
        if (status.busy) LoadingLine()
        if (status.message != null) Text(status.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (status.error) ErrorInk else Mint, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
