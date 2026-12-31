package cn.suiji.ledger

import org.junit.Assert.*
import org.junit.Test

class InputTest {
    private fun enter(keys: String) = keys.fold("", ::amountKey)

    @Test fun keypadConstrainsIncompleteExpressions() {
        assertEquals("0.35", enter("-+0..359"))
        assertEquals("7+0.25", enter("007-+.25"))
        assertEquals("1.20-3", enter("1.2.0-3"))
        assertEquals("", enter("12清⌫"))
        assertEquals(4700L, fen(enter("35+123⌫")))
        assertNull(fen(enter("12+")))
        assertEquals(24, enter("9".repeat(50)).length)
    }

    @Test fun serverAddressFeedback() {
        assertTrue(validServer(" https://ledger.example.com:8080/ "))
        listOf("https://", "http://host", "https://user@host", "https://host/x",
            "https://host?x=y", "https://host#frag").forEach { assertFalse(validServer(it)) }
    }
}
