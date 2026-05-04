package com.meshchat.android.service

/**
 * In-memory store for tracking seen message IDs.
 * Used for deduplication of messages across the mesh.
 * Bounded to prevent memory growth.
 */
class SeenMessageStore(private val capacity: Int = 10_000) {

    private val seen = LinkedHashSet<String>()

    @Synchronized
    fun hasSeen(messageID: String): Boolean {
        return seen.contains(messageID)
    }

    @Synchronized
    fun markSeen(messageID: String): Boolean {
        if (seen.contains(messageID)) return false
        if (seen.size >= capacity) {
            val it = seen.iterator()
            if (it.hasNext()) { it.next(); it.remove() }
        }
        seen.add(messageID)
        return true
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }

    val size: Int get() = seen.size
}
