package ai.opencode.core.ui

import ai.opencode.core.sharing.SharedKey

/**
 * Settings → Appearance's persisted choices, same names and defaults. Mutate only from the Settings
 * reducer.
 */
object ThemeSharedKeys {
    /** The chosen theme; [AppTheme.Islands] by default. */
    val appTheme = SharedKey.appStorage("appearance-theme", AppTheme.Islands)

    /** System / Light / Dark override; [AppearanceColorScheme.System] by default. */
    val appearanceColorScheme = SharedKey.appStorage("appearance-color-scheme", AppearanceColorScheme.System)
}
