package ai.opencode.feature.settings

import ai.opencode.core.R as CoreR
import ai.opencode.core.dependencies.withDependencies
import ai.opencode.core.haptics.HapticsClient
import ai.opencode.core.sharing.SharedKeys
import ai.opencode.core.sharing.SharedStore
import ai.opencode.core.sharing.TranscriptVerbosity
import ai.opencode.core.store.TestStore
import ai.opencode.core.strings.StringsClient
import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.AppearanceColorScheme
import ai.opencode.core.ui.AppearanceMode
import ai.opencode.core.ui.ThemeSharedKeys
import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Home's `.settings(…)` actions are [HomeSettingsFeature]'s here, so that reducer is driven. */
class ThemePaletteTests {
    @get:Rule val isolation = TestIsolationRule()

    @Test fun appearanceSettingsActionsPersistViaSharedAndPlaySelectionHaptic() = runTest {
        val recordedHaptics = HapticsRecorder()
        val shared = SettingsTestShared()
        val server = OpenCodeServer(url = "http://localhost:9", username = "", password = "")
        val store = TestStore(HomeSettingsFeature.State(server = server), HomeSettingsFeature(), this) {
            this[SharedStore] = shared.store
            this[HapticsClient] = recordedHaptics.client
        }
        shared.set(ThemeSharedKeys.appTheme, AppTheme.System)
        shared.set(ThemeSharedKeys.appearanceColorScheme, AppearanceColorScheme.System)
        shared.set(SharedKeys.returnKeySends, true)

        store.send(HomeSettingsFeature.Action.AppThemeChanged(AppTheme.TokyoNight))
        assertEquals(AppTheme.TokyoNight, shared.get(ThemeSharedKeys.appTheme))
        assertEquals(listOf("selection"), recordedHaptics.value)

        // Sending the same theme is a quiet no-op.
        store.send(HomeSettingsFeature.Action.AppThemeChanged(AppTheme.TokyoNight))
        assertEquals(listOf("selection"), recordedHaptics.value)

        store.send(HomeSettingsFeature.Action.AppearanceColorSchemeChanged(AppearanceColorScheme.Dark))
        assertEquals(AppearanceColorScheme.Dark, shared.get(ThemeSharedKeys.appearanceColorScheme))
        assertEquals(listOf("selection", "selection"), recordedHaptics.value)

        // Sending the same color scheme is a quiet no-op.
        store.send(HomeSettingsFeature.Action.AppearanceColorSchemeChanged(AppearanceColorScheme.Dark))
        assertEquals(listOf("selection", "selection"), recordedHaptics.value)

        store.send(HomeSettingsFeature.Action.ReturnKeySendsChanged(false))
        assertFalse(shared.get(SharedKeys.returnKeySends))
        store.send(HomeSettingsFeature.Action.ReturnKeySendsChanged(false))
        assertFalse(shared.get(SharedKeys.returnKeySends))
        store.send(HomeSettingsFeature.Action.ReturnKeySendsChanged(true))
        assertTrue(shared.get(SharedKeys.returnKeySends))

        assertFalse(shared.get(SharedKeys.showThinking))
        store.send(HomeSettingsFeature.Action.ShowThinkingChanged(true))
        assertTrue(shared.get(SharedKeys.showThinking))

        assertEquals(TranscriptVerbosity.Low, shared.get(SharedKeys.transcriptVerbosity))
        store.send(HomeSettingsFeature.Action.TranscriptVerbosityChanged(TranscriptVerbosity.High))
        assertEquals(TranscriptVerbosity.High, shared.get(SharedKeys.transcriptVerbosity))
        store.finish()
    }

    @Test fun themesMatchingFindsAThemeByNameOrId() {
        assertEquals(AppTheme.entries, themesMatching(" "))
        assertEquals(listOf(AppTheme.Gruvbox), themesMatching("GRUV"))
        assertEquals(listOf(AppTheme.RosePine), themesMatching("rose"))
        assertEquals(listOf(AppTheme.TokyoNight), themesMatching("tokyonight"))
        assertEquals(emptyList<AppTheme>(), themesMatching("no such theme"))
    }

