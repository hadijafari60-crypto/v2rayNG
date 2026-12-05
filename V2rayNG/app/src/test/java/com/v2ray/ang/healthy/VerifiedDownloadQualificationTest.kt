package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VerifiedDownloadQualificationTest {

    @Test
    fun acceptsSamplesAtMinimumAverageSpeed() {
        val result = VerifiedDownloadQualification.evaluate(5.0, 5.0)

        assertEquals(5.0, result?.averageSpeedMbps)
        assertEquals(1.0, result?.stability)
    }

    @Test
    fun acceptsExactStabilityBoundary() {
        val result = VerifiedDownloadQualification.evaluate(7.0, 10.0)

        assertEquals(8.5, result?.averageSpeedMbps)
        assertEquals(0.70, result?.stability)
    }

    @Test
    fun rejectsAverageSpeedBelowMinimum() {
        assertNull(VerifiedDownloadQualification.evaluate(4.9, 4.9))
    }

    @Test
    fun rejectsStabilityBelowMinimumEvenWhenAverageSpeedPasses() {
        assertNull(VerifiedDownloadQualification.evaluate(3.0, 7.0))
    }

    @Test
    fun rejectsMissingOrInvalidSamples() {
        assertNull(VerifiedDownloadQualification.evaluate(0.0, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(-1.0, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(Double.NaN, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(Double.POSITIVE_INFINITY, 10.0))
    }

    @Test
    fun rejectsNonFiniteQualificationMetrics() {
        assertEquals(
            false,
            VerifiedDownloadQualification.isQualified(Double.POSITIVE_INFINITY, 1.0),
        )
        assertEquals(
            false,
            VerifiedDownloadQualification.isQualified(5.0, Double.NaN),
        )
    }
}
