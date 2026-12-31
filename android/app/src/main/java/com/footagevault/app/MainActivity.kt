package com.footagevault.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.footagevault.app.data.Item
import com.footagevault.app.data.combinedProgress
import com.footagevault.app.net.Auth
import com.footagevault.app.ui.AlbumPicker
import com.footagevault.app.ui.AppViewModel
import com.footagevault.app.ui.ConfirmDialog
import com.footagevault.app.ui.ChangeDateDialog
import com.footagevault.app.ui.DeleteDialog
import com.footagevault.app.ui.DuplicatesScreen
import com.footagevault.app.ui.isDark
import com.footagevault.app.ui.Filter
import com.footagevault.app.ui.LibraryScreen
import com.footagevault.app.ui.MapScreen
import com.footagevault.app.ui.UploadsScreen
import com.footagevault.app.ui.NameDialog
import com.footagevault.app.ui.Onboarding
import com.footagevault.app.ui.SettingsScreen
import com.footagevault.app.ui.VaultTheme
import com.footagevault.app.ui.VideoGrid
import com.footagevault.app.ui.ViewerScreen
import com.footagevault.app.ui.playsInYouTubePlayer
import com.footagevault.app.ui.youTubePlayerIntent
import com.footagevault.app.work.BackupWorker

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startScreen = intent.getStringExtra("screen")
        setContent {
            val theme by vm.theme.collectAsState()
            val dark = isDark(theme)
            // Status / navigation bar icons follow the app's theme, not just the phone's.
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            VaultTheme(theme) { Surface(color = MaterialTheme.colorScheme.background) { Root(vm, startScreen) } }
        }
    }

    override fun onResume() {
        super.onResume()
        if (vm.prefs.onboarded) vm.rescan()
    }
}

