package io.nisfeb.reins

import androidx.compose.ui.input.key.Key
import io.nisfeb.reins.ui.KeyChord
import io.nisfeb.reins.ui.KeyCommand
import io.nisfeb.reins.ui.Keymap
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeymapTest {

    @Test
    fun defaultsCoverEveryCommand() {
        val km = Keymap.defaults()
        for (cmd in KeyCommand.entries) {
            assertTrue(km.chordFor(cmd) != null, "missing default for $cmd")
        }
    }

    @Test
    fun defaultChordsAreTheExpectedBindings() {
        val km = Keymap.defaults()
        assertEquals(KeyChord(Key.N, ctrl = true), km.chordFor(KeyCommand.NewSession))
        assertEquals(KeyChord(Key.N, ctrl = true, shift = true), km.chordFor(KeyCommand.NewProject))
        assertEquals(KeyChord(Key.W, ctrl = true), km.chordFor(KeyCommand.ClosePane))
        assertEquals(KeyChord(Key.RightBracket, ctrl = true), km.chordFor(KeyCommand.NextPane))
        assertEquals(KeyChord(Key.LeftBracket, ctrl = true), km.chordFor(KeyCommand.PrevPane))
        assertEquals(KeyChord(Key.RightBracket, ctrl = true, shift = true), km.chordFor(KeyCommand.NextTab))
        assertEquals(KeyChord(Key.LeftBracket, ctrl = true, shift = true), km.chordFor(KeyCommand.PrevTab))
        assertEquals(KeyChord(Key.J, ctrl = true), km.chordFor(KeyCommand.JumpWaiting))
        assertEquals(KeyChord(Key.L, ctrl = true), km.chordFor(KeyCommand.FocusComposer))
        assertEquals(KeyChord(Key.F, ctrl = true), km.chordFor(KeyCommand.OpenSearch))
        assertEquals(KeyChord(Key.Period, ctrl = true), km.chordFor(KeyCommand.StopTurn))
    }

    @Test
    fun chordLabelFormatsModifiersInOrder() {
        assertEquals("Ctrl+N", KeyChord(Key.N, ctrl = true).label)
        assertEquals("Ctrl+Shift+N", KeyChord(Key.N, ctrl = true, shift = true).label)
        assertEquals("Ctrl+]", KeyChord(Key.RightBracket, ctrl = true).label)
        assertEquals("Ctrl+[", KeyChord(Key.LeftBracket, ctrl = true).label)
        assertEquals("Ctrl+.", KeyChord(Key.Period, ctrl = true).label)
        assertEquals("Alt+A", KeyChord(Key.A, alt = true).label)
    }

    @Test
    fun rebindingOverridesTheDefault() {
        val km = Keymap.defaults().rebind(KeyCommand.NewSession, KeyChord(Key.T, ctrl = true))
        assertEquals(KeyChord(Key.T, ctrl = true), km.chordFor(KeyCommand.NewSession))
        // others untouched
        assertEquals(KeyChord(Key.W, ctrl = true), km.chordFor(KeyCommand.ClosePane))
    }

    @Test
    fun resetRestoresOneCommandsDefault() {
        val km = Keymap.defaults()
            .rebind(KeyCommand.NewSession, KeyChord(Key.T, ctrl = true))
            .reset(KeyCommand.NewSession)
        assertEquals(KeyChord(Key.N, ctrl = true), km.chordFor(KeyCommand.NewSession))
    }

    @Test
    fun roundTripsThroughPrefsString() {
        val km = Keymap.defaults()
            .rebind(KeyCommand.NewSession, KeyChord(Key.T, ctrl = true, shift = true))
            .rebind(KeyCommand.OpenSearch, KeyChord(Key.Slash, ctrl = true))
        val restored = Keymap.parse(km.serialize())
        assertEquals(km.bindings, restored.bindings)
        assertEquals(KeyChord(Key.T, ctrl = true, shift = true), restored.chordFor(KeyCommand.NewSession))
        assertEquals(KeyChord(Key.Slash, ctrl = true), restored.chordFor(KeyCommand.OpenSearch))
    }

    @Test
    fun parseOfNullOrBlankGivesDefaults() {
        assertEquals(Keymap.defaults().bindings, Keymap.parse(null).bindings)
        assertEquals(Keymap.defaults().bindings, Keymap.parse("").bindings)
    }

    @Test
    fun parseFillsMissingCommandsFromDefaults() {
        // a stored string that only mentions one command still yields a full map
        val stored = Keymap.defaults().rebind(KeyCommand.StopTurn, KeyChord(Key.K, ctrl = true)).serialize()
        val restored = Keymap.parse(stored)
        for (cmd in KeyCommand.entries) assertTrue(restored.chordFor(cmd) != null)
        assertEquals(KeyChord(Key.K, ctrl = true), restored.chordFor(KeyCommand.StopTurn))
    }

    @Test
    fun matchMapsAChordInputToItsCommand() {
        val km = Keymap.defaults()
        assertEquals(KeyCommand.NewSession, km.match(KeyChord(Key.N, ctrl = true)))
        assertEquals(KeyCommand.NewProject, km.match(KeyChord(Key.N, ctrl = true, shift = true)))
        assertEquals(KeyCommand.StopTurn, km.match(KeyChord(Key.Period, ctrl = true)))
        // an unbound chord maps to nothing
        assertNull(km.match(KeyChord(Key.Q, ctrl = true)))
        // modifiers must match exactly: Ctrl+N is not Ctrl+Shift+N
        assertNull(km.match(KeyChord(Key.N, ctrl = true, alt = true)))
    }

    @Test
    fun conflictsDetectTwoCommandsOnOneChord() {
        val clean = Keymap.defaults()
        assertTrue(clean.conflicts().isEmpty())
        // bind OpenSearch to the same chord as NewSession (Ctrl+N)
        val clashing = clean.rebind(KeyCommand.OpenSearch, KeyChord(Key.N, ctrl = true))
        val conflicts = clashing.conflicts()
        assertTrue(conflicts.isNotEmpty())
        val clash = conflicts.getValue(KeyChord(Key.N, ctrl = true))
        assertTrue(KeyCommand.NewSession in clash)
        assertTrue(KeyCommand.OpenSearch in clash)
    }

    @Test
    fun conflictWithChecksASingleChordAgainstTheMap() {
        val km = Keymap.defaults()
        // Ctrl+N already belongs to NewSession; proposing it for OpenSearch conflicts
        assertEquals(KeyCommand.NewSession, km.conflictWith(KeyCommand.OpenSearch, KeyChord(Key.N, ctrl = true)))
        // rebinding NewSession to a free chord is fine
        assertNull(km.conflictWith(KeyCommand.NewSession, KeyChord(Key.Q, ctrl = true)))
        // rebinding a command to its own current chord is not a conflict
        assertNull(km.conflictWith(KeyCommand.NewSession, KeyChord(Key.N, ctrl = true)))
    }
}
