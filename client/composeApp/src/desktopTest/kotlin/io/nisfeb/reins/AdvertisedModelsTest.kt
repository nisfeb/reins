package io.nisfeb.reins

import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.BUILTIN_MODELS
import io.nisfeb.reins.reins.claudeModels
import io.nisfeb.reins.reins.hostsDown
import io.nisfeb.reins.reins.mergeModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdvertisedModelsTest {
    private fun claude(meta: String) = listOf(AgentDesc("claude-code", "claude-code", "Claude Code", meta))

    @Test
    fun readsTheModelsFromClaudeCodesMeta() {
        val agents = claude("""{"accounts":["a"],"models":[{"id":"default","label":"Default"},{"id":"claude-fable-6","label":"Fable 6"},{"id":"","label":"x"},{"label":"y"}]}""")
        assertEquals(listOf("default" to "Default", "claude-fable-6" to "Fable 6"), claudeModels(agents))
        // an older harness lists none; bad meta reads as none
        assertNull(claudeModels(claude("""{"accounts":["a"]}""")))
        assertNull(claudeModels(claude("not json")))
        assertNull(claudeModels(null))
    }

    @Test
    fun mergesMachinesWithDefaultFirst() {
        val a = claude("""{"models":[{"id":"claude-fable-6","label":"Fable 6"},{"id":"default","label":"Default"}]}""")
        val b = claude("""{"models":[{"id":"claude-opus-6","label":"Opus 6"},{"id":"claude-fable-6","label":"Other"}]}""")
        assertEquals(listOf("default" to "Default", "claude-fable-6" to "Fable 6", "claude-opus-6" to "Opus 6"), mergeModels(listOf(a, b)))
        // none advertised: null, so the built-in list stands
        assertNull(mergeModels(listOf(claude("{}"))))
        assertEquals("default", BUILTIN_MODELS.first().first)
        assertEquals("Fable 5.2", BUILTIN_MODELS.first { it.first == "claude-fable-5-2" }.second)
    }

    @Test
    fun namesTheProjectHostsThatAreDown() {
        val agents = claude("""{"hosts":[{"root":"/home/x/mnt/brave","ssh":"j@box","up":false,"why":"/home/x/mnt/brave is not mounted (j@box)"},{"root":"/a","ssh":"b","up":true},{"root":"/c","ssh":"d"},{"root":"/e","ssh":"f","up":false}]}""")
        assertEquals(listOf("/home/x/mnt/brave is not mounted (j@box)", "/e is down (f)"), hostsDown(agents))
        assertEquals(emptyList(), hostsDown(claude("""{"accounts":["a"]}""")))
        assertEquals(emptyList(), hostsDown(null))
    }

    @Test
    fun readsWhatTheHarnessCanDo() {
        val f = io.nisfeb.reins.reins.harnessFeatures(claude("""{"features":["rollover","stop-task",3,"rewind"]}"""))
        assertEquals(setOf("rollover", "stop-task", "rewind"), f)
        // an older harness lists none, so nothing new is offered there
        assertEquals(emptySet(), io.nisfeb.reins.reins.harnessFeatures(claude("""{"accounts":["a"]}""")))
        assertEquals(emptySet(), io.nisfeb.reins.reins.harnessFeatures(null))
    }
}