    @Test fun freshStorageDefaultsToIslandsModeWithMyocColorsAndSystemAppearance() {
        val shared = SettingsTestShared()
        assertEquals(AppearanceMode.Islands, shared.get(ThemeSharedKeys.appearanceMode))
        assertEquals(AppTheme.Myoc, shared.get(ThemeSharedKeys.appTheme))
        assertEquals(AppearanceColorScheme.System, shared.get(ThemeSharedKeys.appearanceColorScheme))
    }

    @Test fun savedThemeRawValuesStillDecodeToTheirThemes() {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
        for ((raw, theme) in listOf(
            "oc-2" to AppTheme.OpenCode,
            "system" to AppTheme.System,
            "tokyonight" to AppTheme.TokyoNight,
        )) {
            assertEquals(theme, json.decodeFromString(ThemeSharedKeys.appTheme.serializer, "\"$raw\""))
            assertEquals("\"$raw\"", json.encodeToString(ThemeSharedKeys.appTheme.serializer, theme))
        }

        val shared = SettingsTestShared()
        for (theme in listOf(AppTheme.OpenCode, AppTheme.System, AppTheme.TokyoNight)) {
            shared.set(ThemeSharedKeys.appTheme, theme)
            assertEquals(theme, shared.get(ThemeSharedKeys.appTheme))
        }
    }

    @Test fun changingModePreservesPaletteAndBrightnessAndOnlyPlaysSelectionOnChange() = runTest {
        val recordedHaptics = HapticsRecorder()
        val shared = SettingsTestShared()
        val server = OpenCodeServer(url = "http://localhost:9", username = "", password = "")
        val store = TestStore(HomeSettingsFeature.State(server = server), HomeSettingsFeature(), this) {
            this[SharedStore] = shared.store
            this[HapticsClient] = recordedHaptics.client
        }
        shared.set(ThemeSharedKeys.appTheme, AppTheme.TokyoNight)
        shared.set(ThemeSharedKeys.appearanceColorScheme, AppearanceColorScheme.Dark)
        store.send(HomeSettingsFeature.Action.AppearanceModeChanged(AppearanceMode.Native))
        store.send(HomeSettingsFeature.Action.AppearanceModeChanged(AppearanceMode.Native))
        assertEquals(AppearanceMode.Native, shared.get(ThemeSharedKeys.appearanceMode))
        assertEquals(AppTheme.TokyoNight, shared.get(ThemeSharedKeys.appTheme))
        assertEquals(AppearanceColorScheme.Dark, shared.get(ThemeSharedKeys.appearanceColorScheme))
        assertEquals(listOf("selection"), recordedHaptics.value)

        store.send(HomeSettingsFeature.Action.AppThemeChanged(AppTheme.Myoc))
        store.send(HomeSettingsFeature.Action.AppearanceColorSchemeChanged(AppearanceColorScheme.Light))
        assertEquals(AppearanceMode.Native, shared.get(ThemeSharedKeys.appearanceMode))
        store.send(HomeSettingsFeature.Action.AppearanceModeChanged(AppearanceMode.Islands))
        store.send(HomeSettingsFeature.Action.AppThemeChanged(AppTheme.System))
        assertEquals(AppearanceMode.Islands, shared.get(ThemeSharedKeys.appearanceMode))
        assertEquals(AppTheme.System, shared.get(ThemeSharedKeys.appTheme))
        assertEquals(AppearanceColorScheme.Light, shared.get(ThemeSharedKeys.appearanceColorScheme))
        store.finish()
    }

    @Test fun modeNamesAreExcludedFromThemeSearch() {
        assertEquals(listOf(AppTheme.Myoc), themesMatching("MYOC"))
        assertTrue(themesMatching("islands").isEmpty())
        assertTrue(themesMatching("native").isEmpty())
        for (title in listOf("孤岛", "孤島")) {
            val strings = StringsClient(
                string = { id, _ ->
                    when (id) {
                        CoreR.string.core_appearance_mode_islands_title -> title
                        CoreR.string.core_theme_system_title -> "System"
                        else -> ""
                    }
                },
                plural = { _, _, _ -> "" },
            )
            withDependencies({ this[StringsClient] = strings }) {
                assertEquals(title, AppearanceMode.Islands.title)
                assertTrue(themesMatching(title).isEmpty())
            }
        }
    }
}
