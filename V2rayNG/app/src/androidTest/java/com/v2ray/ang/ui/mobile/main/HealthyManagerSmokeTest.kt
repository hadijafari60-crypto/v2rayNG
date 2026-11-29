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

        val connectButton = device.wait(Until.findObject(By.desc("CONNECT")), 20_000)
        val noInternetButton = if (connectButton == null) {
            device.wait(Until.findObject(By.desc("NO INTERNET")), 2_000)
        } else {
            null
        }
        assertTrue(
            "Home connection control did not appear",
            connectButton != null || noInternetButton != null
        )

        assertTrue(
            "Upload speed metric label is missing",
            device.wait(Until.hasObject(By.textContains("UPLOAD SPEED")), 5_000)
        )
        assertTrue(
            "Download speed metric label is missing",
            device.hasObject(By.textContains("DOWNLOAD SPEED"))
        )
        assertTrue(
            "Uploaded total metric label is missing",
            device.hasObject(By.textContains("UPLOADED"))
        )
        assertTrue(
            "Downloaded total metric label is missing",
            device.hasObject(By.textContains("DOWNLOADED"))
        )
    }
}
