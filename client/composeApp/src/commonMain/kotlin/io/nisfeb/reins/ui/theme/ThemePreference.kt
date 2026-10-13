package io.nisfeb.reins.ui.theme

import io.nisfeb.reins.urbit.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-device override for the app's color scheme, as in talon. Three modes:
 * [Mode.System] follows the OS, [Mode.Light] forces the light scheme,
 * [Mode.Dark] forces the dark scheme. Not synced: it is a fact about the
 * device, not the person.
 */
interface ThemePreference {
    enum class Mode { System, Light, Dark }

    val mode: StateFlow<Mode>
    fun setMode(mode: Mode)
}

/** [ThemePreference] kept in the device's [Prefs]. */
class PrefsThemePreference(private val prefs: Prefs) : ThemePreference {
    private val _mode = MutableStateFlow(
        prefs.get(KEY)?.let { name -> ThemePreference.Mode.entries.firstOrNull { it.name == name } }
            ?: ThemePreference.Mode.System,
    )
    override val mode: StateFlow<ThemePreference.Mode> = _mode.asStateFlow()

    override fun setMode(mode: ThemePreference.Mode) {
        if (_mode.value == mode) return
        prefs.put(KEY, mode.name)
        _mode.value = mode
    }

    private companion object {
        const val KEY = "themeMode"
    }
}

/** Whether [mode] means dark, given whether the OS is dark. */
fun resolveDark(mode: ThemePreference.Mode, systemDark: Boolean): Boolean = when (mode) {
    ThemePreference.Mode.System -> systemDark
    ThemePreference.Mode.Light -> false
    ThemePreference.Mode.Dark -> true
}
