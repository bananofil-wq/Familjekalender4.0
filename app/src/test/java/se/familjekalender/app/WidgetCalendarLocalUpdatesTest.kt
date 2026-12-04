package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetCalendarLocalUpdatesTest {
    private data class Row(val id: String, val time: String)
    private val school = Row("school", "08:00")
    private val training = Row("training", "17:00")

    @Test
    fun insertsNewActivityWithoutChangingOtherRows() {
        assertEquals(listOf(school, training),
            widgetRowsAfterSave(listOf(school), training.id, training, Row::id))
    }

    @Test
    fun anEditReplacesTheOldTimeEvenIfTitlesOverlap() {
        val changed = school.copy(time = "08:40")
        assertEquals(listOf(changed, training),
            widgetRowsAfterSave(listOf(school, training, school), school.id, changed, Row::id))
    }

    @Test
    fun movingAnActivityOutsideTheWindowRemovesTheOldRow() {
        assertEquals(listOf(training),
            widgetRowsAfterSave(listOf(school, training), school.id, null, Row::id))
    }
}
