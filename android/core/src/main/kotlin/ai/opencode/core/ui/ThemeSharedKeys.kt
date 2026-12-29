package ai.opencode.core.ui

import ai.opencode.core.sharing.SharedKey

/** Persisted Settings → Appearance choices. */
object ThemeSharedKeys {
    val appearanceMode = SharedKey.appStorage("appearance-mode", AppearanceMode.Islands)
    val appTheme = SharedKey.appStorage("appearance-palette", AppTheme.Myoc)

    /** System / Light / Dark override; [AppearanceColorScheme.System] by default. */
    val appearanceColorScheme = SharedKey.appStorage("appearance-color-scheme", AppearanceColorScheme.System)
}
