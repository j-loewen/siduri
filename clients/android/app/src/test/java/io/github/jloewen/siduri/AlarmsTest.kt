package io.github.jloewen.siduri

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmsTest {
    private fun alarm(key: String, at: Long) = Alarm(key, at, "title", "body")

    @Test
    fun setsWhatIsToCome() {
        val update = updateAlarms(waiting = emptyList(), new = listOf(alarm("past", 50), alarm("next", 150)), now = 100)
        assertEquals(AlarmUpdate(pending = listOf(alarm("next", 150)), cancelled = emptyList()), update)
    }

    @Test
    fun replacesChangedTimesAndCancelsWhatIsGone() {
        val update = updateAlarms(waiting = listOf(alarm("a", 150), alarm("ticked off", 160)), new = listOf(alarm("a", 210)), now = 100)
        assertEquals(AlarmUpdate(pending = listOf(alarm("a", 210)), cancelled = listOf(alarm("ticked off", 160))), update)
    }

    @Test
    fun keepsAnAlarmWhoseTimeJustCame() {
        val due = alarm("due", 100)
        assertEquals(AlarmUpdate(listOf(due), emptyList()), updateAlarms(waiting = listOf(due), new = listOf(due), now = 101))
        // Once it has rung, it isn't waiting anymore and must not ring twice.
        assertEquals(AlarmUpdate(emptyList(), emptyList()), updateAlarms(waiting = emptyList(), new = listOf(due), now = 101))
    }
}
