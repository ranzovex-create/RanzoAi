package com.example

import com.example.engine.ActivityLauncher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityLauncherTest {
    @Test fun successOutputIsNotAFailure() {
        assertFalse(ActivityLauncher.amFailed("Starting: Intent { act=android.intent.action.SEARCH pkg=com.google.android.youtube }"))
        assertFalse(ActivityLauncher.amFailed(""))
    }

    @Test fun errorOutputsAreFailures() {
        assertTrue(ActivityLauncher.amFailed("Error: Activity not started, unable to resolve Intent { act=x }"))
        assertTrue(ActivityLauncher.amFailed("Error type 3"))
        assertTrue(ActivityLauncher.amFailed("java.lang.SecurityException: Permission Denial"))
    }
}
