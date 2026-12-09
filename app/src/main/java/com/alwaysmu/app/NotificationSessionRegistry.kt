package com.alwaysmu.app

internal class NotificationSessionRegistry<T> {

    internal data class Entry<T>(
        val notificationKey: String,
        val token: T,
    )

    private val entries = linkedMapOf<String, Entry<T>>()

    @Synchronized
    fun replace(activeEntries: Iterable<Entry<T>>) {
        entries.clear()
        activeEntries.forEach { entry ->
            if (entry.notificationKey.isNotBlank()) {
                entries[entry.notificationKey] = entry
            }
        }
    }

    @Synchronized
    fun upsert(notificationKey: String, token: T?) {
        if (notificationKey.isBlank()) return
        if (token == null) {
            entries.remove(notificationKey)
        } else {
            entries[notificationKey] = Entry(notificationKey, token)
        }
    }

    @Synchronized
    fun remove(notificationKey: String) {
        entries.remove(notificationKey)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun tokens(): List<T> = entries.values.map { it.token }.distinct()
}
