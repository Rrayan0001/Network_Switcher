package com.network_switcher

/** Main-thread only. No request survives process death or a newer tap. */
internal class PendingSwitch {
    class Ticket(val started: Long)
    private var current: Ticket? = null

    fun begin(now: Long) = Ticket(now).also { current = it }
    fun valid(ticket: Ticket, now: Long) = current === ticket && now - ticket.started in 0L until 45_000L
    fun consume(ticket: Ticket, now: Long): Boolean {
        if (!valid(ticket, now)) return false
        clear()
        return true
    }
    fun cancel(ticket: Ticket) { if (current === ticket) clear() }
    fun clear() { current = null }
}
