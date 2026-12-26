package ai.opencode.feature.drawer

import ai.opencode.feature.drawer.HomeFeature.State
import ai.opencode.feature.settings.AppUpdateState
import ai.opencode.feature.settings.UpdateStep

/* What `AppFeature` does to a Home it builds or replaces. */

/**
 * A switch made from Settings stays in Settings: the new server's Home opens Settings where
 * [previous] had it, told about this Home's connection, so the connection card shows the new server
 * arrive.
 */
fun State.keepingSettings(previous: State?): State {
    val settings = previous?.settings ?: return this
    // Replacing Home cancels its child effects, including any pending update or install request.
    val update = when (val current = settings.appUpdate) {
        AppUpdateState.Checking -> AppUpdateState.Idle
        is AppUpdateState.Available -> if (current.step == UpdateStep.Offer) current else AppUpdateState.Idle
        else -> current
    }
    return presentingSettings(settings.copy(appUpdate = update))
}
