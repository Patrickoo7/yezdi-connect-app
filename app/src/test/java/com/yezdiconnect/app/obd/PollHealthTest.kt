package com.yezdiconnect.app.obd

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollHealthTest {
    @Test fun `gives up only after three timeouts in a row`() {
        val h = PollHealth()
        assertFalse(h.onTimeout())
        assertFalse(h.onTimeout())
        h.onAnswer() // a reply in between resets the count
        assertFalse(h.onTimeout())
        assertFalse(h.onTimeout())
        assertTrue(h.onTimeout())
    }

    @Test fun `stale after three empty cycles, fresh again on any answer`() {
        val h = PollHealth()
        repeat(2) { h.onCycle(answers = 0, expectAnswers = true) }
        assertFalse(h.stale)
        h.onCycle(answers = 0, expectAnswers = true)
        assertTrue(h.stale)
        h.onCycle(answers = 2, expectAnswers = true)
        assertFalse(h.stale)
    }

    @Test fun `never stale when there is nothing to poll`() {
        val h = PollHealth()
        repeat(5) { h.onCycle(answers = 0, expectAnswers = false) }
        assertFalse(h.stale)
    }
}
