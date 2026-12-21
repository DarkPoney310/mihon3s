package mihon.feature.sync

import android.content.Context
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.networkAvailableAsFlow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.domain.sync.interactor.GetUnfetchedManga
import mihon.domain.sync.interactor.RunSync
import mihon.sync.RemoteProblem
import mihon.sync.SyncConnector
import mihon.sync.SyncLocalStore
import mihon.sync.SyncRemoteException
import mihon.sync.supabase.SupabaseConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SyncSchedulerTest {

    private val context = mockk<Context>()
    private val account = MutableStateFlow<SyncAccount?>(
        SyncAccount(SupabaseConfig("https://project.supabase.co".toHttpUrl(), "key"), userId = "user"),
    )
    private val localChanges = MutableSharedFlow<Unit>()
    private val remoteWrites = MutableSharedFlow<Unit>()
    private val networks = MutableSharedFlow<Unit>(replay = 1)
    private var remoteChanges: Flow<Unit> = flow {
        listeners++
        try {
            remoteWrites.collect { emit(it) }
        } finally {
            listeners--
        }
    }
    private val unfetchedManga = MutableStateFlow(emptySet<Long>())
    private var listeners = 0
    private var syncs = 0
    private var syncDuration = Duration.ZERO

    @BeforeEach
    fun mockWorker() {
        mockkObject(SyncWorker.Companion)
        every { SyncWorker.setupTask(any(), any()) } just runs
        every { SyncWorker.startNow(any()) } just runs
        mockkObject(LibraryUpdateWorker.Companion)
        every { LibraryUpdateWorker.fetchUnfetched(any()) } just runs
        mockkStatic(Context::networkAvailableAsFlow)
        every { context.networkAvailableAsFlow() } returns networks
        networks.tryEmit(Unit) shouldBe true
    }

    @AfterEach
    fun unmock() = unmockkAll()

    @Test
    fun `several local changes within 5 s trigger one sync`() = scheduling {
        repeat(3) {
            localChanges.emit(Unit)
            advanceTimeBy(4.seconds)
        }
        syncs shouldBe 0

        advanceTimeBy(2.seconds)

        syncs shouldBe 1
    }

    @Test
    fun `turning pages waits for the reader to close`() = scheduling { scheduler ->
        scheduler.onReaderOpened()
        repeat(20) {
            localChanges.emit(Unit)
            advanceTimeBy(20.seconds)
        }
        syncs shouldBe 0

        scheduler.onReaderClosed()
        runCurrent()
        syncs shouldBe 1

        // Nothing is left to send
        advanceTimeBy(120.seconds)
        syncs shouldBe 1
    }

    @Test
    fun `a page left open for a minute is synced`() = scheduling { scheduler ->
        scheduler.onReaderOpened()
        localChanges.emit(Unit)

        advanceTimeBy(59.seconds)
        syncs shouldBe 0
        advanceTimeBy(2.seconds)
        syncs shouldBe 1
    }

    @Test
    fun `disabled service never syncs`() = scheduling { scheduler ->
        account.value = null
        runCurrent()

        scheduler.onAppForeground()
        localChanges.emit(Unit)
        remoteWrites.emit(Unit)
        advanceTimeBy(60.seconds)
        scheduler.onAppBackground()
        runCurrent()

        syncs shouldBe 0
        listeners shouldBe 0
        verify { SyncWorker.setupTask(context, isEnabled = false) }
        verify(exactly = 0) { SyncWorker.startNow(any()) }
    }

    @Test
    fun `the app coming to the foreground and other devices writing trigger a sync`() = scheduling { scheduler ->
        scheduler.onAppForeground()
        runCurrent()
        syncs shouldBe 1

        remoteWrites.emit(Unit)
        runCurrent()
        syncs shouldBe 2
    }

    @Test
    fun `the network coming back triggers a sync and listens again`() = scheduling { scheduler ->
        scheduler.onAppForeground()
        runCurrent()

        networks.emit(Unit)
        runCurrent()

        syncs shouldBe 2
        listeners shouldBe 1
    }

    @Test
    fun `realtime collection stops in background`() = scheduling { scheduler ->
        scheduler.onAppForeground()
        runCurrent()
        listeners shouldBe 1

        scheduler.onAppBackground()
        runCurrent()

        listeners shouldBe 0
        // The last changes are pushed even if the process dies
        verify(exactly = 1) { SyncWorker.startNow(context) }
    }

    @Test
    fun `a process started in the background doesn't sync by itself`() = scheduling {
        advanceTimeBy(60.seconds)

        syncs shouldBe 0
        verify { SyncWorker.setupTask(context, isEnabled = true) }
        verify(exactly = 0) { SyncWorker.startNow(any()) }
    }

    @Test
    fun `what happens during a sync triggers a single one after it`() = scheduling { scheduler ->
        syncDuration = 10.seconds
        scheduler.onAppForeground()
        advanceTimeBy(1.seconds)

        repeat(5) {
            remoteWrites.emit(Unit)
            advanceTimeBy(100.milliseconds)
        }
        advanceTimeBy(60.seconds)

        syncs shouldBe 2
    }

    @Test
    fun `having to sign in again only ends the listening`() = scheduling { scheduler ->
        remoteChanges = flow { throw SyncRemoteException(RemoteProblem.Unauthorized) }
        scheduler.onAppForeground()
        runCurrent()

        localChanges.emit(Unit)
        advanceTimeBy(6.seconds)

        syncs shouldBe 2
    }

    @Test
    fun `signing in starts it all`() = scheduling(signedIn = false) { scheduler ->
        scheduler.onAppForeground()
        runCurrent()
        syncs shouldBe 0

        account.value = SyncAccount(SupabaseConfig("https://other.example".toHttpUrl(), "key"), userId = "other")
        runCurrent()

        syncs shouldBe 1
        listeners shouldBe 1
    }

    @Test
    fun `what a first sync brings is completed once, when it has it all`() = scheduling {
        repeat(3) { count ->
            unfetchedManga.value = (0L..count).toSet()
            advanceTimeBy(9.seconds)
        }
        verify(exactly = 0) { LibraryUpdateWorker.fetchUnfetched(any()) }

        advanceTimeBy(2.seconds)
        verify(exactly = 1) { LibraryUpdateWorker.fetchUnfetched(context) }

        // Nothing is left to complete
        unfetchedManga.value = emptySet()
        advanceTimeBy(60.seconds)
        verify(exactly = 1) { LibraryUpdateWorker.fetchUnfetched(any()) }
    }

    private fun scheduling(signedIn: Boolean = true, test: suspend TestScope.(SyncScheduler) -> Unit) = runTest {
        if (!signedIn) account.value = null
        val connector = mockk<SyncConnector> { every { remoteChanges() } answers { remoteChanges } }
        val accountManager = mockk<SyncAccountManager> {
            every { account } returns this@SyncSchedulerTest.account
            coEvery { getConnector(any()) } returns connector
        }
        val store = mockk<SyncLocalStore> { every { localChanges() } returns localChanges }
        val runSync = mockk<RunSync> {
            coEvery { await(any()) } coAnswers {
                syncs++
                delay(syncDuration)
                null
            }
        }
        val getUnfetchedManga = mockk<GetUnfetchedManga> { every { subscribe() } returns unfetchedManga }
        val scheduler = SyncScheduler(context, backgroundScope, accountManager, store, runSync, getUnfetchedManga)
        scheduler.start()
        runCurrent()

        test(scheduler)
    }
}
