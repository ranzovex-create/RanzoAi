package com.example

import com.example.agent.Guardrail
import com.example.agent.Guardrail.Level
import org.junit.Assert.assertEquals
import org.junit.Test

class GuardrailTest {
    private val none: (String) -> Boolean = { false }

    @Test fun systemAndRootPathsAreDeniedForWrites() {
        assertEquals(Level.DENY, Guardrail.pathVerdict("/system/bin/su", true).level)
        assertEquals(Level.DENY, Guardrail.pathVerdict("/data/adb/modules", true).level)
        assertEquals(Level.DENY, Guardrail.pathVerdict("/sdcard", true).level)
        assertEquals(Level.DENY, Guardrail.pathVerdict("/sdcard/../data", true).level)
        assertEquals(Level.ALLOW, Guardrail.pathVerdict("/system/build.prop", false).level)
        assertEquals(Level.ALLOW, Guardrail.pathVerdict("/sdcard/Download/a.pdf", true).level)
    }

    @Test fun deleteAlwaysAsksButNeverSystem() {
        assertEquals(Level.CONFIRM, Guardrail.check("files.delete", mapOf("path" to "/sdcard/Download/old.zip"), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.delete", mapOf("path" to "/system/app"), none).level)
    }

    @Test fun fileMoveCopyAndRenameRequireConfirmation() {
        assertEquals(Level.CONFIRM, Guardrail.check("files.move", mapOf("from" to "/sdcard/a.txt", "to" to "/sdcard/b.txt"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("files.copy", mapOf("from" to "/sdcard/a.txt", "to" to "/sdcard/b.txt"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("files.rename", mapOf("path" to "/sdcard/a.txt", "new_name" to "b.txt"), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.move", mapOf("from" to "/sdcard/a.txt", "to" to "/system/a.txt"), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.copy", mapOf("from" to "/sdcard/a.txt", "to" to "/data/adb/a.txt"), none).level)
    }

    @Test fun deleteManyAsksOnceAndDeniesIfAnyPathIsProtected() {
        assertEquals(Level.CONFIRM, Guardrail.check("files.delete_many", mapOf("paths" to "/sdcard/DCIM/Camera/a.jpg|/sdcard/DCIM/Camera/b.jpg"), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.delete_many", mapOf("paths" to "/sdcard/DCIM/Camera/a.jpg|/system/app/x.apk"), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.delete_many", mapOf("paths" to ""), none).level)
    }

    @Test fun shellReadsPassChangesAskBlockedDeny() {
        assertEquals(Level.CONFIRM, Guardrail.shellVerdict("ls -la /sdcard", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("rm /sdcard/x.txt", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("pm uninstall com.foo", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("settings put system screen_brightness 10", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("cmd appops set com.example RECORD_AUDIO allow", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("pm grant com.example android.permission.READ_SMS", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("input text 1234", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("sh -c id", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("rm -rf /", { it.contains("rm -rf /") }).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("id; rm -rf /sdcard", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("id\nrm -rf /sdcard", none).level)
        assertEquals(Level.DENY, Guardrail.shellVerdict("id | cat", none).level)
    }

    @Test fun messagesAskWhenGuessedAndWhenDeleting() {
        assertEquals(Level.CONFIRM, Guardrail.check("message.send", mapOf("contact" to "Rahul", "text" to "hi"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("message.send", mapOf("contact" to "Rahul", "text" to "hi", "guessed" to "true"), none).level)
        assertEquals(Level.DENY, Guardrail.check("message.send", mapOf("contact" to "Rahul"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("app.install", mapOf("name" to "Maps"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("screen.do", mapOf("goal" to "post a status"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("device.record_screen", emptyMap(), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("device.hotspot", mapOf("state" to "on"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("message.delete", mapOf("contact" to "Rahul"), none).level)
    }

    @Test fun deleteManyRejectsOversizedAndDuplicateBatches() {
        val tooMany = (1..51).joinToString("|") { "/sdcard/Download/$it.txt" }
        assertEquals(Level.DENY, Guardrail.check("files.delete_many", mapOf("paths" to tooMany), none).level)
        assertEquals(Level.DENY, Guardrail.check("files.delete_many", mapOf("paths" to "/sdcard/a.txt|/sdcard/a.txt"), none).level)
        assertEquals(Level.CONFIRM, Guardrail.check("files.delete_many", mapOf("paths" to "/sdcard/a.txt|/sdcard/b.txt"), none).level)
    }

    @Test fun shellAllowlistBlocksKnownBypassForms() {
        listOf(
            "/system/bin/rm /sdcard/x", "/system/bin/sh -c id", "find /sdcard -delete", "sed -i s/a/b/ /sdcard/x",
            "curl -o /sdcard/a http://h/x", "ln -s /data/data /sdcard/l", "touch /sdcard/x", "appops set com.x CAMERA allow",
            "iptables -F", "service call phone 1", "sqlite3 /data/data/a/b.db x", "am force-stop com.x",
            "cat /data/data/com.x/databases/db", "echo \$HOME", "env rm /x", "pm path com.x ; id"
        ).forEach { assertEquals(it, Level.DENY, Guardrail.shellVerdict(it, none).level) }
        listOf("getprop ro.build.version.release", "pm list packages", "dumpsys battery", "df /sdcard", "logcat -d")
            .forEach { assertEquals(it, Level.CONFIRM, Guardrail.shellVerdict(it, none).level) }
    }
}
