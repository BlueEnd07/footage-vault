package com.footagevault.app.work

import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.footagevault.app.data.Db
import com.footagevault.app.data.Importer
import com.footagevault.app.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Copies photos and videos shared in from Google Photos, in the background, a few at a time. Uploads wait until
 * every one is copied (the copies are "copied", not "queued", while this runs), so downloading from Google Photos
 * and uploading to YouTube don't fight over the connection.
 *
 * Share links are only lent to the screen that received them; passing them here with the read grant keeps
 * them usable while this service runs, so the import screen can be closed.
 */
class ImportService : Service() {

    data class Progress(val done: Int, val total: Int, val bytes: Long, val totalBytes: Long, val stopping: Boolean = false)
    private class Batch(val sources: List<Importer.Source>, val album: String?, val startId: Int)

    companion object {
        private const val PARALLEL = 3
        private val _progress = MutableStateFlow<Progress?>(null)
        /** Copy progress while an import runs, else null. */
        val progress = _progress.asStateFlow()
        val running get() = _progress.value != null
        @Volatile private var instance: ImportService? = null
        /** Stops the import that's running and removes what it copied so far. Nothing of it is backed up. */
        fun stop() { instance?.cancel() }

        fun start(ctx: Context, sources: List<Importer.Source>, album: String?) {
            if (sources.isEmpty()) return
            val clip = ClipData.newRawUri("videos", sources[0].uri)
            for (s in sources.drop(1)) clip.addItem(ClipData.Item(s.uri))
            val i = Intent(ctx, ImportService::class.java)
                .putParcelableArrayListExtra("uris", ArrayList(sources.map { it.uri }))
                .putExtra("names", sources.map { it.name }.toTypedArray())
                .putExtra("sizes", sources.map { it.size }.toLongArray())
                .putExtra("photos", sources.map { it.photo }.toBooleanArray())
                .putExtra("album", album?.trim()?.ifBlank { null })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = clip
            ContextCompat.startForegroundService(ctx, i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val pending = ArrayDeque<Batch>()
    private var looping = false
    private var total = 0; private var done = 0; private var totalBytes = 0L
    private val copied = ConcurrentHashMap<Uri, Long>()
    private var added = 0; private var duplicates = 0; private var failed = 0
    /** Stop was tapped: the batch that's running skips what's left, and its copies are removed. */
    @Volatile private var cancelled = false
    /** The last copies are being handed to the uploader: too late for Stop. */
    private var finishing = false
    /** Something was queued for upload and the uploader hasn't been told yet. */
    private var queuedSome = false

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); instance = this }

    private fun cancel() {
        synchronized(lock) {
            if (!looping || finishing) return
            cancelled = true
            pending.clear()
        }
        publish()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, Notify.ID_IMPORT, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val uris = intent?.let { IntentCompat.getParcelableArrayListExtra(it, "uris", Uri::class.java) }.orEmpty()
        val names = intent?.getStringArrayExtra("names").orEmpty()
        val sizes = intent?.getLongArrayExtra("sizes") ?: LongArray(0)
        if (uris.isEmpty() || names.size != uris.size || sizes.size != uris.size) {
            synchronized(lock) { if (!looping) stopSelf(startId) }
            return START_NOT_STICKY
        }
        // Photo-picker links can be kept; Google Photos share links ride on the grant above.
        for (u in uris) runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val photos = intent?.getBooleanArrayExtra("photos") ?: BooleanArray(uris.size)
        val batch = Batch(uris.indices.map { Importer.Source(uris[it], names[it], sizes[it], photos.getOrElse(it) { false }) },
            intent?.getStringExtra("album"), startId)
        synchronized(lock) {
            pending += batch
            total += batch.sources.size
            totalBytes += batch.sources.sumOf { it.size.coerceAtLeast(0) }
            publish()
            if (!looping) { looping = true; scope.launch { work() } }
        }
        return START_NOT_STICKY
    }

    private suspend fun work() {
        var lastId = 0
        while (true) {
            val b = synchronized(lock) { pending.removeFirstOrNull() }
            if (b == null) { if (finish(lastId)) return else continue }
            lastId = b.startId
            val gate = Semaphore(PARALLEL)
            b.sources.map { src ->
                scope.async {
                    gate.withPermit {
                        if (cancelled) return@withPermit
                        val r = Importer.import(this@ImportService, src, b.album, status = "copied") { bytes ->
                            if (cancelled) throw java.io.IOException("Stopped")  // the half-made copy is deleted
                            copied[src.uri] = bytes; publish()
                        }
                        synchronized(lock) {
                            done++
                            when (r) {
                                Importer.Result.ADDED -> added++
                                Importer.Result.DUPLICATE -> duplicates++
                                Importer.Result.FAILED -> failed++
                            }
                        }
                        publish()
                    }
                }
            }.awaitAll()
            if (cancelled) dropStopped()
        }
    }

    /** After Stop: remove the copies, and start counting again for anything chosen since. */
    private fun dropStopped() {
        Importer.dropCopied(this)
        synchronized(lock) { cancelled = false; resetCounts() }
    }

    /** Counts start over, for the batches still waiting (call with [lock] held). */
    private fun resetCounts() {
        total = pending.sumOf { it.sources.size }; done = 0
        totalBytes = pending.sumOf { b -> b.sources.sumOf { it.size.coerceAtLeast(0) } }
        copied.clear(); added = 0; duplicates = 0; failed = 0
    }

    /**
     * Everything is copied: hand it to the uploader in one go. Returns false if more was chosen in the meantime,
     * which is then copied before the service ends.
     */
    private fun finish(lastId: Int): Boolean {
        val db = Db.get(this)
        val stopped = synchronized(lock) { finishing = true; cancelled }
        if (stopped) Importer.dropCopied(this)
        else for (it in db.items("status='copied'")) db.update(it.id, "status" to "queued")
        var tell = false
        val (summary, more) = synchronized(lock) {
            val s = if (stopped) Triple(0, 0, 0) else Triple(added, duplicates, failed)
            finishing = false; cancelled = false
            resetCounts()
            looping = pending.isNotEmpty()
            if (s.first > 0) queuedSome = true
            if (!looping) { _progress.value = null; tell = queuedSome; queuedSome = false }
            s to looping
        }
        if (summary.first + summary.second + summary.third > 0) Notify.importDone(this, summary.first, summary.second, summary.third)
        if (more) { publish(); return false }
        if (tell) {
            Prefs(this).lastPull = 0L  // check the channel first, so nothing already there goes up twice
            BackupWorker.runNow(this, after = true)
        }
        stopSelf(lastId)  // a newer import that started meanwhile keeps the service going
        return true
    }

    @Volatile private var lastNote = 0L

    private fun publish() {
        val p = synchronized(lock) { Progress(done, total, copied.values.sum(), totalBytes, cancelled) }
        _progress.value = p
        val now = System.currentTimeMillis()
        if (now - lastNote < 700 && p.done < p.total) return  // the system drops faster updates anyway
        lastNote = now
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { NotificationManagerCompat.from(this).notify(Notify.ID_IMPORT, notification(p)) }
    }

    private fun notification(p: Progress? = _progress.value) = Notify.progress(this, "Copying from Google Photos",
        if (p == null || p.total == 0) "Starting…" else if (p.stopping) "Stopping…"
        else "${p.done} of ${p.total} · ${BackupWorker.fmtSize(p.bytes)} of ${BackupWorker.fmtSize(p.totalBytes)}. Uploads start when all are copied.",
        if (p == null || p.totalBytes <= 0) 0 else (p.bytes * 100 / p.totalBytes).toInt().coerceIn(1, 100), screen = "uploading")

    override fun onDestroy() {
        if (instance === this) instance = null
        scope.cancel()
        _progress.value = null
        super.onDestroy()
    }
}
