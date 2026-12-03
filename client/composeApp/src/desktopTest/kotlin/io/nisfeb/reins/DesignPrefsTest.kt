package io.nisfeb.reins

import io.nisfeb.reins.ui.theme.Design
import io.nisfeb.reins.ui.theme.DesignPrefs
import io.nisfeb.reins.ui.theme.Motion
import io.nisfeb.reins.ui.theme.RowDensity
import io.nisfeb.reins.urbit.MemoryPrefs
import org.junit.Test
import kotlin.test.assertEquals

/** Motion and density are kept per device and survive a restart; junk falls back to the defaults. */
class DesignPrefsTest {
    @Test
    fun keepsTheChoiceAcrossARestart() {
        val prefs = MemoryPrefs()
        assertEquals(Design(), DesignPrefs(prefs).design.value)
        DesignPrefs(prefs).set(Design(Motion.Off, RowDensity.Compact))
        assertEquals(Design(Motion.Off, RowDensity.Compact), DesignPrefs(prefs).design.value)
    }

    @Test
    fun anUnknownStoredValueIsTheDefault() {
        val prefs = MemoryPrefs()
        prefs.put("designMotion", "Wobbly")
        prefs.put("designDensity", "Compact")
        assertEquals(Design(Motion.Snappy, RowDensity.Compact), DesignPrefs(prefs).design.value)
    }
}
