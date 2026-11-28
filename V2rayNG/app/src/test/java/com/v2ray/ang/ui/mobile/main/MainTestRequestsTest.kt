package com.v2ray.ang.ui.mobile.main

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MainTestRequestsTest {

    @Test
    fun lateCurrentResultCannotCompleteANewerRequest() {
        val requests = MainTestRequests()
        val oldRequest = requests.beginCurrent()
        val newRequest = requests.beginCurrent()

        assertFalse(requests.completeCurrent(oldRequest))
        assertEquals(newRequest, requests.currentRequestId)
        assertTrue(requests.isTesting)
        assertTrue(requests.completeCurrent(newRequest))
        assertNull(requests.currentRequestId)
        assertFalse(requests.isTesting)
    }

    @Test
    fun invalidatingCurrentRequestMakesItsLaterCompletionHarmless() {
        val requests = MainTestRequests()
        val requestId = requests.beginCurrent()

        requests.invalidateCurrent()

        assertFalse(requests.completeCurrent(requestId))
        assertNull(requests.currentRequestId)
        assertFalse(requests.isTesting)
    }
}
