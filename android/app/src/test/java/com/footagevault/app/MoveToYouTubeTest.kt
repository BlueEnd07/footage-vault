package com.footagevault.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.footagevault.app.data.Db
import com.footagevault.app.data.Db.Companion.cv
import com.footagevault.app.data.Prefs
import com.footagevault.app.data.Router
import com.footagevault.app.ui.AppViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** "Move to YouTube" for videos that were backed up to Telegram: what it queues, and what "Stop moving" puts back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MoveToYouTubeTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private lateinit var db: Db
    private lateinit var prefs: Prefs

    @Before fun fresh() {
        Db::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = Db.get(ctx)
        prefs = Prefs(ctx).apply { signedIn = true; tgChatId = -100123L; tgShortMinutes = 3; lastPull = 5L }
    }

    private fun add(name: String, vararg pairs: Pair<String, Any?>): Long = db.insert(cv(
        "name" to name, "size" to 40_000_000L, "duration_ms" to 60_000L, "recorded" to 1_700_000_000_000L,
        "status" to "backed_up", "kind" to "video", "store" to "telegram", "on_phone" to false, *pairs))

    /** The view model works on a background thread: wait until [done] holds. */
    private fun waitFor(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done()) { check(System.currentTimeMillis() < until) { "timed out" }; Thread.sleep(20) }
    }

    @Test fun `move queues Telegram videos for YouTube and leaves photos and YouTube videos alone`() {
        val gone = add("short.mp4", "tg_msg" to 11L)                                  // only in the channel
        val here = add("here.mp4", "tg_msg" to 12L, "on_phone" to true, "uri" to "content://media/external/video/media/7", "media_id" to 7L)
        val photo = add("pic.jpg", "tg_msg" to 13L, "kind" to "photo", "duration_ms" to 0L)
        val onYt = add("long.mp4", "store" to "youtube", "yt_id" to "abc")
        val waiting = add("new.mp4", "status" to "queued", "on_phone" to true, "uri" to "content://media/external/video/media/8", "media_id" to 8L)

        AppViewModel(ctx).moveTelegramToYouTube(deleteFromTelegram = false)
        waitFor { db.item(gone)!!.store == "youtube" && db.item(here)!!.store == "youtube" }

        for (id in listOf(gone, here)) db.item(id)!!.let {
            assertEquals("queued", it.status); assertTrue(it.isMoving); assertEquals(0f, it.progress)
            assertTrue("the Telegram post stays until YouTube has the video", it.tgMsg != null)
        }
        assertEquals("telegram", db.item(photo)!!.store); assertEquals("backed_up", db.item(photo)!!.status)
        assertEquals("backed_up", db.item(onYt)!!.status)
        assertEquals("a short video that hadn't gone to Telegram yet goes to YouTube", "youtube", db.item(waiting)!!.store)
        assertEquals(0, prefs.tgShortMinutes)   // new videos: YouTube
        assertEquals(0L, prefs.lastPull)        // the channel is checked before anything uploads
        assertFalse(prefs.tgMoveDelete)
    }

    @Test fun `changing the Telegram setting later doesn't send a moving video back to Telegram`() {
        val id = add("here.mp4", "tg_msg" to 12L, "on_phone" to true, "uri" to "content://x", "store" to "youtube", "status" to "queued")
        Router.reroute(db, prefs)  // 3 minutes: a 1-minute video would be routed to Telegram
        assertEquals("youtube", db.item(id)!!.store)
    }

    @Test fun `stop puts waiting videos back on Telegram and removes fetched copies`() {
        val copy = File(ctx.filesDir, "imports").apply { mkdirs() }.resolve("tg1_a.mp4").apply { writeText("x") }
        val waiting = add("a.mp4", "tg_msg" to 11L, "store" to "youtube", "status" to "queued")
        val fetched = add("b.mp4", "tg_msg" to 12L, "store" to "youtube", "status" to "queued", "on_phone" to true,
            "uri" to android.net.Uri.fromFile(copy).toString())
        val uploading = add("c.mp4", "tg_msg" to 13L, "store" to "youtube", "status" to "uploading", "on_phone" to true, "uri" to "content://y")
        val moved = add("d.mp4", "tg_msg" to 14L, "store" to "youtube", "yt_id" to "done")

        AppViewModel(ctx).stopTelegramMove()
        waitFor { db.item(waiting)!!.store == "telegram" && db.item(fetched)!!.store == "telegram" }

        for (id in listOf(waiting, fetched)) db.item(id)!!.let { assertEquals("backed_up", it.status); assertTrue(it.isTelegramOnlyVideo) }
        db.item(fetched)!!.let { assertFalse(it.onPhone); assertNull(it.uri) }
        assertFalse("the copy fetched for the upload is deleted", copy.exists())
        assertEquals("one that's uploading finishes", "uploading", db.item(uploading)!!.status)
        assertEquals("youtube", db.item(moved)!!.store)
    }

    @Test fun `updateIf only changes a row that still matches`() {
        val id = add("a.mp4", "tg_msg" to 11L)
        assertFalse(db.updateIf(id, "status='queued'", "status" to "uploading"))
        assertEquals("backed_up", db.item(id)!!.status)
        assertTrue(db.updateIf(id, "status='backed_up' AND store='telegram'", "status" to "queued"))
        assertEquals("queued", db.item(id)!!.status)
    }
}
