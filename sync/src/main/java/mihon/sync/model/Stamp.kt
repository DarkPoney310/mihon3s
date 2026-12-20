package mihon.sync.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/** When and where a value was last changed. The greatest stamp wins a merge. */
@Serializable
data class Stamp(
    @ProtoNumber(1) val millis: Long,
    @ProtoNumber(2) val deviceId: String,
) : Comparable<Stamp> {

    // Ties go to the smaller device ID so that every device settles them the same way
    override fun compareTo(other: Stamp): Int =
        compareValuesBy(this, other, Stamp::millis).takeIf { it != 0 }
            ?: other.deviceId.compareTo(deviceId)
}

@Serializable
data class Stamped<T>(
    @ProtoNumber(1) val value: T,
    @ProtoNumber(2) val at: Stamp,
)
