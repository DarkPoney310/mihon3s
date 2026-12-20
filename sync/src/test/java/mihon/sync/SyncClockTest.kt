package mihon.sync

import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import mihon.sync.model.Stamp
import org.junit.jupiter.api.Test

class SyncClockTest {

    @Test
    fun `next follows the wall clock`() {
        SyncClock("a") { 1_000L }.next() shouldBe Stamp(1_000L, "a")
    }

    @Test
    fun `next is monotonic even if the wall clock goes back`() {
        var now = 1_000L
        val clock = SyncClock("a") { now }

        val first = clock.next()
        now = 500L

        clock.next() shouldBeGreaterThan first
    }

    @Test
    fun `observe pushes the clock past a remote stamp`() {
        val clock = SyncClock("a") { 1_000L }

        clock.observe(Stamp(5_000L, "b"))

        clock.next().millis shouldBe 5_001L
    }

    @Test
    fun `observing an older stamp does not move the clock back`() {
        val clock = SyncClock("a") { 1_000L }
        clock.observe(Stamp(5_000L, "b"))

        clock.observe(Stamp(2_000L, "c"))

        clock.next().millis shouldBe 5_001L
    }

    @Test
    fun `the later stamp wins whatever the device`() {
        Stamp(11, "b") shouldBeGreaterThan Stamp(10, "a")
    }

    @Test
    fun `on equal millis the smaller device id wins`() {
        Stamp(10, "a") shouldBeGreaterThan Stamp(10, "b")
    }
}
