package mihon.domain.sync.interactor

import io.kotest.matchers.comparables.shouldBeBetween
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import mihon.feature.sync.HistoryRetention
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncNotifier
import mihon.feature.sync.SyncPreferences
import mihon.sync.SyncConnector
import mihon.sync.SyncLocalStore
import mihon.sync.SyncUsage
import mihon.sync.model.RecordId
import mihon.sync.model.SyncEntity
import mihon.sync.supabase.SupabaseConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import kotlin.time.Duration.Companion.days

class EnforceSyncQuotaTest {

    private val account = SyncAccount(SupabaseConfig("https://project.supabase.co".toHttpUrl(), "key"), "user")
    private val abandoned = mapOf(RecordId(SyncEntity.MANGA, "1:/a") to 4L)
    private val store = mockk<SyncLocalStore>(relaxUnitFun = true) {
        coEvery { abandonedRecords(any()) } returns abandoned
    }
    private val connector = mockk<SyncConnector>(relaxUnitFun = true)
    private val notifier = mockk<SyncNotifier>(relaxUnitFun = true)
    private val preferences = SyncPreferences(InMemoryPreferenceStore())
    private val enforceSyncQuota = EnforceSyncQuota(store, preferences, notifier)
    private var pushes = 0

    @Test
    fun `below 70 percent only daily purge`() = runTest {
        enforce(used = 69)
        enforce(used = 69)

        coVerify(exactly = 1) { connector.purge(abandoned, any()) }
        coVerify(exactly = 1) { store.markPurged(abandoned.keys) }
        pushes shouldBe 0
        verifyNothingNotified()

        aDayPasses()
        enforce(used = 69)
        coVerify(exactly = 2) { connector.purge(abandoned, any()) }
    }

    @Test
    fun `purge keeps 90 days`() = runTest {
        var before = 0L
        coEvery { connector.purge(any(), any()) } answers { before = secondArg() }

        enforce(used = 10)

        (System.currentTimeMillis() - before).shouldBeBetween(90.days.inWholeMilliseconds, 91.days.inWholeMilliseconds)
        coVerify { val _ = store.abandonedRecords(before) }
    }

    @Test
    fun `70 percent warns once`() = runTest {
        repeat(3) {
            enforce(used = 70)
            aDayPasses()
        }

        verify(exactly = 1) { notifier.showStorageWarning(account, 0.7) }
        preferences.historyRetention.get() shouldBe HistoryRetention.All
    }

    @Test
    fun `it warns again when space was made in between`() = runTest {
        listOf(75L, 50L, 75L).forEach {
            enforce(used = it)
            aDayPasses()
        }

        verify(exactly = 2) { notifier.showStorageWarning(account, 0.75) }
    }

    @Test
    fun `90 percent shrinks history to six months and purges`() = runTest {
        enforce(90, 80)

        preferences.historyRetention.get() shouldBe HistoryRetention.SixMonths
        val since = preferences.historySince.get()
        (System.currentTimeMillis() - since).shouldBeBetween(182.days.inWholeMilliseconds, 183.days.inWholeMilliseconds)
        coVerifyOrder {
            connector.purge(abandoned, any())
            store.markHistoryPending(from = 0, until = since)
        }
        pushes shouldBe 1
        verify(exactly = 1) { notifier.showStorageAlmostFull(account, 0.8, hasReducedHistory = true) }
    }

    @Test
    fun `history the user wants back isn't shrunk again, but they are warned`() = runTest {
        enforce(95, 95)
        aDayPasses()
        preferences.historyRetention.set(HistoryRetention.All)
        val since = preferences.historySince.get()
        clearMocks(notifier, answers = false)

        enforce(used = 95)

        preferences.historyRetention.get() shouldBe HistoryRetention.All
        preferences.historySince.get() shouldBe 0
        coVerify { store.markHistoryPending(from = 0, until = since) }
        verify(exactly = 1) { notifier.showStorageAlmostFull(account, 0.95, hasReducedHistory = false) }
    }

    @Test
    fun `a shorter history is left as it is at 90 percent`() = runTest {
        preferences.historyRetention.set(HistoryRetention.ThreeMonths)

        enforce(used = 90)

        preferences.historyRetention.get() shouldBe HistoryRetention.ThreeMonths
        verify { notifier.showStorageAlmostFull(account, 0.9, hasReducedHistory = false) }
    }

    @Test
    fun `unknown limit never warns`() = runTest {
        coEvery { connector.usage() } returns SyncUsage(usedBytes = Long.MAX_VALUE, limitBytes = null)

        enforceSyncQuota.await(account, connector) { pushes++ }

        coVerify { connector.purge(abandoned, any()) }
        verifyNothingNotified()
    }

    private suspend fun enforce(vararg used: Long) {
        coEvery { connector.usage() } returnsMany used.map { SyncUsage(usedBytes = it, limitBytes = 100) }
        enforceSyncQuota.await(account, connector) { pushes++ }
    }

    private suspend fun enforce(used: Long) = enforce(*longArrayOf(used))

    private fun aDayPasses() {
        preferences.lastCleanupAt.set(preferences.lastCleanupAt.get() - 1.days.inWholeMilliseconds)
    }

    private fun verifyNothingNotified() {
        verify(exactly = 0) {
            notifier.showStorageWarning(any(), any())
            notifier.showStorageAlmostFull(any(), any(), any())
        }
    }
}