private sealed interface Page {
    data object Videos : Page
    data object Library : Page
    data object Map : Page
    data class Album(val pid: String) : Page
    data class Event(val key: String) : Page
    data class Filtered(val f: Filter) : Page
    data object Duplicates : Page
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(vm: AppViewModel, startScreen: String?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var onboarded by remember { mutableStateOf(vm.prefs.onboarded) }
    val items by vm.items.collectAsState()
    val albums by vm.albums.collectAsState()
    val events by vm.events.collectAsState()
    val signedIn by vm.signedIn.collectAsState()
    val busy by vm.busy.collectAsState()
    val columns by vm.columns.collectAsState()
    val duplicates by vm.duplicates.collectAsState()
    val update by vm.update.collectAsState()
    val updateProgress by vm.updateProgress.collectAsState()
    val saving by vm.saving.collectAsState()
    val copying by com.footagevault.app.work.ImportService.progress.collectAsState()  // a Google Photos import that's copying
    val addFromPhotos = com.footagevault.app.ui.rememberAddFromPhotos(vm)
    var crash by remember { mutableStateOf(CrashLog.last(ctx)) }  // saved when the app last crashed
    LaunchedEffect(Unit) { vm.checkForUpdate() }
    var page by remember { mutableStateOf<Page>(when (startScreen) { "free" -> Page.Filtered(Filter.FREE); "problems" -> Page.Filtered(Filter.PROBLEMS); "uploading" -> Page.Filtered(Filter.UPLOADING); else -> Page.Videos }) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<Pair<List<Item>, Int>?>(null) }
    val selected = remember { mutableStateListOf<Long>() }
    var picker by remember { mutableStateOf<List<Item>?>(null) }
    var deleting by remember { mutableStateOf<List<Item>?>(null) }  // delete dialog
    var viewerRemoved by remember { mutableStateOf(emptySet<Long>()) }  // deleted while the viewer is open
    var sharing by remember { mutableStateOf<List<Item>?>(null) }  // share several: files or one playlist link
    var redating by remember { mutableStateOf<List<Item>?>(null) }  // change date dialog
    var dialog by remember { mutableStateOf<String?>(null) }  // "newAlbum" | "rename" | "deleteAlbum" | "saveEvent"
    val snack = remember { SnackbarHostState() }

    // System prompts: Google consent, and Android's "delete these videos?" confirmation
    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && Auth.tokenFromIntent(ctx, r.data) != null) vm.onSignedIn()
        else vm.say("Sign-in was cancelled")
    }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.onDeleteResult(r.resultCode == Activity.RESULT_OK)
    }
    // Tapping a YouTube video starts it right away in the player window. If the user swipes onto a
    // video that plays from the phone, the gallery viewer takes over at that position.
    var playerList by remember { mutableStateOf<List<Item>>(emptyList()) }
    val playerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val i = r.data?.getIntExtra(YouTubePlayerActivity.EXTRA_INDEX, -1) ?: -1
        if (r.data?.getBooleanExtra(YouTubePlayerActivity.EXTRA_HANDOFF, false) == true && i in playerList.indices) viewer = playerList to i
    }
    fun open(list: List<Item>, index: Int) {
        val item = list.getOrNull(index) ?: return
        if (item.playsInYouTubePlayer()) { playerList = list; playerLauncher.launch(youTubePlayerIntent(ctx, list, index)) }
        else viewer = list to index
    }
    LaunchedEffect(Unit) {
        vm.intents.collect { si ->
            val req = IntentSenderRequest.Builder(si.pi.intentSender).build()
            try { if (si.kind == "auth") authLauncher.launch(req) else deleteLauncher.launch(req) }
            catch (e: Exception) { if (si.kind == "auth") vm.say("Google sign-in couldn't open") else vm.onDeletePromptFailed(e) }
        }
    }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }

    if (!onboarded) { Onboarding(vm) { onboarded = true }; return }
    if (showSettings) { SettingsScreen(vm) { showSettings = false }; return }

    val selecting = selected.isNotEmpty()
    BackHandler(enabled = selecting || page !is Page.Videos) {
        when {
            selecting -> selected.clear()
            page is Page.Album || page is Page.Event || page is Page.Filtered || page is Page.Duplicates -> page = Page.Library
            else -> page = Page.Videos
        }
    }
    val tab = when (page) { Page.Videos -> 0; Page.Map -> 2; else -> 1 }
    fun shownFor(p: Page): List<Item> = when (p) {
        is Page.Album -> albums.firstOrNull { it.playlistId == p.pid }?.ytIds?.toSet().orEmpty().let { ids -> items.filter { it.ytId in ids } }
        is Page.Event -> events.firstOrNull { it.key == p.key }?.items.orEmpty().sortedByDescending { it.recorded }
        is Page.Filtered -> items.filter(p.f::test)
        else -> items
    }
    val shown: List<Item> = shownFor(page)
    fun toggle(it: Item) { if (it.id in selected) selected.remove(it.id) else selected.add(it.id) }
    val selItems = items.filter { it.id in selected }
    val hasInstagram = remember { vm.hasInstagram() }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = { Crossfade(targetState = selecting, animationSpec = tween(180), label = "topbar") { selecting ->
            if (selecting) TopAppBar(
                // Just the number, like Google Photos: five actions plus a long title don't fit a phone's width.
                title = { Text("${selected.size}", maxLines = 1) },
                navigationIcon = { IconButton(onClick = { selected.clear() }) { Icon(Icons.Filled.Close, "Cancel") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                actions = {
                    val allFav = selItems.all { it.favorite }
                    IconButton(onClick = { vm.setFavorite(selected.toList(), !allFav); selected.clear() }) { Icon(Icons.Outlined.FavoriteBorder, "Favourite") }
                    IconButton(onClick = {
                        // Several videos on YouTube: offer one playlist link besides sending the files.
                        if (selItems.size > 1 && selItems.count { it.ytId != null } > 1) sharing = selItems
                        else { vm.share(selItems); selected.clear() }
                    }) { Icon(Icons.Outlined.Share, "Share") }
                    IconButton(onClick = { picker = selItems }) { Icon(Icons.Outlined.LibraryAdd, "Add to album") }
                    IconButton(onClick = { deleting = selItems }) { Icon(Icons.Outlined.Delete, "Delete") }
                    var more by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(more, { more = false }) {
                            if (hasInstagram) DropdownMenuItem(text = { Text("Share to Instagram") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_instagram), null) },
                                onClick = { more = false; vm.shareToInstagram(selItems); selected.clear() })
                            DropdownMenuItem(text = { Text("Download to phone") }, leadingIcon = { Icon(Icons.Outlined.Download, null) },
                                onClick = { more = false; vm.saveToPhone(selItems); selected.clear() })
                            DropdownMenuItem(text = { Text("Change date") }, leadingIcon = { Icon(Icons.Outlined.EditCalendar, null) },
                                onClick = { more = false; redating = selItems })
                            val priv = selItems.count { it.ytId != null && it.privacy == "private" }
                            DropdownMenuItem(text = { Text(if (priv > 0) "Make unlisted ($priv)" else "Make unlisted") }, enabled = priv > 0,
                                leadingIcon = { Icon(Icons.Outlined.Link, null) },
                                onClick = { more = false; vm.makeUnlisted(selItems); selected.clear() })
                        }
                    }
                },
            )
            else TopAppBar(
                title = {
                    when (val p = page) {
                        is Page.Album, is Page.Event, is Page.Filtered, is Page.Duplicates -> Text(when (p) {
                            is Page.Album -> albums.firstOrNull { it.playlistId == p.pid }?.name ?: "Album"
                            is Page.Event -> events.firstOrNull { it.key == p.key }?.name ?: "Event"
                            is Page.Filtered -> p.f.title
                            is Page.Duplicates -> "Duplicates"
                            else -> ""
                        }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        else -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.ic_logo), null, Modifier.size(28.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Footage ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Vault", fontWeight = FontWeight.Medium)
                        }
                    }
                },
                navigationIcon = {
                    if (page is Page.Album || page is Page.Event || page is Page.Filtered || page is Page.Duplicates)
                        IconButton(onClick = { page = Page.Library }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    // Backup status and settings on the three main tabs; a page inside Library keeps the room for its title.
                    if (page is Page.Videos || page is Page.Library || page is Page.Map) {
                        StatusPill(items, signedIn, vm, onSignIn = vm::signIn, onOpen = { page = Page.Filtered(Filter.UPLOADING) })
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Outlined.Settings, "Settings") }
                    } else if (page is Page.Album) {
                        var more by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(more, { more = false }) {
                                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                    onClick = { more = false; dialog = "rename" })
                                DropdownMenuItem(text = { Text("Delete album") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                    onClick = { more = false; dialog = "deleteAlbum" })
                            }
                        }
                    }
                },
            )
        } },
        bottomBar = {
            AnimatedVisibility(visible = !selecting, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) { NavigationBar {
                NavItem(tab == 0, Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary, "Videos") { page = Page.Videos }
                NavItem(tab == 1, Icons.Filled.PhotoLibrary, Icons.Outlined.PhotoLibrary, "Library") { page = Page.Library }
                NavItem(tab == 2, Icons.Filled.Map, Icons.Outlined.Map, "Map") { page = Page.Map }
            } }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            // Moving between screens: the new one fades and settles in, the old one fades out quickly.
            AnimatedContent(targetState = page, label = "page", transitionSpec = {
                (fadeIn(tween(220, delayMillis = 60)) + scaleIn(tween(220, delayMillis = 60), initialScale = 0.98f)) togetherWith fadeOut(tween(90))
            }) { p ->
            val shown = if (p == page) shown else shownFor(p)
            when (p) {
                Page.Library -> LibraryScreen(items, albums, events,
                    onFilter = { page = Page.Filtered(it) }, onAlbum = { page = Page.Album(it) },
                    onEvent = { page = Page.Event(it) }, onNewAlbum = { dialog = "newAlbum" },
                    duplicates = duplicates.size, onDuplicates = { page = Page.Duplicates },
                    copying = copying, onAddFromPhotos = addFromPhotos)
                Page.Duplicates -> DuplicatesScreen(duplicates, vm) { list, i -> open(list, i) }
                Page.Map -> MapScreen(items) { it, list -> open(list, list.indexOf(it)) }
                Page.Filtered(Filter.UPLOADING) -> PullToRefreshBox(isRefreshing = busy, onRefresh = vm::refresh) {
                    UploadsScreen(items, vm) { list, i -> open(list, i) }
                }
                else -> PullToRefreshBox(isRefreshing = busy, onRefresh = vm::refresh) {
                    VideoGrid(
                        shown, selected.toSet(), selecting, columns, vm::setColumns,
                        onOpen = { open(shown, shown.indexOf(it)) }, onToggle = ::toggle,
                        onSelect = { ids -> val now = selected.toSet(); selected.removeAll { it !in ids }; selected.addAll(ids.filter { it !in now }) },
                        onToggleDay = { day -> if (day.all { it.id in selected }) selected.removeAll(day.map { it.id }.toSet()) else day.forEach { if (it.id !in selected) selected.add(it.id) } },
                        header = {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column(Modifier.animateContentSize()) {
                                    crash?.let { report ->
                                        Notice(Icons.Outlined.ErrorOutline, "The app closed unexpectedly", error = true,
                                            text = "Send the crash report so it can be fixed.", action = "Send report") {
                                            CrashLog.share(ctx, report); CrashLog.clear(ctx); crash = null
                                        }
                                    }
                                    update?.let { u ->
                                        val prog = updateProgress
                                        Notice(Icons.Outlined.SystemUpdate, "Update available: ${u.name}",
                                            if (prog != null) "Downloading… ${(prog * 100).toInt()}%" else u.notes.lines().firstOrNull { it.isNotBlank() } ?: "Tap Update to install it.",
                                            if (prog != null) "…" else "Update") { if (prog == null) vm.installUpdate() }
                                    }
                                    saving?.let { s ->
                                        Notice(Icons.Outlined.Download, "Saving to the phone · ${s.done + 1} of ${s.total}",
                                            "${s.name} · ${(s.progress * 100).toInt()}%", "Stop", onAction = vm::stopSaving)
                                    }
                                    if (p is Page.Videos) copying?.let { CopyNotice(it, vm::stopImport) }
                                    if (!signedIn) Notice(Icons.Outlined.CloudOff, "Sign in to start backing up", "Your videos stay on the phone until then.", "Sign in", onAction = vm::signIn)
                                    if (p is Page.Videos || (p is Page.Filtered && p.f == Filter.FREE)) {
                                        val free = vm.freeCandidates()
                                        if (free.isNotEmpty()) Notice(Icons.Outlined.DeleteSweep, "Free up ${BackupWorker.fmtSize(free.sumOf { it.size })}",
                                            com.footagevault.app.data.safelyBackedUp(free), "Free up space") { vm.freeUpSpace() }
                                    }
                                    if (signedIn && (p is Page.Videos || (p is Page.Filtered && p.f == Filter.PROBLEMS))) {
                                        val failed = items.count(Filter.PROBLEMS::test)
                                        if (failed > 0) Notice(Icons.Outlined.ErrorOutline, error = true, title =
                                            if (failed == 1) "1 video didn't back up" else "$failed videos didn't back up",
                                            text = "Usually a network hiccup. Try them all again.", action = "Retry all") { vm.retryAll() }
                                    }
                                    when (p) {
                                        // What's in it on the left, the one main action on the right; rename/delete are in ⋮.
                                        is Page.Album -> PageHead(com.footagevault.app.data.countWords(shown), "Private YouTube playlist") {
                                            Button(onClick = { vm.shareAlbum(p.pid) }) {
                                                Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share")
                                            }
                                        }
                                        is Page.Event -> PageHead(com.footagevault.app.data.countWords(shown), "Clips less than 3 hours apart") {
                                            FilledTonalButton(onClick = { dialog = "saveEvent" }) { Text("Save as album") }
                                        }
                                        else -> {}
                                    }
                                    if (shown.isEmpty()) Text(
                                        when (p) { is Page.Filtered -> p.f.empty; is Page.Album -> "Select videos and tap Add to album."; else -> "No videos yet." },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
                                    )
                                }
                            }
                        },
                    )
                }
            }
            }
        }
    }

    viewer?.let { (list, start) ->
        if (list.isEmpty()) { viewer = null; return@let }
        ViewerScreen(list, start, vm, onClose = { viewer = null; viewerRemoved = emptySet() }, onAddToAlbum = { picker = listOf(it) },
            onDelete = { deleting = listOf(it) }, removed = viewerRemoved)
    }
    sharing?.let { list ->
        val onYt = list.count { it.ytId != null }
        AlertDialog(
            onDismissRequest = { sharing = null },
            title = { Text("Share ${com.footagevault.app.data.countWords(list)}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ShareOption("One playlist link", "A YouTube playlist of the $onYt video${if (onYt == 1) "" else "s"}, in order. Anyone with the link can watch; private ones are made unlisted.") {
                        sharing = null; vm.sharePlaylist(list); selected.clear()
                    }
                    ShareOption("Send the files", "The photos and videos themselves.") { sharing = null; vm.share(list); selected.clear() }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { sharing = null }) { Text("Cancel") } },
        )
    }
    // YouTube kept them private: the bulk edit in YouTube Studio always works.
    val unlistHelp by vm.unlistHelp.collectAsState()
    if (unlistHelp) AlertDialog(
        onDismissRequest = vm::dismissUnlistHelp,
        title = { Text("YouTube kept them private") },
        text = {
            Text("YouTube doesn't let apps that haven't passed its review change this. You can do all of them at once in " +
                "YouTube Studio: Content → tick the box at the top to select all → Edit → Visibility → Unlisted → Update.\n\n" +
                "Then pull down in the app to refresh.")
        },
        confirmButton = {
            TextButton(onClick = {
                vm.dismissUnlistHelp()
                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://studio.youtube.com")))
            }) { Text("Open YouTube Studio") }
        },
        dismissButton = { TextButton(onClick = vm::dismissUnlistHelp) { Text("OK") } },
    )
    // "Download to phone" on videos that only YouTube has.
    val ytOnly by vm.ytOnly.collectAsState()
    ytOnly?.let { y ->
        AlertDialog(
            onDismissRequest = vm::dismissYtOnly,
            title = { Text(if (y.count == 1) "This video is only on YouTube" else "${y.count} videos are only on YouTube") },
            text = {
                Text("YouTube doesn't give videos back to apps, so ${if (y.count == 1) "it" else "they"} can't be downloaded from here. " +
                    "You can download your own videos in YouTube Studio (studio.youtube.com, best on a computer): " +
                    "Content → ⋮ next to the video → Download.\n\n" +
                    "Photos and videos backed up to Telegram are kept as the original files, and those download here.")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissYtOnly()
                    val url = y.ytId?.let { "https://studio.youtube.com/video/$it/edit" } ?: "https://studio.youtube.com"
                    ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                }) { Text("Open YouTube Studio") }
            },
            dismissButton = { TextButton(onClick = vm::dismissYtOnly) { Text("OK") } },
        )
    }
    deleting?.let { list ->
        DeleteDialog(list, vm, onDeleted = { if (viewer != null) viewerRemoved = viewerRemoved + it.map { x -> x.id } }) { deleting = null; selected.clear() }
    }
    redating?.let { list ->
        ChangeDateDialog(list, onDone = { d, t -> vm.setDate(list, d, t); redating = null; selected.clear() }, onDismiss = { redating = null })
    }
    picker?.let { list ->
        AlbumPicker(albums, list,
            onPick = { pid -> vm.addToAlbum(pid, list); picker = null; selected.clear() },
            onNew = { name -> vm.createAlbum(name, list); picker = null; selected.clear() },
            onDismiss = { picker = null })
    }
    // Sharing an album: a private playlist must become unlisted for others to open the link.
    val share by vm.shareCheck.collectAsState()
    share?.let { c ->
        val lines = buildList {
            if (c.playlistPrivate) add("This album is a private playlist. To share it, it becomes unlisted: anyone with the link can see it, but it isn't searchable on YouTube.")
            if (c.privateVideos > 0) add("${c.privateVideos} video${if (c.privateVideos == 1) " in it is" else "s in it are"} private and won't play for others. Make them unlisted in YouTube Studio if you want them seen.")
        }
        ConfirmDialog(if (c.playlistPrivate) "Share \"${c.name}\"?" else "Share album", lines.joinToString("\n\n"),
            if (c.playlistPrivate) "Make unlisted & share" else "Share", onConfirm = vm::confirmShareAlbum, onDismiss = vm::dismissShare)
    }
    when (dialog) {
        "newAlbum" -> NameDialog("New album", confirm = "Create", onDone = { vm.createAlbum(it); dialog = null }) { dialog = null }
        "rename" -> (page as? Page.Album)?.let { p ->
            NameDialog("Rename album", albums.firstOrNull { it.playlistId == p.pid }?.name.orEmpty(), onDone = { vm.renameAlbum(p.pid, it); dialog = null }) { dialog = null }
        }
        "deleteAlbum" -> (page as? Page.Album)?.let { p ->
            ConfirmDialog("Delete album?", "Its YouTube playlist is deleted too. The videos stay.", "Delete",
                onConfirm = { vm.deleteAlbum(p.pid); dialog = null; page = Page.Library }) { dialog = null }
        }
        "saveEvent" -> (page as? Page.Event)?.let { p ->
            val e = events.firstOrNull { it.key == p.key }
            NameDialog("Save as album", e?.name.orEmpty(), onDone = { vm.createAlbum(it, e?.items.orEmpty()); dialog = null }) { dialog = null }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(sel: Boolean, on: ImageVector, off: ImageVector, label: String, onClick: () -> Unit) =
    NavigationBarItem(selected = sel, onClick = onClick, icon = { Icon(if (sel) on else off, null) }, label = { Text(label) })

/** Top of an album or event: a count and a line about it, with its main action beside them. */
@Composable
internal fun PageHead(title: String, sub: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        action()
    }
}

/** A card above the grid: what happened, and the one thing to do about it. Problems are tinted red. */
@Composable
internal fun Notice(icon: ImageVector, title: String, text: String, action: String?, error: Boolean = false, onAction: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = if (error) c.errorContainer.copy(alpha = .55f) else c.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, tint = if (error) c.error else c.primary, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                if (action != null) TextButton(onClick = onAction, modifier = Modifier.offset(x = (-12).dp)) {
                    Text(action, color = if (error) c.error else c.primary)
                } else Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** A Google Photos import that's copying into the app: how far it is, and Stop. */
@Composable
internal fun CopyNotice(p: com.footagevault.app.work.ImportService.Progress, onStop: () -> Unit) = Notice(
    Icons.Outlined.PhotoLibrary, if (p.stopping) "Stopping…" else "Copying from Google Photos",
    if (p.stopping) "Removing what was copied so far." else "${com.footagevault.app.ui.copyLine(p)}. Uploads start when all are copied. You can close the app.",
    if (p.stopping) null else "Stop", onAction = onStop)

/** Backup state, like Google Photos' avatar ring: backed up / N left / waiting for Wi-Fi / paused / problems. */
@Composable
private fun StatusPill(items: List<Item>, signedIn: Boolean, vm: AppViewModel, onSignIn: () -> Unit, onOpen: () -> Unit) {
    val pending = items.count { it.isPending }
    val failed = items.count { it.status == "failed" }
    val ups = items.filter { it.status == "uploading" }
    val up = ups.firstOrNull()
    val (icon, text, action) = when {
        !signedIn -> Triple(Icons.Outlined.CloudOff, "Sign in", onSignIn)
        vm.prefs.userPaused && pending > 0 -> Triple(Icons.Outlined.PauseCircle, "Paused", onOpen)
        System.currentTimeMillis() < vm.prefs.pausedUntil && pending > 0 -> Triple(Icons.Outlined.PauseCircle, "Daily limit", onOpen)
        up != null -> Triple(null, "$pending left", onOpen)
        vm.onlyMovesLater(items) -> Triple(Icons.Outlined.Schedule, "$pending to move", onOpen)
        pending > 0 -> Triple(if (vm.prefs.wifiOnly) Icons.Outlined.Wifi else Icons.Outlined.CloudOff, "$pending waiting", onOpen)
        failed > 0 -> Triple(Icons.Outlined.ErrorOutline, "$failed problem${if (failed == 1) "" else "s"}", onOpen)
        else -> Triple(Icons.Outlined.CloudDone, "Backed up", onOpen)
    }
    Surface(onClick = action, shape = RoundedCornerShape(18.dp), modifier = Modifier.animateContentSize(),
        color = if (up != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon == null) CircularProgressIndicator(progress = { if (up != null) combinedProgress(ups).coerceAtLeast(.05f) else 0f }, modifier = Modifier.size(18.dp), strokeWidth = 2.5.dp)
            else Icon(icon, null, Modifier.size(18.dp), tint = if (text == "Backed up") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ShareOption(title: String, sub: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
