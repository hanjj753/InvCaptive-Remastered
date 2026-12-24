package com.github.monun.invcaptive.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class UpdateCheckerTest {
    @ParameterizedTest
    @CsvSource(
        "1.0.1, 1.0.0",
        "1.1.0, 1.0.10",
        "2.0.0, 1.99.99",
        "1.0.10, 1.0.2",
        "1.0.0, 1.0.0-a2",
        "1.1.0-a10, 1.1.0-a2",
        "v1.0.1, 1.0.0"
    )
    fun `new fork releases compare numerically and final releases supersede alphas`(newer: String, older: String) {
        assertTrue(UpdateChecker.compareVersions(newer, older) > 0)
        assertTrue(UpdateChecker.compareVersions(older, newer) < 0)
    }

    @ParameterizedTest
    @CsvSource(
        "v1.0.0, 1.0.0",
        "V1.0.0, 1.0.0",
        "v1.1.0-a1, 1.1.0-a1"
    )
    fun `release tag prefixes match the embedded plugin version`(tag: String, version: String) {
        assertEquals(0, UpdateChecker.compareVersions(tag, version))
    }
}
