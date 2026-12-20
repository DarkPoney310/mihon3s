package mihon.domain.sync.interactor

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mihon.domain.sync.interactor.ReplaceWithSyncedData.Result
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncAccountManager
import mihon.sync.RemoteProblem
import mihon.sync.SyncConnector
import mihon.sync.SyncCursor
import mihon.sync.SyncMode
import mihon.sync.SyncOutcome
import mihon.sync.SyncPull
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.supabase.SupabaseConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

class ReplaceWithSyncedDataTest {

    private val account = SyncAccount(SupabaseConfig("https://project.supabase.co".toHttpUrl(), "key"), "user")
    private val record = RemoteRecord(SyncRecord(RecordId(SyncEntity.MANGA, "1:/a"), ByteArray(0), null), version = 1)
    private val connector = mockk<SyncConnector>()
    private val accountManager = mockk<SyncAccountManager> {
        coEvery { getAccount() } returns this@ReplaceWithSyncedDataTest.account
        coEvery { getConnector(this@ReplaceWithSyncedDataTest.account) } returns connector
    }
    private val runSync = mockk<RunSync>()
    private val replaceWithSyncedData = ReplaceWithSyncedData(accountManager, runSync)

    @Test
    fun `an empty account doesn't empty the device`() = runTest {
        accountHas()

        replaceWithSyncedData.await() shouldBe Result.AccountIsEmpty

        coVerify(exactly = 0) { runSync.await(any()) }
    }

    @Test
    fun `the device takes what the account has`() = runTest {
        accountHas(record)
        coEvery { runSync.await(SyncMode.ReplaceLocal) } returns SyncOutcome.Success(pushed = 0, pulled = 1)

        replaceWithSyncedData.await() shouldBe Result.Done
    }

    @Test
    fun `a failed sync is told`() = runTest {
        accountHas(record)
        coEvery { runSync.await(SyncMode.ReplaceLocal) } returns SyncOutcome.RemoteUnavailable(RemoteProblem.Offline)

        replaceWithSyncedData.await() shouldBe Result.Failed
    }

    private fun accountHas(vararg records: RemoteRecord) {
        coEvery { connector.pull(null) } returns SyncPull(records.toList(), SyncCursor("1"), hasMore = false)
    }
}
