package com.footagevault.app.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.footagevault.app.data.Db
import com.footagevault.app.data.Importer
import com.footagevault.app.data.Item
import com.footagevault.app.data.MediaScanner
import com.footagevault.app.data.MovePlan
import com.footagevault.app.data.Prefs
import com.footagevault.app.net.ApiException
import com.footagevault.app.net.Auth
import com.footagevault.app.net.Telegram
import com.footagevault.app.net.TelegramException
import com.footagevault.app.net.YouTube
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject

/** Scans the gallery, uploads queued videos to YouTube, and keeps the library in sync. */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val db = Db.get(ctx)
    private val prefs = Prefs(ctx)
    private var problem: String? = null

    /** A side step (favourites, dates, albums) that fails must not stop the uploads. */
    private suspend fun step(block: suspend () -> Unit) {
        try { block() } catch (e: ApiException) {
            if (e.isQuota || e.isAuth) throw e
            problem = e.message
        }
    }

    override suspend fun doWork(): Result {
        if (!ImportService.running) Importer.recover(applicationContext)
        Importer.cleanBackedUp(applicationContext)
        runCatching { MediaScanner.scan(applicationContext) }
        runCatching { MediaScanner.fillLocations(applicationContext) }
        // Photos and short videos: Telegram, independent of YouTube (and of its daily limit).
        try { telegramUploads() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            if (!isStopped) problem = "Telegram: ${e.message ?: e.javaClass.simpleName}"
        }
        Importer.cleanBackedUp(applicationContext)  // Telegram-only setups never reach the YouTube part below
        if (!prefs.signedIn) { prefs.lastError = problem; return Result.success() }
        val token = Auth.silentToken(applicationContext)
        if (token == null) {
            prefs.lastError = "Google sign-in has expired. Open Settings, tap Sign out, then Sign in again."
            Notify.signInNeeded(applicationContext)
            return Result.success()
        }
        var current: String = token
        val yt = YouTube { current }
        val sync = Sync(applicationContext, yt)
        try {
            // Know what's on the channel before uploading, so nothing goes up twice.
            if (System.currentTimeMillis() - prefs.lastPull > 30 * 60_000L || db.items("status='queued'").isNotEmpty() && prefs.lastPull == 0L)
                sync.pull()
            step { sync.pushFavourites() }
            step { sync.pushDates() }
            step { sync.checkProcessing() }
            // Videos moving from Telegram are fetched back a few at a time, uploaded, then the next few.
            do {
                val waiting = movesWaiting()
                fetchMoves()
                uploadQueued(sync, yt) { current = Auth.silentToken(applicationContext) ?: current }
            } while (!isStopped && movesWaiting() in 1 until waiting)
            step { sync.checkProcessing() }
            step { sync.pushPendingAlbums() }
            step { dropTelegramCopies(sync) }
            prefs.lastError = problem
        } catch (e: ApiException) {
            if (e.isQuota) prefs.pausedUntil = nextQuotaReset()
            else if (e.isAuth) Notify.signInNeeded(applicationContext)
            prefs.lastError = if (e.isQuota) null else e.message
        } catch (e: Exception) {
            if (!isStopped) prefs.lastError = describe(e)  // stopped by Android: not a problem
            return Result.retry()
        } finally {
            Importer.cleanBackedUp(applicationContext)  // also after a quota stop or an error
        }
        announce()
        return Result.success()
    }

    private suspend fun uploadQueued(sync: Sync, yt: YouTube, refreshToken: suspend () -> Unit) {
        if (prefs.userPaused || System.currentTimeMillis() < prefs.pausedUntil) return
        if (ImportService.running) return  // copying from Google Photos first; uploads start when it's done
        // The periodic run and a "now" run can overlap: only one uploads, so no video goes up twice.
        if (!uploading.tryLock()) return
        try { uploadLoop(sync, yt, refreshToken) } finally { uploading.unlock() }
    }

    /**
     * Uploads [PARALLEL_UPLOADS] videos side by side. YouTube takes each upload at only about 35 Mbit/s, so on a
     * fast connection one at a time leaves most of it unused.
     */
    private suspend fun uploadLoop(sync: Sync, yt: YouTube, refreshToken: suspend () -> Unit) = coroutineScope {
        val lock = Any()
        val busy = mutableSetOf<Long>()          // being uploaded by a lane right now
        val skip = mutableSetOf<Long>()          // failed in this run: tried again on the next run, not straight away
        val live = ConcurrentHashMap<Long, Pair<String, LongArray>>()  // id -> name, [sent, size]
        var quota = false
        var shown = false
        var title = "Backing up"
        var lastShown = -1  // percent and number of videos last shown
        // Left over from a run that was cut off. Nothing else is uploading now, and a move may have to wait for the night.
        for (m in db.items("$MOVING AND status='uploading'")) db.update(m.id, "status" to "queued")

        fun showProgress() {
            if (!shown) return
            val all = live.values.toList()
            if (all.isEmpty()) return
            val sent = all.sumOf { it.second[0] }
            val size = all.sumOf { it.second[1] }.coerceAtLeast(1)
            val pct = (sent * 100 / size).toInt().coerceIn(0, 100)
            val text = if (all.size == 1) "${all[0].first} -  $pct%" else "${all.size} videos at once -  $pct%"
            val key = pct * 100 + all.size  // only when the numbers shown change
            synchronized(lock) { if (key == lastShown) return; lastShown = key }
            setForegroundAsync(foreground(title, text, pct))
        }

        suspend fun lane() {
            while (!isStopped && !quota && !prefs.userPaused) {
                val (it, slot) = synchronized(lock) {
                    takeNext(db, prefs) { c -> c.id in busy || c.id in skip }?.also { (c, _) ->
                        busy += c.id
                        title = "Backing up · ${db.items("status IN ('queued','uploading') AND on_phone=1 AND $YOUTUBE").size} left"
                    }
                } ?: return
                var move = slot  // one of the day's moves, given back if the upload doesn't get started
                if (!shown) shown = tryForeground(title, it.name)
                var stage = "Starting"  // what the lane was doing, for the error shown on the Uploading screen
                fun finished(result: JSONObject) {
                    val vid = result.getString("id")
                    val privacy = result.optJSONObject("status")?.optString("privacyStatus")
                    if (prefs.privacy == "unlisted" && privacy == "private") prefs.forcedPrivate = true
                    val clash = db.linkYt(it.id, vid, "status" to "processing", "upload_url" to null, "progress" to 1f,
                        "privacy" to privacy, "error" to null)
                    if (clash != null) db.update(it.id, "status" to "failed", "upload_url" to null, "attempts" to 3,
                        "error" to "Uploaded, but \"${clash.name}\" on this phone is already linked to the same YouTube " +
                            "video ($vid). It's backed up; delete the extra copy in Library → Duplicates.")
                }
                try {
                    stage = "Refreshing Google sign-in"
                    refreshToken()
                    var session = it.uploadUrl
                    var start = 0L
                    var done: JSONObject? = null
                    if (session != null) {
                        stage = "Checking the earlier upload"
                        when (val state = yt.probeUpload(session, it.size)) {
                            is YouTube.UploadState.Resume -> start = state.offset
                            is YouTube.UploadState.Complete -> done = state.video
                            YouTube.UploadState.Expired -> {
                                session = null
                                db.update(it.id, "upload_url" to null)
                            }
                        }
                    }
                    if (done == null) {
                        if (session == null) {
                            if (it.isMoving && move == null) {  // its earlier session expired, so it starts (and counts) again
                                move = MovePlan.take(prefs)
                                if (move == null) { db.update(it.id, "status" to "queued", "progress" to 0f); continue }
                            }
                            stage = "Starting the upload"
                            session = yt.startUpload(sync.uploadMeta(it), it.size)
                            move = null  // started: it counts
                            db.update(it.id, "upload_url" to session)
                        }
                        val progress = longArrayOf(start, it.size)
                        live[it.id] = it.name to progress
                        UploadLive.start(it.id, it.size, start)
                        var lastItemPct = -1
                        stage = "Sending the video"
                        done = yt.uploadFrom(session, applicationContext.contentResolver, Uri.parse(it.uri), it.size, start) { sent ->
                            progress[0] = sent
                            UploadLive.progress(it.id, sent)
                            if (prefs.userPaused) throw PausedException()  // the session stays; it continues from here
                            val pct = (sent * 100 / it.size).toInt()
                            if (pct != lastItemPct) {
                                lastItemPct = pct
                                db.update(it.id, "progress" to sent.toFloat() / it.size)
                                showProgress()
                            }
                        }
                    }
                    stage = "Saving the finished upload"
                    finished(done)
                    UploadLive.finished(it.size - start)
                } catch (e: PausedException) {
                    db.update(it.id, "status" to "queued", "error" to null)
                    return
                } catch (e: ApiException) {
                    if (e.isQuota) {
                        db.update(it.id, "status" to "queued")
                        prefs.pausedUntil = nextQuotaReset()
                        quota = true  // the other lanes stop after the video they're on
                        return
                    }
                    if (e.code == 404 || e.code == 410) db.update(it.id, "upload_url" to null)  // session expired: start over
                    fail(it.id, it.attempts, "$stage: ${e.message}")
                    synchronized(lock) { skip += it.id }
                } catch (e: java.io.FileNotFoundException) {
                    // A video moving from Telegram still has its original there: it's fetched again on the next run.
                    if (it.tgMsg != null) db.update(it.id, "status" to "queued", "on_phone" to false, "media_id" to null, "uri" to null,
                        "attempts" to it.attempts + 1, "error" to "$stage: the phone copy is gone; getting it from Telegram again")
                    else db.update(it.id, "status" to "failed", "error" to "$stage: the file is no longer on the phone")
                } catch (e: CancellationException) {
                    // Stopped by Android, or another lane lost the network: keep the session, resume next time.
                    db.update(it.id, "status" to "queued", "error" to null)
                    throw e
                } catch (e: java.io.IOException) {
                    // Network dropped: keep the session, resume next time.
                    db.update(it.id, "status" to "queued", "error" to if (isStopped) null else "$stage: network problem · ${describe(e)}")
                    throw e
                } catch (e: Exception) {
                    // A bug or a database problem with this one video: count it as a try and let the other videos go on.
                    fail(it.id, it.attempts, "$stage: ${describe(e)}")
                    synchronized(lock) { skip += it.id }
                } finally {
                    move?.let { day -> MovePlan.giveBack(prefs, day) }
                    live.remove(it.id)
                    UploadLive.end(it.id)
                    synchronized(lock) { busy -= it.id }
                }
            }
        }

        repeat(PARALLEL_UPLOADS) { launch { lane() } }
    }

    private suspend fun telegramUploads() {
        if (prefs.userPaused || ImportService.running) return
        if (db.items("status IN ('queued','uploading') AND on_phone=1 AND attempts < 3 AND store='telegram'").isEmpty()) return
        if (!Telegram.ready(applicationContext)) {
            problem = "Photos and short videos are waiting for sign-in. Open Settings → Telegram."
            return
        }
        if (!tgUploading.tryLock()) return
        try { telegramLoop() } finally { tgUploading.unlock() }
    }

    private suspend fun telegramLoop() {
        while (!isStopped && !prefs.userPaused) {
            val it = db.items("status IN ('queued','uploading') AND on_phone=1 AND attempts < 3 AND store='telegram'", order = "recorded ASC")
                .firstOrNull() ?: return
            val left = db.items("status IN ('queued','uploading') AND on_phone=1 AND store='telegram'").size
            val title = "Backing up · $left left"
            val shown = tryForeground(title, it.name)
            db.update(it.id, "status" to "uploading", "error" to null, "progress" to 0f)
            UploadLive.start(it.id, it.size, 0)
            try {
                var lastPct = -1
                val sent = Telegram.upload(applicationContext, it) { bytes ->
                    UploadLive.progress(it.id, bytes)
                    val pct = if (it.size > 0) (bytes * 100 / it.size).toInt().coerceIn(0, 100) else 0
                    if (pct != lastPct) {
                        lastPct = pct
                        db.update(it.id, "progress" to pct / 100f)
                        if (shown) setForegroundAsync(foreground(title, "${it.name} · $pct%", pct))
                    }
                }
                db.update(it.id, "status" to "backed_up", "tg_msg" to sent.messageId, "thumb" to sent.thumb, "progress" to 1f)
                UploadLive.finished(it.size)
            } catch (e: TelegramException) {
                if (e.isFlood) {  // Telegram asks to slow down: try again on the next run
                    db.update(it.id, "status" to "queued")
                    problem = "Telegram asked to slow down. It continues by itself shortly."
                    return
                }
                fail(it.id, it.attempts, "Telegram: ${e.message}")
            } catch (e: java.io.FileNotFoundException) {
                db.update(it.id, "status" to "failed", "error" to "The file is no longer on the phone")
            } catch (e: Exception) {
                db.update(it.id, "status" to "queued", "error" to if (isStopped) null else (e.message ?: "Network problem"))
                throw e
            } finally {
                UploadLive.end(it.id)
            }
        }
    }

    private fun movesWaiting() = db.items(MOVE_WAITING).size

    /**
     * "Move to YouTube" for Telegram videos that are no longer on the phone: fetches a few originals back into the app's
     * own storage (like a Google Photos import), where the YouTube lanes pick them up. Each copy is deleted once
     * YouTube has the video (Importer.cleanBackedUp), so only a few take up space at a time. Nothing is fetched that
     * can't go up yet (the number of moves a day, and only at night: [MovePlan]).
     */
    private suspend fun fetchMoves() {
        if (prefs.userPaused || System.currentTimeMillis() < prefs.pausedUntil || ImportService.running) return
        if (movesWaiting() == 0 || MovePlan.left(prefs) == 0 || !fetching.tryLock()) return
        try {
            if (!Telegram.ready(applicationContext)) {
                problem = "Videos moving to YouTube are waiting for Telegram. Open Settings → Telegram."
                return
            }
            while (!isStopped && !prefs.userPaused) {
                val ahead = db.items("$MOVING AND on_phone=1 AND uri LIKE 'file:%' AND status IN ('queued','uploading') AND attempts < 3")
                if (ahead.size >= PARALLEL_UPLOADS || ahead.sumOf { it.size } >= FETCH_AHEAD_BYTES) return
                val ready = db.items("$MOVING AND on_phone=1 AND status='queued' AND upload_url IS NULL AND attempts < 3").size
                if (ready >= MovePlan.left(prefs)) return  // enough on the phone for the moves that are left today
                val it = db.items(MOVE_WAITING, order = "recorded ASC").firstOrNull() ?: return
                if (applicationContext.filesDir.usableSpace < it.size + 300_000_000L) {
                    problem = "Not enough free space on the phone to move ${it.name} from Telegram (${fmtSize(it.size)})."
                    return
                }
                val title = "Moving to YouTube · ${db.items("$MOVING AND status IN ('queued','uploading')").size} left"
                val shown = tryForeground(title, "Getting ${it.name} from Telegram")
                UploadLive.fetch(it.id, 0f)
                try {
                    var lastPct = -1
                    val path = Telegram.download(applicationContext, it) { done ->
                        UploadLive.fetch(it.id, done)
                        val pct = (done * 100).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            if (shown) setForegroundAsync(foreground(title, "Getting ${it.name} from Telegram · $pct%", pct))
                        }
                    }
                    val src = java.io.File(path)
                    val copy = java.io.File(Importer.dir(applicationContext), "tg${it.id}_${it.name.replace(Regex("""[\\/:*?"<>|]"""), "_")}")
                    if (!src.renameTo(copy)) src.copyTo(copy, overwrite = true)
                    Telegram.dropCopy(it.id)
                    // Only if it's still waiting to move ("Stop moving" may have sent it back to Telegram meanwhile).
                    val linked = db.updateIf(it.id, MOVE_WAITING, "uri" to Uri.fromFile(copy).toString(), "on_phone" to true,
                        "size" to copy.length(), "error" to null)
                    if (!linked) copy.delete()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TelegramException) {
                    when {
                        e.isFlood -> { problem = "Telegram asked to slow down. The move continues by itself shortly."; return }
                        e.code == 401 -> { problem = "Videos moving to YouTube are waiting for Telegram. Open Settings → Telegram."; return }
                        e.code == 404 -> db.update(it.id, "status" to "failed", "attempts" to 3,
                            "error" to "Its Telegram post is gone, so it can't be moved to YouTube")
                        else -> fail(it.id, it.attempts, "Getting it from Telegram: ${e.message}")
                    }
                } catch (e: Exception) {
                    if (!isStopped) problem = "Getting ${it.name} from Telegram: ${describe(e)}"
                    return
                } finally {
                    UploadLive.fetch(it.id, null)
                }
            }
        } finally {
            fetching.unlock()
        }
    }

    /**
     * After "Move to YouTube" with "delete from Telegram" chosen: each moved video's Telegram post is deleted, but only
     * once YouTube has finished processing the video and reports the same length.
     */
    private suspend fun dropTelegramCopies(sync: Sync) {
        if (!prefs.tgMoveDelete) return
        val moved = db.items("kind='video' AND store='youtube' AND tg_msg IS NOT NULL AND yt_id IS NOT NULL AND status='backed_up'")
        if (moved.isEmpty() || !Telegram.ready(applicationContext)) return
        for (it in sync.verifySafe(moved)) {
            if (isStopped) return
            try {
                Telegram.delete(applicationContext, it.tgMsg!!)
                db.update(it.id, "tg_msg" to null)
            } catch (e: TelegramException) {
                if (e.isFlood) return  // carries on at the next run
                problem = "Telegram: ${e.message}"
            }
        }
    }

    /**
     * Shows the "Backing up" notification so a long upload may keep going. Android refuses that while the app is in
     * the background (Android 12+); then the upload runs anyway, as a normal background job. If Android stops the job
     * after its time is up, the upload resumes where it left off next time.
     */
    private suspend fun tryForeground(title: String, text: String): Boolean = try {
        setForeground(foreground(title, text, 0)); true
    } catch (_: IllegalStateException) { false }

    /** "SQLiteConstraintException: UNIQUE constraint failed…" — the kind of error as well as its text. */
    private fun describe(e: Throwable): String {
        val text = e.message?.takeIf { it.isNotBlank() } ?: e.cause?.message
        return listOfNotNull(e.javaClass.simpleName, text).joinToString(": ").take(300)
    }

    private fun fail(id: Long, attempts: Int, msg: String?) {
        val n = attempts + 1
        db.update(id, "status" to if (n >= 3) "failed" else "queued", "attempts" to n, "error" to (msg ?: "Upload failed"))
        if (n >= 3) Notify.problem(applicationContext, db.items("status='failed'").size)
    }

    /** "Safe to delete" notification for newly backed-up phone videos. */
    private fun announce() {
        val safe = db.items("status='backed_up' AND on_phone=1")
        if (safe.size > prefs.announcedSafe) {
            val bytes = safe.sumOf { it.size }
            Notify.safeToDelete(applicationContext, com.footagevault.app.data.safelyBackedUp(safe), fmtSize(bytes))
        }
        prefs.announcedSafe = safe.size
    }

    private fun foreground(title: String, text: String, pct: Int) = ForegroundInfo(
        Notify.ID_PROGRESS, Notify.progress(applicationContext, title, text, pct), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    companion object {
        private const val PERIODIC = "backup-periodic"
        private const val NOW = "backup-now"
        private val uploading = Mutex()
        /** YouTube uploads at once (each one is held to about 35 Mbit/s by YouTube). */
        private const val PARALLEL_UPLOADS = 3
        private val tgUploading = Mutex()
        /** Rows that go to YouTube (older rows have no store yet). */
        private const val YOUTUBE = "(store IS NULL OR store='youtube')"
        /** Phone files ready for a YouTube lane. */
        private const val WAITING = "status IN ('queued','uploading') AND on_phone=1 AND $YOUTUBE"
        /** Telegram videos on their way to YouTube ("Move to YouTube"). */
        private const val MOVING = "kind='video' AND store='youtube' AND tg_msg IS NOT NULL AND yt_id IS NULL"
        /** ...that are no longer on the phone, so their original has to be fetched from Telegram first. */
        private const val MOVE_WAITING = "$MOVING AND on_phone=0 AND status='queued' AND attempts < 3"
        private val fetching = Mutex()
        /** Originals fetched ahead of the YouTube lanes: up to this much, or one per lane. */
        private const val FETCH_AHEAD_BYTES = 1_500_000_000L

        /**
         * The next video for a YouTube lane, marked as uploading: new footage first, then videos that are already safe
         * on Telegram (moving to YouTube) while [MovePlan] allows. The second value is the move it took, if any.
         */
        internal fun takeNext(db: Db, prefs: Prefs, not: (Item) -> Boolean): Pair<Item, String?>? {
            for (c in db.items("$WAITING AND attempts < 3", order = "tg_msg IS NOT NULL, recorded ASC")) {
                if (not(c)) continue
                val move = if (c.needsMoveSlot) MovePlan.take(prefs) ?: continue else null
                // Taken only if it's still waiting: "Stop moving" may have sent it back to Telegram meanwhile.
                if (db.updateIf(c.id, WAITING, "status" to "uploading", "error" to null)) return c to move
                move?.let { MovePlan.giveBack(prefs, it) }
            }
            return null
        }

        private fun constraints(prefs: Prefs) = Constraints.Builder()
            .setRequiredNetworkType(if (prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(prefs.chargingOnly)
            .build()

        /** Every 15 minutes (Android's minimum), under the chosen Wi-Fi / charging rules. */
        fun schedule(ctx: Context, replace: Boolean = false) {
            val req = PeriodicWorkRequestBuilder<BackupWorker>(15, TimeUnit.MINUTES).setConstraints(constraints(Prefs(ctx)))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC,
                if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /**
         * Runs a backup now. A run that's waiting (for Wi-Fi, or to retry after an error, which can grow to hours)
         * is replaced by a fresh one; a run that's going is left alone ([after] = run once more when it ends).
         */
        fun runNow(ctx: Context, after: Boolean = false) {
            val wm = WorkManager.getInstance(ctx)
            val req = OneTimeWorkRequestBuilder<BackupWorker>().setConstraints(constraints(Prefs(ctx)))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES).build()
            val infos = wm.getWorkInfosForUniqueWork(NOW)
            infos.addListener({
                val running = runCatching { infos.get() }.getOrNull().orEmpty().any { it.state == WorkInfo.State.RUNNING }
                val policy = when {
                    !running -> ExistingWorkPolicy.REPLACE
                    after -> ExistingWorkPolicy.APPEND_OR_REPLACE
                    else -> ExistingWorkPolicy.KEEP
                }
                wm.enqueueUniqueWork(NOW, policy, req)
            }, Runnable::run)
        }

        /** YouTube's daily quota resets at midnight Pacific time. */
        fun nextQuotaReset(): Long = ZonedDateTime.now(ZoneId.of("America/Los_Angeles")).plusDays(1)
            .withHour(0).withMinute(5).withSecond(0).toInstant().toEpochMilli()

        fun fmtSize(b: Long) = if (b > 1_000_000_000) "%.1f GB".format(b / 1e9) else "%d MB".format(b / 1_000_000)
    }
}
