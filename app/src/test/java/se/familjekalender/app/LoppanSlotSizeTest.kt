package se.familjekalender.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LoppanSlotSizeTest {
    private val portrait = LoppanSlotSize(348, 590)
    private val landscape = LoppanSlotSize(695, 338)
    private val sizes = listOf(landscape, portrait)

    @Test fun usesAWholeReportedSizeForEachOrientation() {
        assertEquals(portrait, resolveLoppanSlot(346, 588, false, sizes))
        assertEquals(landscape, resolveLoppanSlot(690, 333, true, sizes))
    }

    @Test fun resizedSlotDoesNotKeepUsingOldTallMeasurement() {
        val smaller = LoppanSlotSize(348, 478)
        assertEquals(smaller, resolveLoppanSlot(348, 480, false, listOf(smaller, portrait, landscape)))
    }

    @Test fun hasPredictableFallbacksWithoutExactSizes() {
        assertEquals(LoppanSlotSize(350, 520), resolveLoppanSlot(350, 520, false, emptyList()))
        assertEquals(LoppanSlotSize(0, 0), resolveLoppanSlot(-1, 2000, true, listOf(LoppanSlotSize(0, 0))))
        assertEquals(portrait, resolveLoppanSlot(0, 0, false, sizes))
        assertEquals(landscape, resolveLoppanSlot(0, 0, true, sizes))
    }
}
