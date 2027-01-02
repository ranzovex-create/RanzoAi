package com.example

import com.example.voice.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceProfileTest {
    @Test
    fun fftFindsTheSinePeak() {
        val n = 512
        val re = DoubleArray(n) { sin(2 * PI * 16 * it / n) }
        val im = DoubleArray(n)
        VoiceProfile.fft(re, im)
        val mag = DoubleArray(n / 2) { Math.hypot(re[it], im[it]) }
        assertEquals(16, mag.indices.maxByOrNull { mag[it] })
    }

    @Test
    fun silenceHasNoVoiceprint() {
        assertNull(VoiceProfile.features(ByteArray(32000)))
    }

    @Test
    fun enrolmentCanBeCancelled() {
        VoiceProfile.beginEnrollment()
        assertTrue(VoiceProfile.enrolling)
        VoiceProfile.cancelEnrollment()
        assertEquals(0, VoiceProfile.pendingCount())
    }
}
