package cn.suiji.ledger

import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class PoliciesTest {
    @Test fun quietBoundaries() {
        assertTrue(quietAt(LocalTime.of(8,29,59)))
        assertFalse(quietAt(LocalTime.of(8,30)))
        assertFalse(quietAt(LocalTime.of(22,29,59)))
        assertTrue(quietAt(LocalTime.of(22,30)))
        assertTrue(quietAt(LocalTime.MIDNIGHT))
    }

    @Test fun preserveUncertainSubmissions() {
        listOf(401,408,429,500,502,503,504).forEach {assertFalse(canDismissSubmission(it))}
        listOf(400,404,409,413,422).forEach {assertTrue(canDismissSubmission(it))}
    }
}
