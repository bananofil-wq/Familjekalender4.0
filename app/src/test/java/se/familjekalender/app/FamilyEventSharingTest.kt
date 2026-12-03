package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class FamilyEventSharingTest {
    private val activity = SyncEvent(
        id = "private-internal-id",
        title = "Kalas",
        date = LocalDate.of(2026, 12, 5),
        time = "10:30",
        memberId = "private-member-id",
        source = "manual",
        endTime = "11:30",
        seriesId = "private-series-id",
    )

    @Test fun shareTextContainsOnlySelectedActivityAndExplicitExtras() {
        assertEquals(
            "Kalas\nNär: 5 december 2026 kl. 10:30–11:30\nPlats: Bowlinghallen\nInfo: Ta med inneskor",
            FamilyEventSharing.text(activity, " Bowlinghallen ", "Ta med inneskor"),
        )
    }

    @Test fun allDayAndOvernightActivitiesKeepCorrectDates() {
        assertEquals(
            "Kalas\nNär: 5 december 2026",
            FamilyEventSharing.text(activity.copy(source = "manual_no_time")),
        )
        assertEquals(
            "Kalas\nNär: 5 december 2026 kl. 23:00 till 6 december 2026 kl. 01:00",
            FamilyEventSharing.text(activity.copy(time = "23:00", endTime = "01:00", endDate = activity.date.plusDays(1))),
        )
    }

    @Test fun privateUnrecognizedAndImportedSourcesAreNotShareable() {
        val blocked = listOf(
            activity.copy(source = "private_reminder"),
            activity.copy(source = "reminder_no_time"),
            activity.copy(source = "birthday"),
            activity.copy(title = "  🔔 Äldre påminnelse"),
            activity.copy(title = "🌈 Äldre födelsedag"),
            activity.copy(source = "google_calendar"),
            activity.copy(source = ""),
        )
        blocked.forEach {
            assertFalse(FamilyEventSharing.canShare(it))
            assertNull(FamilyEventSharing.text(it))
        }
    }
}
