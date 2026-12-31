package com.footagevault.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.footagevault.app.data.Db
import com.footagevault.app.data.Db.Companion.cv
import com.footagevault.app.data.Prefs
import com.footagevault.app.net.Telegram
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Move to YouTube" (Settings → Telegram) and "Download to phone" (selection menu) in the real app, with made-up
 * videos and Telegram shown as connected. Screenshots go to app/build/ui-shots, next to the ones from [UiShots].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h852dp-xhdpi")
class TelegramMoveShots {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val out = File("build/ui-shots").apply { mkdirs() }
    private var scenario: ActivityScenario<MainActivity>? = null

    @Suppress("UNCHECKED_CAST")
    private fun telegramState(s: Telegram.State) {
        (Telegram::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Telegram) as MutableStateFlow<Telegram.State>).value = s
    }

    @org.junit.Before fun fresh() {
        Db::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        // AndroidX keeps one view-model factory for the whole JVM, holding the first test's app: drop it, or this test's
        // screens would read the settings of whichever test ran before.
        androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
    }

    @org.junit.After fun reset() = telegramState(Telegram.State.NotSetUp)

    private fun settle() { repeat(30) { Thread.sleep(40); rule.waitForIdle() } }

    private fun shot(name: String, dialog: Boolean = false) {
        settle()
        val bmp = if (dialog) rule.onNode(isDialog()).captureToImage().asAndroidBitmap() else {
            var b: Bitmap? = null
            scenario!!.onActivity { a -> val v = a.window.decorView; b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } }
            b!!
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun moveAndDownload() {
        Prefs(ctx).apply { onboarded = true; signedIn = true; channelTitle = "Lokesh's Footage"; theme = "light"; tgChatId = -100123L }
        val db = Db.get(ctx)
        val now = System.currentTimeMillis()
        for (n in 1..9) db.insert(cv(
            "name" to "VID_$n.mp4", "size" to 60_000_000L + n * 9_000_000L, "duration_ms" to 20_000L + n * 9_000L,
            "recorded" to now - n * 3_600_000L, "status" to "backed_up", "on_phone" to false, "kind" to "video",
            // 1-6: only on Telegram · 7-8: moved earlier and still in Telegram · 9: a normal YouTube video
            "store" to if (n <= 6) "telegram" else "youtube", "tg_msg" to if (n <= 8) n * 1_048_576L else null,
            "yt_id" to if (n >= 7) "yt$n" else null, "privacy" to if (n >= 7) "private" else null,
        ))

        ActivityScenario.launch(MainActivity::class.java).also { scenario = it }.use {
            // The app starts Telegram itself and finds no keys here; after that, show it as connected.
            settle()
            telegramState(Telegram.State.Ready("Lokesh", channel = true))

            // Selection menu: Download to phone
            rule.onAllNodesWithContentDescription("VID_2.mp4")[0].performTouchInput { longClick() }
            rule.onNodeWithContentDescription("More").performClick()
            rule.onNodeWithText("Download to phone").assertExists()
            scenario!!.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }  // leave the selection
            settle()

            // Settings → Telegram → Videos on Telegram
            rule.onNodeWithContentDescription("Settings").performClick()
            rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Move to YouTube"))
            rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Disconnect Telegram"))
            shot("move-1-settings")
            rule.onNodeWithText("6 videos (549 MB) are only on Telegram.").assertExists()
            rule.onNodeWithText("2 videos are on YouTube and still in Telegram as the original files.").assertExists()

            rule.onNodeWithText("Move to YouTube").performClick()
            rule.onNodeWithText("Move 6 videos to YouTube?").assertExists()
            runCatching { shot("move-2-dialog", dialog = true) }.onFailure { println("dialog screenshot skipped: $it") }
            rule.onNodeWithText("Move").performClick()

            // The six are on their way; the setting now sends every new video to YouTube.
            settle()
            val until = System.currentTimeMillis() + 10_000
            while (db.items().count { it.isMoving } < 6 && System.currentTimeMillis() < until) Thread.sleep(50)
            assertEquals(6, db.items().count { it.isMoving })
            assertEquals(0, Prefs(ctx).tgShortMinutes)
            assertTrue(db.items().none { it.isTelegramOnlyVideo })
            settle()
            // The list reloads a moment after the change (a timer on the main thread, which the test has to move on).
            repeat(10) {
                if (rule.onAllNodes(hasText("Stop moving")).fetchSemanticsNodes().isNotEmpty()) return@repeat
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200))
                settle()
            }
            rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Stop moving"))
            rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Disconnect Telegram"))
            rule.onNodeWithText("Only at night").performScrollTo()
            shot("move-3-moving")

            // 5 a day, and today's are used up: whatever the time is, nothing more starts.
            rule.onNodeWithText("5").performClick()
            assertEquals(5, Prefs(ctx).moveDailyLimit)
            repeat(5) { Prefs(ctx).apply { moveAtNight = false; com.footagevault.app.data.MovePlan.take(this); moveAtNight = true } }

            // Uploading page lists them as coming from Telegram.
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithText("Library").performClick()
            rule.onNodeWithText("Uploading").performClick()
            shot("move-4-uploading")
            rule.onNodeWithText("Today's moves are done").assertExists()
            rule.onNodeWithText("Up to 5 a day, 10 PM to 6 AM").assertExists()
            rule.onNodeWithText("Back up now").assertDoesNotExist()

            // Two left: those are up next, the other four later.
            Prefs(ctx).apply { moveAtNight = false; moveDailyLimit = 7 }
            rule.mainClock.advanceTimeBy(2_000)  // the page looks again every second
            shot("move-5-some-later")
            rule.onNodeWithText("Up next").assertExists()
            rule.onNodeWithText("Moving from Telegram later").assertExists()
        }
    }
}
