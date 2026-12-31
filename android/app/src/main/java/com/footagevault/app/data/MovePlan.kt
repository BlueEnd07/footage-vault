package com.footagevault.app.data

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * How many Telegram videos may go to YouTube ("Move to YouTube"), and when. Without this a big move uses up YouTube's
 * daily limit before the day's own videos get a turn. Two settings: so many a day ([Prefs.moveDailyLimit]), and only
 * at night ([Prefs.moveAtNight]).
 *
 * A "day" here is YouTube's: its limit resets at midnight Pacific time (early afternoon in India), so one night never
 * takes two days' worth. A move counts when its upload starts; continuing a half-sent one doesn't count again.
 */
object MovePlan {
    /** The night, in the phone's own time: from 10 PM until 6 AM. */
    const val NIGHT_FROM = 22
    const val NIGHT_TO = 6
    const val NIGHT_TEXT = "10 PM to 6 AM"
    /** Choices in Settings; 0 = no limit. */
    val LIMITS = listOf(5, 10, 20, 50, 0)

    private val YOUTUBE_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

    fun isNight(t: ZonedDateTime) = t.hour >= NIGHT_FROM || t.hour < NIGHT_TO

    /** YouTube's date at [now]: the key today's moves are counted under. */
    private fun day(now: Instant) = now.atZone(YOUTUBE_ZONE).toLocalDate().toString()

    /** Moves started since YouTube's limit last reset. */
    fun used(prefs: Prefs, now: Instant = Instant.now()): Int = if (prefs.moveDay == day(now)) prefs.moveCount else 0

    private fun limitReached(prefs: Prefs, now: Instant) = prefs.moveDailyLimit > 0 && used(prefs, now) >= prefs.moveDailyLimit

    /** How many more moves may start right now (Int.MAX_VALUE = no limit). */
    fun left(prefs: Prefs, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Int = when {
        prefs.moveAtNight && !isNight(now.atZone(zone)) -> 0
        prefs.moveDailyLimit <= 0 -> Int.MAX_VALUE
        else -> (prefs.moveDailyLimit - used(prefs, now)).coerceAtLeast(0)
    }

    /** Takes one of today's moves. Null = none may start now; otherwise the day it counts for, for [giveBack]. */
    @Synchronized
    fun take(prefs: Prefs, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
        if (left(prefs, now, zone) == 0) return null
        val n = used(prefs, now) + 1
        return day(now).also { prefs.setMoves(it, n) }
    }

    /** The upload never started (no network, YouTube refused it): that move doesn't count. */
    @Synchronized
    fun giveBack(prefs: Prefs, day: String) {
        if (prefs.moveDay == day && prefs.moveCount > 0) prefs.setMoves(day, prefs.moveCount - 1)
    }

    /** When the next move may start; null = right now. Also waits out YouTube's own daily limit. */
    fun nextStart(prefs: Prefs, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime? {
        var at = maxOf(now, Instant.ofEpochMilli(prefs.pausedUntil))
        if (limitReached(prefs, at)) at = at.atZone(YOUTUBE_ZONE).toLocalDate().plusDays(1).atStartOfDay(YOUTUBE_ZONE).toInstant()
        var t = at.atZone(zone)
        if (prefs.moveAtNight && !isNight(t)) t = t.toLocalDate().atTime(NIGHT_FROM, 0).atZone(zone)
        return t.takeIf { it.toInstant() > now }
    }

    /** "Up to 10 a day, 10 PM to 6 AM" */
    fun describe(prefs: Prefs): String {
        val n = if (prefs.moveDailyLimit > 0) "up to ${prefs.moveDailyLimit} a day" else "as many as YouTube takes in a day"
        return (if (prefs.moveAtNight) "$n, $NIGHT_TEXT" else n).replaceFirstChar(Char::uppercase)
    }
}
