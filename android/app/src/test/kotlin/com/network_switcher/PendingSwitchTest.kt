package com.network_switcher

import org.junit.Assert.*
import org.junit.Test

class PendingSwitchTest {
    private val pending = PendingSwitch()

    @Test fun repeatedCallbacksSwitchOnlyOnce() {
        val ticket = pending.begin(100)
        assertTrue(pending.consume(ticket, 45_099))
        assertFalse(pending.consume(ticket, 45_099))
    }

    @Test fun expiryAndBackPreventLaterSwitching() {
        val expired = pending.begin(100)
        assertFalse(pending.consume(expired, 45_100))
        val cancelled = pending.begin(50_000)
        pending.cancel(cancelled)
        assertFalse(pending.consume(cancelled, 50_001))
    }

    @Test fun newTapSupersedesOldTapEvenWithinSameMillisecond() {
        val first = pending.begin(20)
        val latest = pending.begin(20)
        assertFalse(pending.consume(first, 100))
        pending.cancel(first)
        assertTrue(pending.consume(latest, 100))
    }
}
