package io.extend.android.core.storage

import io.extend.android.core.protocol.ExtendEndpoint

enum class ThemePreference {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class ScalingMode {
    FIT,
    FILL,
}

enum class OrientationPreference {
    AUTO,
    LANDSCAPE,
    PORTRAIT,
}

data class AppPreferences(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val defaultScaling: ScalingMode = ScalingMode.FIT,
    val defaultOrientation: OrientationPreference = OrientationPreference.AUTO,
    val showDiagnosticsOnStart: Boolean = false,
    val keepScreenAwake: Boolean = true,
    val preferHardwareH264: Boolean = true,
)

/**
 * Connection history metadata. Intentionally contains NO one-time pairing codes or secrets.
 */
data class ConnectionHistoryEntry(
    val host: String,
    val port: Int,
    val lastConnectedAtMs: Long,
    val lastResolution: String? = null,
) {
    val endpoint: ExtendEndpoint get() = ExtendEndpoint(host = host, port = port)
    val id: String get() = "$host:$port"
}
