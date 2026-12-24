package com.github.monun.invcaptive.plugin

/** A confirmation belongs to one sender, one group and one revision, and expires after 30 seconds. */
class ResetConfirmations(private val now: () -> Long = System::currentTimeMillis) {
    private data class Request(val group: String, val revision: Long, val expires: Long)
    private val requests = mutableMapOf<String, Request>()

    fun request(sender: String, group: String, revision: Long) {
        requests.entries.removeIf { it.value.expires <= now() }
        requests[sender] = Request(group, revision, now() + 30_000)
    }

    fun confirm(sender: String, group: String, revision: Long): Boolean {
        val request = requests.remove(sender) ?: return false
        return request.group == group && request.revision == revision && now() < request.expires
    }
}
