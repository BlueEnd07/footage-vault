package com.footagevault.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.footagevault.app.data.Db
import com.footagevault.app.data.Db.Companion.cv
import com.footagevault.app.data.MovePlan
import com.footagevault.app.data.Prefs
import com.footagevault.app.work.BackupWorker
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Move to YouTube" pace: so many videos a day, only at night, and never ahead of new footage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MovePlanTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val india = ZoneId.of("Asia/Kolkata")
    private lateinit var db: Db
    private lateinit var prefs: Prefs

    @Before fun fresh() {
        Db::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        db = Db.get(ctx)
        prefs = Prefs(ctx)
    }

    /** A time in India in January, when YouTube's day starts at 1:30 PM there. */
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2027, 1, day, hour, minute).atZone(india).toInstant()
    private fun left(day: Int, hour: Int, minute: Int = 0) = MovePlan.left(prefs, at(day, hour, minute), india)
    private fun next(day: Int, hour: Int) = MovePlan.nextStart(prefs, at(day, hour), india)?.toLocalDateTime()

    @Test fun `by default 10 a day between 10 PM and 6 AM`() {
        assertEquals(0, left(5, 9)); assertEquals(0, left(5, 21, 59))
        assertEquals(10, left(5, 22)); assertEquals(10, left(6, 0)); assertEquals(10, left(6, 5, 59))
        assertEquals(0, left(6, 6))
        assertNull("nothing is taken by day", MovePlan.take(prefs, at(5, 9), india))
        assertEquals(0, MovePlan.used(prefs, at(5, 9)))
    }

    @Test fun `one night gets one day's worth, also past midnight`() {
        repeat(6) { assertNotNull(MovePlan.take(prefs, at(5, 23), india)) }
        repeat(4) { assertNotNull(MovePlan.take(prefs, at(6, 1), india)) }
        assertNull(MovePlan.take(prefs, at(6, 1), india))
        assertEquals("the next night starts afresh", 10, left(6, 22))
    }

    @Test fun `any time - the count starts again when YouTube's day does`() {
        prefs.moveAtNight = false; prefs.moveDailyLimit = 2
        repeat(2) { assertNotNull(MovePlan.take(prefs, at(5, 14), india)) }
        assertEquals(0, left(6, 13)); assertEquals(LocalDateTime.of(2027, 1, 6, 13, 30), next(6, 13))
        assertEquals(2, left(6, 14)); assertNull(next(6, 14))
    }

    @Test fun `an upload that didn't start is given back, but not to another day`() {
        val slot = MovePlan.take(prefs, at(5, 23), india)!!
        MovePlan.giveBack(prefs, slot)
        assertEquals(10, left(5, 23))
        MovePlan.take(prefs, at(6, 23), india)
        MovePlan.giveBack(prefs, slot)
        assertEquals(9, left(6, 23))
    }

    @Test fun `no limit still waits for the night`() {
        prefs.moveDailyLimit = 0
        assertEquals(0, left(5, 12)); assertEquals(Int.MAX_VALUE, left(5, 23))
        repeat(60) { assertNotNull(MovePlan.take(prefs, at(5, 23), india)) }
    }

    @Test fun `next start`() {
        assertEquals("tonight", LocalDateTime.of(2027, 1, 5, 22, 0), next(5, 9))
        assertNull(next(5, 23))
        repeat(10) { MovePlan.take(prefs, at(5, 23), india) }
        assertEquals("tonight's are done", LocalDateTime.of(2027, 1, 6, 22, 0), next(5, 23))
        assertEquals(LocalDateTime.of(2027, 1, 6, 22, 0), next(6, 2))
        prefs.setMoves("", 0)
        prefs.pausedUntil = at(6, 13, 35).toEpochMilli()  // YouTube's own limit was hit during the night
        assertEquals(LocalDateTime.of(2027, 1, 6, 22, 0), next(5, 23))
    }

    // ---------- what the uploader takes ----------
    private fun add(name: String, recorded: Long, vararg pairs: Pair<String, Any?>): Long = db.insert(cv(
        "name" to name, "size" to 40_000_000L, "duration_ms" to 60_000L, "recorded" to recorded, "uri" to "content://x/$name",
        "status" to "queued", "kind" to "video", "store" to "youtube", "on_phone" to true, *pairs))

    private fun takeAll(): List<String> {
        val taken = mutableSetOf<Long>()
        return buildList { while (true) { val (it, _) = BackupWorker.takeNext(db, prefs) { c -> c.id in taken } ?: break; taken += it.id; add(it.name) } }
    }

    @Test fun `new footage first, then only as many moves as are left`() {
        prefs.moveAtNight = false; prefs.moveDailyLimit = 2
        for (n in 1..4) add("move$n", n.toLong(), "tg_msg" to n.toLong())
        add("new1", 100); add("new2", 101)
        assertEquals(listOf("new1", "new2", "move1", "move2"), takeAll())
        assertEquals(2, MovePlan.used(prefs))
        assertEquals("the rest keep waiting", listOf("move3", "move4"), db.items("status='queued'", order = "recorded").map { it.name })
    }

    @Test fun `with no moves left, new footage and half-sent moves still go`() {
        prefs.moveAtNight = false; prefs.moveDailyLimit = 1
        assertNotNull(MovePlan.take(prefs))
        add("move", 1, "tg_msg" to 1L)
        add("half", 2, "tg_msg" to 2L, "upload_url" to "https://upload/session")
        add("new", 100)
        assertEquals(listOf("new", "half"), takeAll())
        assertEquals("continuing doesn't count again", 1, MovePlan.used(prefs))
        val move = db.items("name='move'").single()
        assertEquals("queued", move.status); assertTrue(move.needsMoveSlot)
        assertFalse(db.items("name='half'").single().needsMoveSlot)
    }
}
