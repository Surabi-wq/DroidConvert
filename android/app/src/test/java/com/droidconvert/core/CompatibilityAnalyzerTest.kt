package com.droidconvert.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CompatibilityAnalyzerTest {
    @Test fun completeMatchingEvidenceIsCompatible() {
        val result = CompatibilityAnalyzer.analyze(
            ApkRequirements(26, setOf("arm64-v8a"), setOf("camera"), false),
            RuntimeFacts(35, setOf("arm64-v8a"), setOf("camera", "gps"), true)
        )
        assertEquals(CompatibilityStatus.COMPATIBLE, result.status)
    }

    @Test fun lowerRuntimeApiIsIncompatible() {
        val result = CompatibilityAnalyzer.analyze(
            ApkRequirements(34, setOf("arm64-v8a"), emptySet(), false),
            RuntimeFacts(30, setOf("arm64-v8a"), emptySet(), true)
        )
        assertEquals(CompatibilityStatus.INCOMPATIBLE, result.status)
    }

    @Test fun absentEvidenceIsUnknown() {
        val result = CompatibilityAnalyzer.analyze(
            ApkRequirements(null, null, null, null),
            RuntimeFacts(null, null, null, null)
        )
        assertEquals(CompatibilityStatus.UNKNOWN, result.status)
    }

    @Test fun partialEvidenceDoesNotProduceFalseCompatibleResult() {
        val result = CompatibilityAnalyzer.analyze(
            ApkRequirements(26, setOf("arm64-v8a"), emptySet(), null),
            RuntimeFacts(35, setOf("arm64-v8a"), emptySet(), true)
        )
        assertEquals(CompatibilityStatus.PARTIALLY_COMPATIBLE, result.status)
    }

    @Test fun knownAbiConflictRemainsIncompatibleWithOtherUnknownEvidence() {
        val result = CompatibilityAnalyzer.analyze(
            ApkRequirements(26, setOf("x86"), emptySet(), null),
            RuntimeFacts(35, setOf("arm64-v8a"), emptySet(), true)
        )
        assertEquals(CompatibilityStatus.INCOMPATIBLE, result.status)
    }
}
