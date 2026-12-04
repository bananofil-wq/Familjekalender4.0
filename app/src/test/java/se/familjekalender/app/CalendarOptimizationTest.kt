package se.familjekalender.app

import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class CalendarOptimizationTest {
    @Test fun widgetWindowIncludesSpanningAndPermanentButNotExpired() {
        val from = LocalDate.of(2026, 12, 1)
        val through = from.plusDays(13)
        val old = SyncEvent("old", "Old", from.minusDays(20), "12:00", null, "manual")
        assertFalse(widgetEventInCacheWindow(old, from, through))
        assertTrue(widgetEventInCacheWindow(old.copy(endDate = from.plusDays(1)), from, through))
        assertTrue(widgetEventInCacheWindow(old.copy(source = "REMINDER_PERSISTENT"), from, through))
        assertTrue(widgetEventInCacheWindow(old.copy(date = through), from, through))
        assertFalse(widgetEventInCacheWindow(old.copy(date = through.plusDays(1)), from, through))
    }

    @Test fun apkSelectionUsesOnlyAppropriateOfficialAssets() {
        val version = "4.3.20261204.2000"
        val universal = "Familjekalender-$version.apk"
        val arm = "Familjekalender-$version-arm64-v8a.apk"
        val assets = setOf("foreign.apk", arm, universal)
        assertEquals(arm, selectFamilyApkAsset(version, listOf("arm64-v8a"), assets))
        assertEquals(universal, selectFamilyApkAsset(version, listOf("armeabi-v7a"), assets))
        assertEquals(universal, selectFamilyApkAsset(version, listOf("arm64-v8a"), setOf(universal)))
        assertNull(selectFamilyApkAsset(version, listOf("x86_64"), setOf(arm)))
    }

    @Test fun concurrentFamilyReadsShareOnlyMatchingInFlightData() = runBlocking {
        withTimeout(3_000) {
            val reads = FamilyReadCoordinator<String, Int>()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val fetches = AtomicInteger()
            val one = async(start = CoroutineStart.UNDISPATCHED) {
                reads.read("family-one") {
                    fetches.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    10
                }
            }
            started.await()
            val same = async(start = CoroutineStart.UNDISPATCHED) {
                reads.read("family-one") { error("duplicate request") }
            }
            assertEquals(20, reads.read("family-two") { 20 })
            release.complete(Unit)
            assertEquals(10, one.await())
            assertEquals(10, same.await())
            assertEquals(1, fetches.get())
            assertEquals(30, reads.read("family-one") { 30 })
        }
    }

    @Test fun privatePushIsOnlyRoutedForTheMatchingFamily() {
        val key = "private-reminder:example"
        assertTrue(FamilyListPushRefresh.isPrivateReminderPush(key))
        assertTrue(FamilyListPushRefresh.shouldRefresh("family-a", "family-a", key, null))
        assertFalse(FamilyListPushRefresh.shouldRefresh("family-a", "family-b", key, null))
        assertFalse(FamilyListPushRefresh.isPrivateReminderPush("todo:example"))
    }
}
