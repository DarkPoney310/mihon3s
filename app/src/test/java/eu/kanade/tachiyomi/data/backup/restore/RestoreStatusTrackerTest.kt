package eu.kanade.tachiyomi.data.backup.restore

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class RestoreStatusTrackerTest {

    @Test
    fun `a restore starts shown, even if the previous one was hidden`() {
        val tracker = RestoreStatusTracker()
        tracker.start()
        tracker.hide()

        tracker.start()

        tracker.status.value.shouldBeInstanceOf<RestoreStatus.Running>()
        tracker.isHidden.value shouldBe false
    }

    @Test
    fun `progress only changes a running restore`() {
        val tracker = RestoreStatusTracker()
        tracker.start()
        tracker.update { it.copy(done = 3, total = 10, entriesDone = 2, entriesTotal = 8) }

        val running = tracker.status.value.shouldBeInstanceOf<RestoreStatus.Running>()
        running.done shouldBe 3
        running.entriesDone shouldBe 2

        tracker.complete(durationMs = 1000, entriesRestored = 8, errorCount = 0, errorLog = null)
        tracker.update { it.copy(done = 9) }

        tracker.status.value shouldBe RestoreStatus.Completed(1000, 8, 0, null)
    }

    @Test
    fun `nothing is shown before a restore`() {
        val tracker = RestoreStatusTracker()
        tracker.update { it.copy(done = 1) }

        tracker.status.value shouldBe null
    }

    @Test
    fun `seeing how it ended clears it and shows the next one`() {
        val tracker = RestoreStatusTracker()
        tracker.start()
        tracker.hide()
        tracker.fail("Canceled restore")

        tracker.dismiss()

        tracker.status.value shouldBe null
        tracker.isHidden.value shouldBe false
    }

    @Test
    fun `a running restore can't be dismissed, only hidden`() {
        val tracker = RestoreStatusTracker()
        tracker.start()

        tracker.dismiss()

        tracker.status.value.shouldBeInstanceOf<RestoreStatus.Running>()
    }
}
