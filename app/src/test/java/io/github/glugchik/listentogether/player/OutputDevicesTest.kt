package io.github.glugchik.listentogether.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutputDevicesTest {
    @Test
    fun `что показываем в списке`() {
        assertEquals(OutputDevice(1, "Этот телефон", OutputKind.PHONE), OutputDevices.classify(1, 2, "SM-A336B"))
        assertEquals(OutputDevice(2, "Galaxy Buds2", OutputKind.BLUETOOTH), OutputDevices.classify(2, 8, "Galaxy Buds2"))
        assertEquals(OutputDevice(3, "Проводные наушники", OutputKind.WIRED), OutputDevices.classify(3, 4, null))
        assertEquals("Bluetooth-устройство", OutputDevices.classify(4, 8, "  ")!!.name)
        assertNull(OutputDevices.classify(5, 1, "earpiece")) // динамик для звонков — не для музыки
        assertNull(OutputDevices.classify(6, 7, "SCO")) // Bluetooth-гарнитура в режиме звонка
    }

    @Test
    fun `без повторов, телефон в конце, автоматически - сначала Bluetooth`() {
        val list = OutputDevices.tidy(
            listOf(
                OutputDevice(1, "Этот телефон", OutputKind.PHONE),
                OutputDevice(2, "JBL Flip", OutputKind.BLUETOOTH),
                OutputDevice(3, "JBL Flip", OutputKind.BLUETOOTH),
                OutputDevice(4, "Проводные наушники", OutputKind.WIRED),
            ),
        )
        assertEquals(listOf("JBL Flip", "Проводные наушники", "Этот телефон"), list.map { it.name })
        assertEquals("JBL Flip", OutputDevices.automatic(list)!!.name)
        assertEquals("Этот телефон", OutputDevices.automatic(listOf(OutputDevice(1, "Этот телефон", OutputKind.PHONE)))!!.name)
    }
}
