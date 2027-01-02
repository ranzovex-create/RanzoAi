package com.example

import com.example.ai.GeminiBrain
import com.example.engine.MultiStep
import com.example.engine.PerfTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingAndPerfTest {

    @Test
    fun shortCommandsAreFastAndHardQuestionsThinkMore() {
        assertEquals("MINIMAL", GeminiBrain.thinkingLevelFor("गाना बजाओ"))
        assertEquals("MINIMAL", GeminiBrain.thinkingLevelFor("torch on karo"))
        assertEquals("LOW", GeminiBrain.thinkingLevelFor("ये क्यों हुआ"))
        assertEquals("MEDIUM", GeminiBrain.thinkingLevelFor("मुझे समझाओ कि Android में root कैसे काम करता है और इसके क्या खतरे हैं"))
        val long = (1..45).joinToString(" ") { "शब्द$it" }
        assertEquals("MEDIUM", GeminiBrain.thinkingLevelFor(long))
    }

    @Test
    fun failedStepAdviceIsReadSafely() {
        assertEquals("retry", MultiStep.parseAdvice("{\"action\":\"retry\",\"command\":\"open Spotify and play it\"}").action)
        assertEquals("open Spotify and play it", MultiStep.parseAdvice("```json {\"action\":\"retry\",\"command\":\"open Spotify and play it\"} ```").command)
        assertEquals("skip", MultiStep.parseAdvice("{\"action\":\"skip\"}").action)
        // a retry without a command, rubbish, empty: never guess, stop
        assertEquals("stop", MultiStep.parseAdvice("{\"action\":\"retry\"}").action)
        assertEquals("stop", MultiStep.parseAdvice("hmm").action)
        assertEquals("stop", MultiStep.parseAdvice(null).action)
        assertNull(MultiStep.parseAdvice("{\"action\":\"stop\"}").command)
    }

    @Test
    fun stepFactsListEveryStepAndSayWhenTheRestWasNotRun() {
        val r = listOf(MultiStep.StepResult("राहुल को hello भेजो", true, "भेज दिया"), MultiStep.StepResult("गाना बजाओ", false, "नहीं चला"))
        val f = MultiStep.factsFor(r, stoppedEarly = true)
        assertTrue(f.contains("1)") && f.contains("2)") && f.contains("FAILED") && f.contains("done"))
        assertTrue(f.contains("rest were not run"))
    }

    @Test
    fun performanceSummaryNamesTheSlowestStage() {
        assertTrue(PerfTrace.summarize(emptyList()).contains("no commands"))
        val turns = listOf(
            PerfTrace.Turn(5000, listOf("context" to 200L, "gemini" to 3800L, "task" to 700L, "reply" to 300L)),
            PerfTrace.Turn(3000, listOf("context" to 100L, "gemini" to 2000L, "task" to 600L, "reply" to 300L))
        )
        val s = PerfTrace.summarize(turns)
        assertTrue(s.contains("last 2 commands"))
        assertTrue(s.contains("costs most on average is 'gemini'"))
    }
}
