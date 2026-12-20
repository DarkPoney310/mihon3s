package mihon.domain.sync.interactor

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.feature.sync.StoredSyncCursor
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncAccountManager
import mihon.feature.sync.SyncNotifier
import mihon.feature.sync.SyncPreferences
import mihon.sync.RemoteProblem
import mihon.sync.SyncConnector
import mihon.sync.SyncCursor
import mihon.sync.SyncLocalStore
import mihon.sync.SyncMode
import mihon.sync.SyncOutcome
import mihon.sync.SyncPull
import mihon.sync.SyncRemoteException
import mihon.sync.supabase.SupabaseConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class RunSyncTest {

    private val account = SyncAccount(SupabaseConfig("https://project.supabase.co".toHttpUrl(), "key"), "user")
    private val connector = mockk<SyncConnector> {
        coEvery { pull(any()) } returns SyncPull(emptyList(), SyncCursor("7"), hasMore = false)
    }
    private val accountManager = mockk<SyncAccountManager> {
        coEvery { getAccount() } returns this@RunSyncTest.account
        coEvery { getConnector(this@RunSyncTest.account) } returns connector
    }
    private val store = mockk<SyncLocalStore>(relaxUnitFun = true) {
        coEvery { pendingRecords(any()) } returns emptyList()
    }
    private val preferences = SyncPreferences(InMemoryPreferenceStore())
    private val createLocalBackup = mockk<CreateLocalBackup> { coEvery { await() } just runs }
    private val enforceSyncQuota = mockk<EnforceSyncQuota> { coEvery { await(any(), any(), any()) } just runs }
    private val notifier = mockk<SyncNotifier>(relaxUnitFun = true)
    private val runSync =
        RunSync(accountManager, store, preferences, createLocalBackup, enforceSyncQuota, notifier)

    @Test
    fun `does nothing without an account`() = runTest {
        coEvery { accountManager.getAccount() } returns null

        runSync.await().shouldBeNull()

        coVerify(exactly = 0) { val _ = connector.pull(any()) }
        preferences.lastSuccessAt.get() shouldBe 0
    }

    @Test
    fun `a success is remembered with its cursor`() = runTest {
        preferences.lastProblem.set(RemoteProblem.Offline)

        runSync.await() shouldBe SyncOutcome.Success(pushed = 0, pulled = 0)

        preferences.cursor.get() shouldBe StoredSyncCursor("user@https://project.supabase.co/", "7")
        val status = GetSyncStatus(runSync, preferences).subscribe().first()
        status.problem.shouldBeNull()
        status.lastSuccessAt!! shouldBeGreaterThan 0
        status.isRunning shouldBe false
    }

    @Test
    fun `the cursor of another account isn't used`() = runTest {
        preferences.cursor.set(StoredSyncCursor("other@https://project.supabase.co/", "100"))

        val _ = runSync.await()

        coVerify { store.forgetRemote() }
        coVerify(exactly = 1) { val _ = connector.pull(null) }
    }

    @Test
    fun `a problem is remembered without losing the last success`() = runTest {
        preferences.lastSuccessAt.set(5)
        coEvery { connector.pull(any()) } throws SyncRemoteException(RemoteProblem.Paused)

        runSync.await() shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.Paused)

        GetSyncStatus(runSync, preferences).subscribe().first() shouldBe
            SyncStatus(isRunning = false, lastSuccessAt = 5, problem = RemoteProblem.Paused)
    }

    @Test
    fun `a problem is notified once, until it's over`() = runTest {
        coEvery { connector.pull(any()) } throws SyncRemoteException(RemoteProblem.Paused)
        repeat(2) { val _ = runSync.await() }

        verify(exactly = 1) { notifier.showProblem(account, RemoteProblem.Paused) }
        coVerify(exactly = 0) { enforceSyncQuota.await(any(), any(), any()) }

        coEvery { connector.pull(any()) } returns SyncPull(emptyList(), SyncCursor("7"), hasMore = false)
        repeat(2) { val _ = runSync.await() }

        verify(exactly = 1) { notifier.cancelProblem() }
        coVerify(exactly = 2) { enforceSyncQuota.await(account, connector, any()) }
    }

    @Test
    fun `a failed cleanup doesn't undo the sync`() = runTest {
        coEvery { enforceSyncQuota.await(any(), any(), any()) } throws SyncRemoteException(RemoteProblem.NotSetUp)

        runSync.await() shouldBe SyncOutcome.Success(pushed = 0, pulled = 0)

        preferences.lastProblem.get().shouldBeNull()
    }

    @Test
    fun `an unexpected failure is told as a problem`() = runTest {
        coEvery { store.pendingRecords(any()) } throws IllegalStateException("Broken")

        runSync.await() shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.Unknown)
    }

    @Test
    fun `replace local creates a backup first`() = runTest {
        val _ = runSync.await(SyncMode.ReplaceLocal)

        coVerifyOrder {
            createLocalBackup.await()
            store.clearUserState()
        }
    }

    @Test
    fun `nothing is replaced when the backup fails`() = runTest {
        coEvery { createLocalBackup.await() } throws IllegalStateException("No storage location")

        shouldThrow<IllegalStateException> { runSync.await(SyncMode.ReplaceLocal) }

        coVerify(exactly = 0) { store.clearUserState() }
        runSync.isRunning.value shouldBe false
    }

    @Test
    fun `only one sync runs at a time`() = runTest {
        var running = 0
        var mostRunning = 0
        coEvery { connector.pull(any()) } coAnswers {
            running++
            mostRunning = maxOf(mostRunning, running)
            delay(100)
            running--
            SyncPull(emptyList(), SyncCursor("7"), hasMore = false)
        }

        val syncs = List(3) { launch { val _ = runSync.await() } }
        runCurrent()
        runSync.isRunning.value shouldBe true
        syncs.joinAll()

        mostRunning shouldBe 1
        coVerify(exactly = 3) { val _ = connector.pull(any()) }
    }
}
