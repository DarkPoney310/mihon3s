package mihon.domain.sync.interactor

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncAccountManager
import mihon.feature.sync.SyncNotifier
import mihon.sync.RemoteProblem
import mihon.sync.SyncConnector
import mihon.sync.SyncOutcome
import mihon.sync.SyncRemoteException
import mihon.sync.supabase.SupabaseAuthException
import mihon.sync.supabase.SupabaseConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

class SignInToSyncTest {

    private val oldAccount = account("old")
    private val newAccount = account("new")
    private var currentAccount: SyncAccount? = oldAccount
    private val oldConnector = mockk<SyncConnector>(relaxUnitFun = true)
    private val accountManager = mockk<SyncAccountManager> {
        coEvery { getAccount() } answers { currentAccount }
        coEvery { getLastingConnector(oldAccount) } returns oldConnector
        coEvery { signIn(any(), any(), any(), any()) } coAnswers {
            currentAccount = newAccount
            true
        }
    }
    private val runSync = mockk<RunSync> {
        coEvery { await(any()) } returns SyncOutcome.Success(pushed = 1, pulled = 0)
    }
    private val notifier = mockk<SyncNotifier>(relaxUnitFun = true)

    @Test
    fun `signing in syncs and leaves the previous account alone`() = runTest {
        signIn(erasePrevious = false) shouldBe true

        coVerify(exactly = 1) { val _ = runSync.await() }
        coVerify(exactly = 0) { oldConnector.eraseAll() }
    }

    @Test
    fun `the previous account is erased once all is in the new one`() = runTest {
        signIn(erasePrevious = true) shouldBe true

        coVerifyOrder {
            val _ = runSync.await()
            oldConnector.eraseAll()
        }
    }

    @Test
    fun `nothing is erased when the sync with the new account fails`() = runTest {
        coEvery { runSync.await(any()) } returns SyncOutcome.RemoteUnavailable(RemoteProblem.NotSetUp)

        signIn(erasePrevious = true) shouldBe true

        coVerify(exactly = 0) { oldConnector.eraseAll() }
    }

    @Test
    fun `signing in to the same account erases nothing`() = runTest {
        coEvery { accountManager.signIn(any(), any(), any(), any()) } returns true

        signIn(erasePrevious = true) shouldBe true

        coVerify(exactly = 0) { oldConnector.eraseAll() }
    }

    @Test
    fun `the same account at another address isn't erased`() = runTest {
        coEvery { accountManager.signIn(any(), any(), any(), any()) } coAnswers {
            currentAccount = newAccount.copy(userId = oldAccount.userId)
            true
        }

        signIn(erasePrevious = true) shouldBe true

        coVerify(exactly = 0) { oldConnector.eraseAll() }
    }

    @Test
    fun `an account to confirm or a refusal changes nothing`() = runTest {
        coEvery { accountManager.signIn(any(), any(), any(), any()) } returns false
        signIn(erasePrevious = true) shouldBe false

        coEvery { accountManager.signIn(any(), any(), any(), any()) } throws SupabaseAuthException("code", "No")
        val _ = shouldThrow<SupabaseAuthException> { signIn(erasePrevious = true) }

        coVerify(exactly = 0) {
            val _ = runSync.await(any())
            oldConnector.eraseAll()
        }
    }

    @Test
    fun `the user is told when the previous account couldn't be erased`() = runTest {
        coEvery { oldConnector.eraseAll() } throws SyncRemoteException(RemoteProblem.Offline)

        signIn(erasePrevious = true) shouldBe true

        verify(exactly = 1) { notifier.showEraseFailed(oldAccount) }
    }

    private suspend fun TestScope.signIn(erasePrevious: Boolean): Boolean {
        val signInToSync = SignInToSync(accountManager, runSync, notifier, backgroundScope)
        return signInToSync.await(newAccount.config, "me@example.com", "secret", isNewAccount = false, erasePrevious)
            .also { runCurrent() }
    }

    private fun account(name: String) =
        SyncAccount(SupabaseConfig("https://$name.supabase.co".toHttpUrl(), "key"), userId = name)
}
