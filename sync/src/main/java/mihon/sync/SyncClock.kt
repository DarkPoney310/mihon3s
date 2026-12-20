package mihon.sync

import mihon.sync.model.Stamp
import java.util.concurrent.atomic.AtomicLong

/**
 * Stamps local changes after every stamp already seen, so a device whose wall clock is late doesn't lose its changes
 * to older ones from other devices.
 */
class SyncClock(
    private val deviceId: String,
    private val now: () -> Long,
) {
    private val last = AtomicLong()

    fun next(): Stamp = Stamp(last.updateAndGet { maxOf(now(), it + 1) }, deviceId)

    fun observe(remote: Stamp) {
        last.updateAndGet { maxOf(it, remote.millis) }
    }
}
