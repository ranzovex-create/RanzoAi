package com.example

import com.example.data.JarvisCommandResponse
import com.example.executor.IntentExecutionLayer
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentExecutionConsentTest {
    @Test fun messagePreviewIncludesExactRecipientAndText() {
        val prompt = IntentExecutionLayer.confirmationPrompt(
            JarvisCommandResponse(
                intent = "WHATSAPP_MESSAGE",
                recipient = "Rahul Sharma",
                message_content = "I will reach at 5 PM",
                target_app = "WhatsApp"
            )
        )
        assertTrue(prompt!!.contains("Rahul Sharma"))
        assertTrue(prompt.contains("I will reach at 5 PM"))
    }

    @Test fun fileMutationPreviewIncludesSourceAndDestination() {
        val prompt = IntentExecutionLayer.confirmationPrompt(
            JarvisCommandResponse(
                intent = "FILE_OPERATION",
                parameters = mapOf("action" to "move", "path" to "/sdcard/a.txt", "dest" to "/sdcard/Docs/a.txt")
            )
        )
        assertTrue(prompt!!.contains("/sdcard/a.txt"))
        assertTrue(prompt.contains("/sdcard/Docs/a.txt"))
    }

    @Test fun shellCommandIsNeverTreatedAsUnpromptedSafeAction() {
        val prompt = IntentExecutionLayer.confirmationPrompt(
            JarvisCommandResponse(intent = "ROOT_COMMAND", shell_commands = listOf("id"))
        )
        assertTrue(prompt!!.contains("id"))
    }
}
