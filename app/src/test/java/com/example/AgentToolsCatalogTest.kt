package com.example

import com.example.agent.AgentTools
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolsCatalogTest {
    @Test fun exposesCoreVoiceDrivenPhoneCapabilities() {
        val required = listOf(
            "shell.run", "device.capabilities", "device.status", "device.volume", "device.brightness",
            "device.flashlight", "device.wifi", "device.bluetooth", "device.battery_saver",
            "device.screenshot", "device.record_screen", "device.hotspot", "device.auto_rotation",
            "call.answer", "call.reject", "time.alarm", "time.timer", "network.status", "network.wifi_scan",
            "files.search", "files.copy", "files.move", "files.rename", "files.delete", "files.delete_many", "gallery.list",
            "app.find", "app.open", "app.close", "app.install", "app.uninstall", "media.youtube",
            "contact.find", "message.send", "message.delete", "screen.read", "screen.do", "screen.guide",
            "memory.remember", "memory.recall", "memory.list", "memory.forget", "wait"
        )
        required.forEach { name -> assertTrue("Missing agent tool: $name", AgentTools.exists(name)) }
    }

    @Test fun catalogExposesRiskAndConfirmationMetadataForEveryTool() {
        val catalog = AgentTools.catalog()
        assertTrue(catalog.isNotEmpty())
        assertTrue(catalog.all { it.name.isNotBlank() && it.category.isNotBlank() && it.description.isNotBlank() })
        assertTrue(catalog.any { it.name == "message.send" && it.mayRequireConfirmation })
        assertTrue(catalog.any { it.name == "files.delete" && it.risk == AgentTools.Risk.DESTRUCTIVE })
        assertTrue(catalog.any { it.name == "device.status" && it.risk == AgentTools.Risk.READ_ONLY })
        assertTrue(catalog.map { it.name }.distinct().size == catalog.size)
    }
}
