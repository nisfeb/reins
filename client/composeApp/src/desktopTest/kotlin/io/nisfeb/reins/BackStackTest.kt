package io.nisfeb.reins

import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.Screen
import io.nisfeb.reins.ui.afterBack
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackStackTest {
    private val session = Screen.Session(Sid("~zod", "0v1"), "~zod", "t")

    @Test
    fun backPopsToThePreviousScreen() {
        assertEquals(listOf(Screen.Devices), afterBack(listOf(Screen.Devices, session)))
        assertEquals(listOf(Screen.Devices, Screen.NewSession()),
            afterBack(listOf(Screen.Devices, Screen.NewSession(), Screen.NewProject)))
        assertEquals(listOf(Screen.Devices), afterBack(listOf(Screen.Devices, Screen.Tasks)))
    }

    @Test
    fun backAtHomeLeavesTheApp() {
        assertNull(afterBack(listOf(Screen.Devices)))
    }
}
