package com.footagevault.app.ui

import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.footagevault.app.ImportActivity
import com.footagevault.app.work.BackupWorker
import com.footagevault.app.work.ImportService

/**
 * "Add from Google Photos": one tap opens Android's photo picker, which lists the phone's photos and videos and
 * the Google Photos library. What's chosen goes to the one confirm step ([ImportActivity]). The first time, a short
 * note says what happens next and where to switch Google Photos on in the picker; after that the picker opens directly.
 *
 * Returns the action to run on tap.
 */
@Composable
fun rememberAddFromPhotos(vm: AppViewModel): () -> Unit {
    val ctx = LocalContext.current
    var intro by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) ctx.startActivity(ImportActivity.intent(ctx, uris))
    }
    fun open() {
        try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
        catch (_: Exception) { vm.say("The photo picker couldn't open. In Google Photos, select and tap Share → Footage Vault.") }
    }
    if (intro) AlertDialog(
        onDismissRequest = { intro = false },
        title = { Text("Add from Google Photos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Your phone's photo picker opens next. Tick the photos and videos you want${pickLimit()?.let { " (up to $it at a time)" } ?: ""}, then confirm.")
                Text("Can't see your Google Photos there? In the picker, tap ⋮ → Cloud media app → Google Photos.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { intro = false; vm.prefs.photosIntroSeen = true; open() }) { Text("Choose") } },
        dismissButton = { TextButton(onClick = { intro = false }) { Text("Cancel") } },
    )
    return { if (vm.prefs.photosIntroSeen) open() else intro = true }
}

/** How many the picker lets you choose in one go (Android 13+). */
private fun pickLimit(): Int? = if (Build.VERSION.SDK_INT >= 33) runCatching { MediaStore.getPickImagesMaxLimit() }.getOrNull()?.takeIf { it > 1 } else null

/** The picker's own settings, where "Cloud media app" is set to Google Photos. False if this phone has no such screen. */
fun openPickerSettings(ctx: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    return runCatching { ctx.startActivity(Intent(MediaStore.ACTION_PICK_IMAGES_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}

/** Library: the way in. While an import is copying it shows how far that is, and opens Uploading. */
@Composable
fun AddFromPhotosCard(copying: ImportService.Progress?, onAdd: () -> Unit, onCopying: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = if (copying != null) onCopying else onAdd, shape = RoundedCornerShape(16.dp), color = c.primaryContainer.copy(alpha = .45f),
        modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AddPhotoAlternate, null, tint = c.primary)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (copying != null) "Copying from Google Photos" else "Add from Google Photos", style = MaterialTheme.typography.titleSmall)
                    Text(if (copying != null) copyLine(copying) else "Choose photos and videos to back up",
                        style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = c.onSurfaceVariant)
            }
            if (copying != null && copying.totalBytes > 0) LinearProgressIndicator(
                progress = { (copying.bytes.toFloat() / copying.totalBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
                trackColor = c.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
        }
    }
}

/** "3 of 12 · 1.2 GB of 3.4 GB" */
fun copyLine(p: ImportService.Progress): String = if (p.stopping) "Stopping…" else "${p.done} of ${p.total}" +
    if (p.totalBytes > 0) " · ${BackupWorker.fmtSize(p.bytes)} of ${BackupWorker.fmtSize(p.totalBytes)}" else ""
