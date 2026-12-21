package mihon.telemetry

import android.content.Context

@Suppress("UNUSED_PARAMETER")
object TelemetryConfig {
    fun init(context: Context) = Unit

    fun setCrashlyticsEnabled(enabled: Boolean) = Unit

    fun recordException(throwable: Throwable) = Unit
}
