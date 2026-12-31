package cn.suiji.ledger

import org.junit.Assert.*
import org.junit.Test

class MoneyTest {
    @Test fun exactCents() {
        assertEquals(4700L, fen("35+12"))
        assertEquals(1L, fen("0.10+0.20-0.29"))
        assertEquals("123.45", decimal(12345))
        assertNull(fen("2.005"))
        assertNull(fen("1-2"))
        assertNull(fen("1++1"))
        assertNull(fen("9".repeat(70)))
    }
}
