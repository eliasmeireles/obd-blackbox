package io.github.eliasmeireles.obdblackbox.data.elm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowRotationTest {
    private val frame = Elm327(FakeElm())
    private val rotation = SlowRotation(frame::singleFrame)
    private val slow = listOf(0x04, 0x05, 0x06, 0x07, 0x0E, 0x0F, 0x15, 0x2F, 0x42, 0x03, 0x1F, 0x33, 0x45, 0x47, 0x4A)

    @Test fun `every turn fits one frame and a lap asks every pid`() {
        val turns = List(7) { rotation.next(slow, 3, it * 230L) }
        assertTrue(turns.all { it.size in 1..3 && it.distinct() == it && frame.singleFrame(it) })
        assertEquals(slow.toSet(), turns.flatten().toSet())
    }

    @Test fun `rare pids are asked at once and then every 30 seconds`() {
        val asked = (0L..61_000L step 230).filter { now -> 0x33 in rotation.next(slow, 3, now) }
        assertEquals(3, asked.size)
        assertEquals(0L, asked.first())
        assertTrue(asked.zipWithNext { a, b -> b - a }.all { it in 30_000L..30_300L })
    }

    @Test fun `several rare pids do not stop the rotation`() {
        val turns = List(3) { rotation.next(listOf(0x04, 0x05, 0x33, 0x46, 0xA6), 3, it * 230L) }
        assertEquals(listOf(0x33, 0x04, 0x05), turns[0])
        assertEquals(listOf(0x46, 0x04, 0x05), turns[1])
        assertEquals(listOf(0xA6), turns[2])
        assertEquals(listOf(0xA6), SlowRotation(frame::singleFrame).next(listOf(0xA6), 3, 0))
    }

    @Test fun `a rare value stays until the next reading and then expires`() {
        rotation.next(slow, 3, 0)
        rotation.store(0x33, intArrayOf(92), 0)
        rotation.store(0x05, intArrayOf(120), 0)
        for (now in 230L..59_000L step 230) rotation.next(slow, 3, now)
        assertArrayEquals(intArrayOf(92), rotation.value(0x33, 59_000))
        assertNull(rotation.value(0x05, 59_000))
        assertNull(rotation.value(0x33, 60_001))
    }

    @Test fun `one pid per request keeps values for a whole slow lap`() {
        val cycleMs = 730L
        val asked = mutableSetOf<Int>()
        for (cycle in 0 until 60) {
            val now = cycle * cycleMs
            rotation.next(slow, 1, now).forEach { rotation.store(it, intArrayOf(1), now); asked += it }
            asked.forEach { assertTrue("%02X at $now".format(it), rotation.value(it, now) != null) }
        }
        assertEquals(slow.toSet(), asked)
    }

    @Test fun `clear asks everything again`() {
        rotation.next(slow, 3, 0)
        rotation.store(0x33, intArrayOf(92), 0)
        rotation.clear()
        assertNull(rotation.value(0x33, 1))
        assertTrue(0x33 in rotation.next(slow, 3, 1))
    }
}
