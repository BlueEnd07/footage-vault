package com.footagevault.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.footagevault.app.data.Db
import com.footagevault.app.data.Importer
import com.footagevault.app.data.Prefs
import com.footagevault.app.ui.VaultTheme
import com.footagevault.app.ui.isDark
import com.footagevault.app.work.BackupWorker
import com.footagevault.app.work.ImportService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one step between choosing and backing up. Opened by "Add from Google Photos" in the app (Android's photo
 * picker) and by "Share → Footage Vault" from Google Photos or any other app. Says what was chosen, and Back up
 * starts the copying and opens the app's Uploading screen, which shows how it's going.
 */
class ImportActivity : ComponentActivity() {
    private val vm: ImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) vm.load(Importer.sharedUris(intent))
        val prefs = Prefs(this)
        setContent {
            val dark = isDark(prefs.theme)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            VaultTheme(prefs.theme) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    ImportScreen(vm, signedIn = prefs.signedIn, onClose = ::finish, onBackUp = { album ->
                        vm.start(album)
                        startActivity(Intent(this, MainActivity::class.java).putExtra("screen", "uploading")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        finish()
                    })
                }
            }
        }
    }

    companion object {
        /** Hands photos and videos chosen in Android's photo picker to this screen, like a share does. */
        fun intent(ctx: android.content.Context, uris: List<Uri>): Intent = Intent(ctx, ImportActivity::class.java)
            .setAction(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

class ImportViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext
    sealed interface State {
        data object Reading : State
        data class Ready(val videos: List<Importer.Source>, val skipped: Int, val albums: List<String>, val freeBytes: Long, val telegram: Boolean) : State
    }
    private val _state = MutableStateFlow<State>(State.Reading)
    val state = _state.asStateFlow()

    fun load(uris: List<Uri>) = viewModelScope.launch(Dispatchers.IO) {
        val (videos, skipped) = Importer.describe(ctx, uris)
        val albums = Db.get(ctx).albums().map { it.name }.sorted()
        _state.value = State.Ready(videos, skipped, albums, Importer.dir(ctx).usableSpace, Prefs(ctx).tgChatId != 0L)
    }

    /** Hands everything to the background copier (ImportService). */
    fun start(album: String?) {
        val ready = _state.value as? State.Ready ?: return
        ImportService.start(ctx, ready.videos, album)
    }
}

@Composable
private fun ImportScreen(vm: ImportViewModel, signedIn: Boolean, onClose: () -> Unit, onBackUp: (String?) -> Unit) {
    val state by vm.state.collectAsState()
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Outlined.CloudUpload, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 24.dp).size(40.dp))
        when (val s = state) {
            ImportViewModel.State.Reading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is ImportViewModel.State.Ready -> ReadyPane(s, signedIn, onClose, onBackUp)
        }
    }
}

@Composable
private fun ReadyPane(s: ImportViewModel.State.Ready, signedIn: Boolean, onClose: () -> Unit, onBackUp: (String?) -> Unit) {
    val c = MaterialTheme.colorScheme
    if (s.videos.isEmpty()) {
        Text("Nothing to back up here", style = MaterialTheme.typography.headlineSmall)
        if (s.skipped > 0) Text("GIFs and other files are left out.", color = c.onSurfaceVariant)
        OutlinedButton(onClick = onClose) { Text("Close") }
        return
    }
    var album by remember { mutableStateOf("") }
    var albumOpen by remember { mutableStateOf(false) }
    val bytes = s.videos.sumOf { it.size.coerceAtLeast(0) }
    val tooBig = bytes > s.freeBytes - 300_000_000L

    Text("Back up ${words(s.videos)}?", style = MaterialTheme.typography.headlineSmall)
    if (bytes > 0) Text(BackupWorker.fmtSize(bytes), color = c.onSurfaceVariant)

    // Only what needs attention: each line appears when it applies.
    val warnings = buildList {
        if (tooBig) add("Not enough space on the phone: these need ${BackupWorker.fmtSize(bytes)} and ${BackupWorker.fmtSize(s.freeBytes)} is free. Choose fewer at a time.")
        if (s.videos.any { it.photo } && !s.telegram) add("Photos are backed up to Telegram. Connect it in Settings → Telegram, or the photos will wait.")
        if (!signedIn) add("You're not signed in yet. They upload once you sign in in the app.")
    }
    warnings.forEach { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
    if (s.skipped > 0) Text("${s.skipped} GIF${if (s.skipped == 1) "" else "s"} or other file${if (s.skipped == 1) "" else "s"} left out.",
        color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

    if (!albumOpen) TextButton(onClick = { albumOpen = true }, modifier = Modifier.offset(x = (-12).dp)) {
        Icon(Icons.Outlined.LibraryAdd, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp)); Text("Add to an album")
    } else {
        OutlinedTextField(album, { album = it }, label = { Text("Album name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (s.albums.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(s.albums) { name -> FilterChip(album == name, { album = if (album == name) "" else name }, { Text(name) }) }
        }
    }

    Spacer(Modifier.height(4.dp))
    Button(onClick = { onBackUp(album) }, enabled = !tooBig, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Back up") }
    TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    Text("They're copied into the app first, then backed up with their date and place. The copies are removed once the backup is done.",
        style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
}

/** "3 photos and 2 videos" */
private fun words(list: List<Importer.Source>): String {
    val photos = list.count { it.photo }; val videos = list.size - photos
    fun n(k: Int, w: String) = "$k $w${if (k == 1) "" else "s"}"
    return listOfNotNull(if (photos > 0) n(photos, "photo") else null, if (videos > 0) n(videos, "video") else null).joinToString(" and ")
}
