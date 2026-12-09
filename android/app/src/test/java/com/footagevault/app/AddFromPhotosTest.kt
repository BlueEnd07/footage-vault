package com.footagevault.app

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.footagevault.app.data.Db
import com.footagevault.app.data.Db.Companion.cv
import com.footagevault.app.data.Importer
import com.footagevault.app.data.Prefs
import com.footagevault.app.work.ImportService
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * "Add from Google Photos": the way in (Library), the one confirm step, the copy progress with Stop, and what Stop
 * does to an import that's half copied. Screenshots go to app/build/ui-shots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
class AddFromPhotosTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val out = File("build/ui-shots").apply { mkdirs() }

    /** Stands in for Google Photos: a name, a size and a type for each shared link. */
    class FakePhotos : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>(uri.lastPathSegment!!, uri.getQueryParameter("size")!!.toLong()))
            }
        override fun getType(uri: Uri) = if (uri.lastPathSegment!!.endsWith(".jpg")) "image/jpeg" else "video/mp4"
        override fun insert(uri: Uri, v: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }
    private fun link(name: String, size: Long) = Uri.parse("content://fv.test/$name?size=$size")

    @Suppress("UNCHECKED_CAST")
    private fun copying(p: ImportService.Progress?) {
        (ImportService::class.java.getDeclaredField("_progress").apply { isAccessible = true }.get(null) as MutableStateFlow<ImportService.Progress?>).value = p
    }

    @org.junit.Before fun fresh() {
        Db::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        Robolectric.setupContentProvider(FakePhotos::class.java, "fv.test")
    }

    @org.junit.After fun reset() = copying(null)

    private fun settle() { repeat(30) { Thread.sleep(40); rule.waitForIdle() } }

    private fun <A : Activity> shot(scenario: ActivityScenario<A>, name: String) {
        settle()
        var b: Bitmap? = null
        scenario.onActivity { a -> val v = a.window.decorView; b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } }
        File(out, "$name.png").outputStream().use { b!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitFor(what: String, ms: Long = 10_000, done: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!done()) { assertTrue("timed out waiting for $what", System.currentTimeMillis() < until); Thread.sleep(20) }
    }

    @Test fun libraryCardIntroAndProgress() {
        Prefs(ctx).apply { onboarded = true; signedIn = true; channelTitle = "Lokesh's Footage"; theme = "light" }
        val db = Db.get(ctx)
        val now = System.currentTimeMillis()
        for (n in 1..6) db.insert(cv("name" to "VID_$n.mp4", "size" to 80_000_000L, "duration_ms" to 30_000L, "recorded" to now - n * 3_600_000L,
            "status" to "backed_up", "on_phone" to false, "kind" to "video", "store" to "youtube", "yt_id" to "yt$n", "privacy" to "private"))

        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            settle()
            rule.onNodeWithText("Library").performClick()
            rule.onNodeWithText("Add from Google Photos").assertExists()
            rule.onNodeWithText("Choose photos and videos to back up").assertExists()
            shot(sc, "photos-1-library")

            // The first tap explains what comes next; Cancel leaves it to be shown again.
            rule.onNodeWithText("Add from Google Photos").performClick()
            rule.onNode(hasText("Your phone's photo picker opens next", substring = true)).assertExists()
            rule.onNode(hasText("Cloud media app", substring = true)).assertExists()
            rule.onNodeWithText("Choose").assertExists()
            rule.onNodeWithText("Cancel").performClick()
            assertFalse(Prefs(ctx).photosIntroSeen)

            // An import that's copying: the card and the Videos tab say how far it is.
            copying(ImportService.Progress(3, 12, 1_200_000_000L, 3_400_000_000L))
            settle()
            rule.onNodeWithText("Copying from Google Photos").assertExists()
            rule.onNodeWithText("3 of 12 · 1.2 GB of 3.4 GB").assertExists()
            shot(sc, "photos-4-library-copying")
            rule.onNodeWithText("Videos").performClick()
            rule.onNode(hasText("Uploads start when all are copied", substring = true)).assertExists()
            rule.onNodeWithText("Stop").assertExists()
            shot(sc, "photos-5-videos-copying")
        }
    }

    @Test fun confirmStep() {
        Prefs(ctx).apply { onboarded = true; signedIn = true; theme = "light"; tgChatId = -100123L }
        val uris = listOf(link("VID_20260712_101500.mp4", 1_450_000_000L), link("VID_20260712_113020.mp4", 820_000_000L),
            link("IMG_20260712_120000.jpg", 4_200_000L), link("funny.gif", 900_000L))
        ActivityScenario.launch<ImportActivity>(ImportActivity.intent(ctx, uris)).use { sc ->
            waitFor("the shared list") { settle(); rule.onAllNodes(hasText("Back up", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Back up 1 photo and 2 videos?").assertExists()
            rule.onNodeWithText("1 GIF or other file left out.").assertExists()
            rule.onNodeWithText("Album name").assertDoesNotExist()
            shot(sc, "photos-2-confirm")
            rule.onNodeWithText("Add to an album").performClick()
            rule.onNodeWithText("Album name").assertExists()
            shot(sc, "photos-3-confirm-album")
        }
    }

    /** Gives a little, then waits to be let go: a video that's still downloading from Google Photos. */
    private class Slow(val started: CountDownLatch, val go: CountDownLatch) : InputStream() {
        private var chunks = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            chunks++
            if (chunks == 2) { started.countDown(); go.await(20, TimeUnit.SECONDS) }
            if (chunks > 4) return -1
            b.fill(7, off, off + 1000); return 1000
        }
    }

    /** Runs the import service on what [ImportService.start] would hand it. */
    private fun startImport(sources: List<Importer.Source>, album: String? = null): ImportService {
        ImportService.start(ctx, sources, album)
        val intent = shadowOf(ctx).nextStartedService
        assertNotNull(intent)
        return Robolectric.buildService(ImportService::class.java, intent).create().startCommand(0, 1).get()
    }

    /** The service's last steps run after the progress is cleared: wait for it to say it's finished. */
    private fun waitForEnd(service: ImportService) = waitFor("the import to end") { !ImportService.running && shadowOf(service).isStoppedBySelf }

    @Test fun stopRemovesWhatWasCopied() {
        val db = Db.get(ctx)
        val waiting = db.insert(cv("name" to "PHONE.mp4", "size" to 5L, "duration_ms" to 1000L, "recorded" to 1L, "status" to "queued", "kind" to "video", "on_phone" to true))
        val quick = Uri.parse("content://fv.test/QUICK.mp4?size=3000"); val slow = Uri.parse("content://fv.test/SLOW.mp4?size=4000")
        val started = CountDownLatch(1); val go = CountDownLatch(1)
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(quick) { ByteArrayInputStream(ByteArray(3000) { 1 }) }
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(slow) { Slow(started, go) }

        val service = startImport(listOf(Importer.Source(quick, "QUICK.mp4", 3000), Importer.Source(slow, "SLOW.mp4", 4000)))
        assertTrue(started.await(10, TimeUnit.SECONDS))
        waitFor("the quick one to be copied") { db.items("status='copied'").size == 1 }
        assertTrue(ImportService.running)

        ImportService.stop()
        assertEquals(true, ImportService.progress.value?.stopping)
        go.countDown()
        waitForEnd(service)

        assertEquals(listOf("PHONE.mp4"), db.items().map { it.name })
        assertEquals("queued", db.items("id=$waiting").single().status)
        assertEquals(emptyList<String>(), Importer.dir(ctx).listFiles().orEmpty().map { it.name })
    }

    @Test fun importQueuesEverythingOnceCopied() {
        val db = Db.get(ctx)
        val a = Uri.parse("content://fv.test/A.mp4?size=3000"); val b = Uri.parse("content://fv.test/B.jpg?size=2000")
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(a) { ByteArrayInputStream(ByteArray(3000) { 1 }) }
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(b) { ByteArrayInputStream(ByteArray(2000) { 2 }) }

        val service = startImport(listOf(Importer.Source(a, "A.mp4", 3000), Importer.Source(b, "B.jpg", 2000, photo = true)), album = "Goa")
        waitForEnd(service)

        val rows = db.items().sortedBy { it.name }
        assertEquals(listOf("A.mp4", "B.jpg"), rows.map { it.name })
        assertTrue(rows.all { it.status == "queued" && it.bucket == Importer.BUCKET && it.isImport })
        assertEquals(listOf(3000L, 2000L), rows.map { it.size })
        assertEquals(2, Importer.dir(ctx).listFiles().orEmpty().size)
    }
}
