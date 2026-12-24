package com.github.monun.invcaptive.plugin

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ResetConfirmationsTest {
    @Test
    fun `confirmation requires a prior request and can only be used once`() {
        val confirmations = ResetConfirmations { 100 }
        assertFalse(confirmations.confirm("admin", "red", 1))
        confirmations.request("admin", "red", 1)
        assertTrue(confirmations.confirm("admin", "red", 1))
        assertFalse(confirmations.confirm("admin", "red", 1))
    }

    @Test
    fun `another sender or group cannot consume a confirmation`() {
        val confirmations = ResetConfirmations { 100 }
        confirmations.request("alice", "red", 1)
        assertFalse(confirmations.confirm("bob", "red", 1))
        assertFalse(confirmations.confirm("alice", "blue", 1))
    }

    @Test
    fun `expired requests and changed group revisions are rejected`() {
        var clock = 100L
        val confirmations = ResetConfirmations { clock }
        confirmations.request("admin", "red", 1)
        clock += 30_000
        assertFalse(confirmations.confirm("admin", "red", 1))
        confirmations.request("admin", "red", 1)
        assertFalse(confirmations.confirm("admin", "red", 2))
    }
}
