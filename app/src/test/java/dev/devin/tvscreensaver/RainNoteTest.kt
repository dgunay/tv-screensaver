package dev.devin.tvscreensaver

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RainNoteTest {
    private val now = LocalDateTime.of(2026, 12, 22, 14, 20)

    /** What's said at 2:20 PM with [code] now, and (chance, code) for each hour from 2 PM. */
    private fun note(code: Int, vararg hours: Pair<Int, Int>) = rainNote(
        hours.mapIndexed { i, (chance, c) -> Hour(LocalDateTime.of(2026, 12, 22, 14 + i, 0), chance, c) },
        code, now.atZone(ZoneId.of("America/Los_Angeles")),
    )

    @Test fun dry() = assertEquals(null, note(0, 0 to 0, 5 to 1, 10 to 3))
    @Test fun rainNow() = assertEquals("Rain until 4 PM", note(61, 90 to 61, 80 to 61, 10 to 3))
    @Test fun rainOnAndOn() = assertEquals("Rain for a while", note(61, 90 to 61, 80 to 61, 80 to 61))
    @Test fun rainLater() = assertEquals("Rain likely around 4 PM", note(3, 0 to 3, 10 to 3, 60 to 61))
    @Test fun stormNow() = assertEquals("Storms until 4 PM", note(95, 90 to 95, 80 to 95, 80 to 61))
    @Test fun stormOnAndOn() = assertEquals("Storms for a while", note(95, 90 to 95, 80 to 96))
    @Test fun stormLater() = assertEquals("Storms likely around 4 PM", note(3, 0 to 3, 60 to 61, 60 to 95))
    @Test fun stormAfterTheRain() = assertEquals("Storms likely around 4 PM", note(61, 90 to 61, 90 to 61, 60 to 95))
    @Test fun unlikelyStorm() = assertEquals(null, note(3, 0 to 3, 10 to 95))
}
