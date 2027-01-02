package com.example

import com.example.agent.Guardrail
import com.example.engine.AppManager
import com.example.engine.AppManager.AppInfo
import com.example.utils.PhoneNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppManagerTest {
    private val apps = listOf(
        AppInfo("TikTok", "com.zhiliaoapp.musically", false),
        AppInfo("TikTok Lite", "com.zhiliaoapp.musically.go", false),
        AppInfo("WhatsApp", "com.whatsapp", false),
        AppInfo("Jarvis Voice Assistant", "com.aistudio.maxvoiceassistant", false),
        AppInfo("Settings", "com.android.settings", true)
    )

    @Test fun exactNameWins() {
        val r = AppManager.rank("TikTok Lite", apps)
        assertEquals("com.zhiliaoapp.musically.go", r.first().app.pkg)
        assertNotNull(AppManager.clearWinner(r))
    }

    @Test fun plainTikTokIsTheOriginalNotLite() {
        val r = AppManager.rank("tiktok", apps)
        assertEquals("com.zhiliaoapp.musically", r.first().app.pkg)
    }

    @Test fun partialNameFindsJarvisItself() {
        val r = AppManager.rank("jarvis", apps)
        assertEquals("com.aistudio.maxvoiceassistant", r.first().app.pkg)
    }

    @Test fun unknownNameHasNoMatch() {
        assertTrue(AppManager.rank("zzzz game", apps).isEmpty())
        assertNull(AppManager.clearWinner(emptyList()))
    }

    @Test fun protectedPackagesAreProtected() {
        assertTrue(AppManager.isProtected("com.topjohnwu.magisk"))
        assertTrue(AppManager.isProtected("com.android.settings"))
    }

    @Test fun uninstallAlwaysNeedsConfirmation() {
        assertEquals(Guardrail.Level.CONFIRM, Guardrail.check("app.uninstall", mapOf("package" to "com.whatsapp"), { false }).level)
        assertEquals(Guardrail.Level.DENY, Guardrail.check("app.uninstall", emptyMap(), { false }).level)
    }

    @Test fun numbersWithACodeKeepIt() {
        assertEquals("9779812345678", PhoneNumbers.toInternationalDigits("+977 981-234-5678", "NP"))
        assertEquals("919812345678", PhoneNumbers.toInternationalDigits("00919812345678", "NP"))
    }
}
