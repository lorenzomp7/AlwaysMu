package com.alwaysmu.app

/**
 * Pianificatore dei test: i compiti scattano solo con [advanceBy], per scadenza e poi per ordine
 * di inserimento; i compiti postati da un compito già scaduti scattano nello stesso [advanceBy].
 */
class ScriptedScheduler(private val clock: FakeClock) : Scheduler {

    private class Task(val token: Any, val dueAt: Long, val order: Long, val block: () -> Unit)

    private val tasks = mutableListOf<Task>()
    private var counter = 0L

    override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) {
        tasks.add(Task(token, clock.now + delayMs, counter++, block))
    }

    override fun cancel(token: Any) {
        tasks.removeAll { it.token === token }
    }

    fun pendingCount(token: Any): Int = tasks.count { it.token === token }

    fun advanceBy(ms: Long) {
        val target = clock.now + ms
        while (true) {
            val next = tasks.filter { it.dueAt <= target }
                .minWithOrNull(compareBy<Task>({ it.dueAt }, { it.order })) ?: break
            tasks.remove(next)
            if (next.dueAt > clock.now) clock.now = next.dueAt
            next.block()
        }
        clock.now = target
    }
}
