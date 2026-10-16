package io.nisfeb.reins

import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.idempotentPoke
import io.nisfeb.reins.reins.setModel
import io.nisfeb.reins.ui.quietModelSwitch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The model chip switches through the desk's %set-model (protocol 13) where both desks can. */
class SetModelTest {
    @Test
    fun theWireShapeIsSetModel() {
        val o = setModel(Sid("~zod", "0v1"), "opus")
        assertEquals(JsonPrimitive("set-model"), o["action"])
        assertEquals(JsonPrimitive("opus"), o["model"])
        // retrying it is harmless, like set-mode
        assertTrue(idempotentPoke("reins", "reins-do", buildJsonObject { put("command", o) }))
    }

    @Test
    fun aQuietSwitchNeedsOurDeskAndTheHostsOnProtocol13() {
        assertTrue(quietModelSwitch(13, 13, hostIsUs = false))
        assertTrue(quietModelSwitch(14, null, hostIsUs = true))     // our own machine: only our desk counts
        assertFalse(quietModelSwitch(13, 12, hostIsUs = false))     // an older host would nack it
        assertFalse(quietModelSwitch(12, 13, hostIsUs = false))     // an older desk of ours too
        assertFalse(quietModelSwitch(null, 13, hostIsUs = false))   // unknown counts as too old
        assertFalse(quietModelSwitch(13, null, hostIsUs = false))
    }
}
