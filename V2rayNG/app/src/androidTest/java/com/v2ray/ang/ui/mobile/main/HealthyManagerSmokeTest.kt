package com.v2ray.ang.ui.mobile.main

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HealthyManagerSmokeTest {

    @Test
    fun homeScreenLaunchesAndShowsConnectionAndTrafficSections() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertNotNull("Launcher activity must be available", launchIntent)

        launchIntent!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launchIntent)

        // MainActivity requests notification permission on first launch. Resolve the
        // Android system dialog so it cannot cover the Compose screen during the smoke test.
        val allowNotifications = device.wait(Until.findObject(By.text("Allow")), 5_000)
        val denyNotifications = if (allowNotifications == null) {
            device.wait(Until.findObject(By.text("Don't allow")), 1_000)
        } else {
            null
        }
        (allowNotifications ?: denyNotifications)?.click()

        assertTrue(
            "Healthy Manager home screen did not render",
            device.wait(Until.hasObject(By.text("HEALTHY MANAGER")), 20_000)
        )

        val connectionLabels = listOf(
            "CONNECT",
            "NO INTERNET",
            "INTERNET LOST",
            "STOP REFRESH",
            "CONNECTED",
        )
        val connectionControlAppeared = connectionLabels.any { label ->
            device.wait(Until.hasObject(By.desc(label)), 2_000) ||
                device.hasObject(By.text(label))
        }
        assertTrue("Home connection control did not appear", connectionControlAppeared)

        assertTrue(
            "Upload speed metric label is missing",
            device.wait(Until.hasObject(By.textContains("UPLOAD SPEED")), 5_000)
        )
        assertTrue(
            "Download speed metric label is missing",
            device.wait(Until.hasObject(By.textContains("DOWNLOAD SPEED")), 5_000)
        )
        assertTrue(
            "Uploaded total metric label is missing",
            device.wait(Until.hasObject(By.textContains("UPLOADED")), 5_000)
        )
        assertTrue(
            "Downloaded total metric label is missing",
            device.wait(Until.hasObject(By.textContains("DOWNLOADED")), 5_000)
        )
    }
}
