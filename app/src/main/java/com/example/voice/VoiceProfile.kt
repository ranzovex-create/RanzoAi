package com.example.voice

import android.content.Context
import android.util.Log
import com.example.utils.PreferencesManager
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Who is talking? A small on-device voiceprint (MFCC timbre + pitch), no network and no model download.
 *
 * Enrolment: the user says "Jarvis meri awaaz yaad karo" and speaks a few sentences. Afterwards a sentence is accepted only when
 * its voiceprint is close enough to the owner's. The acceptance distance is calibrated from the enrolment sentences themselves
 * (leave-one-out), so it adapts to the phone's microphone and to how steady the owner's voice is.
 *
 * This is a convenience filter ("do not obey the TV, the song or my friend"), NOT a security lock: a close relative or a good
 * recording can pass. Never use it to authorise payments or unlocking.
 */
object VoiceProfile {
    private const val TAG = "VoiceProfile"
    private const val KEY = "voiceprint_v1"
    private const val SR = 16000
    private const val FRAME = 400          // 25 ms
    private const val HOP = 160            // 10 ms
    private const val NFFT = 512
    private const val NMEL = 26
    private const val NCEP = 13
    const val SAMPLES_NEEDED = 5
    private const val MIN_VOICED_FRAMES = 40   // 0.4 s of real voice

    class Profile(val mean: DoubleArray, val sigma: DoubleArray, val threshold: Double)

    @Volatile private var cached: Profile? = null
    @Volatile private var loaded = false
    private val pending = ArrayList<DoubleArray>()
    @Volatile var enrolling = false
        private set

    // ---------- enrolment ----------

    fun beginEnrollment() { synchronized(pending) { pending.clear() }; enrolling = true }
    fun cancelEnrollment() { synchronized(pending) { pending.clear() }; enrolling = false }
    fun pendingCount(): Int = synchronized(pending) { pending.size }

    /** Adds one sentence. Returns the number of usable samples so far, or -1 when the clip had too little voice. */
    fun addEnrollmentSample(pcm: ByteArray): Int {
        val f = features(pcm) ?: return -1
        return synchronized(pending) { pending.add(f); pending.size }
    }

    /** Builds and stores the profile from the collected samples. False when there are fewer than 3. */
    fun finishEnrollment(context: Context): Boolean {
        val samples = synchronized(pending) { ArrayList(pending) }
        enrolling = false
        if (samples.size < 3) return false
        val p = build(samples)
        cached = p; loaded = true
        PreferencesManager.putString(context, KEY, toJson(p))
        synchronized(pending) { pending.clear() }
        Log.d(TAG, "Voiceprint saved: ${samples.size} samples, threshold=${"%.2f".format(p.threshold)}")
        return true
    }

    fun isEnrolled(context: Context): Boolean = load(context) != null

    fun reset(context: Context) {
        cached = null; loaded = true; cancelEnrollment()
        PreferencesManager.putString(context, KEY, "")
    }

    // ---------- verification ----------

    /**
     * Returns the ratio distance/threshold (<= 1.0 means "this is the owner"), or null when no voiceprint exists or the clip has
     * too little voice to judge (the caller then decides by other rules).
     */
    fun ratio(context: Context, pcm: ByteArray): Double? {
        val p = load(context) ?: return null
        val f = features(pcm) ?: return null
        return distance(f, p) / p.threshold
    }

    /** True = accept. [relaxed] is used while music is playing, because the song smears the voice. */
    fun isOwner(context: Context, pcm: ByteArray, relaxed: Boolean): Boolean {
        val r = ratio(context, pcm) ?: return true     // nothing to compare with: do not block
        return r <= (if (relaxed) 1.35 else 1.0)
    }

    // ---------- maths (pure, unit-tested) ----------

    internal fun distance(f: DoubleArray, p: Profile): Double {
        var s = 0.0
        var w = 0.0
        for (i in f.indices) {
            // the two pitch numbers are few but speak clearly about WHO is talking: they count three times
            val weight = if (i >= f.size - 2) 3.0 else 1.0
            val z = (f[i] - p.mean[i]) / p.sigma[i]
            s += weight * z * z
            w += weight
        }
        return sqrt(s / w)
    }

    internal fun build(samples: List<DoubleArray>): Profile {
        val d = samples[0].size
        val mean = DoubleArray(d) { i -> samples.sumOf { it[i] } / samples.size }
        val sigma = DoubleArray(d) { i ->
            val v = samples.sumOf { (it[i] - mean[i]) * (it[i] - mean[i]) } / samples.size
            max(sqrt(v), floorFor(i, d))
        }
        val tmp = Profile(mean, sigma, 1.0)
        // leave-one-out: how far is each enrolment sentence from the average of the others?
        val loo = samples.indices.map { k ->
            val others = samples.filterIndexed { j, _ -> j != k }
            val m = DoubleArray(d) { i -> others.sumOf { it[i] } / others.size }
            distance(samples[k], Profile(m, sigma, 1.0))
        }
        val worst = loo.maxOrNull() ?: 1.0
        val th = max(worst * 1.5, distance(samples.first(), tmp) * 2.0).coerceIn(0.8, 3.0)
        return Profile(mean, sigma, th)
    }

    private fun floorFor(i: Int, d: Int): Double = if (i >= d - 2) 0.08 else 1.2   // pitch dims are in log units

    /** 24 MFCC statistics + log-pitch mean/std. Null when the clip holds too little voice. */
    internal fun features(pcm: ByteArray): DoubleArray? {
        val n = pcm.size / 2
        if (n < FRAME * 4) return null
        val x = DoubleArray(n) { i ->
            val v = (pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)
            v.toShort().toDouble() / 32768.0
        }
        // pre-emphasis
        for (i in n - 1 downTo 1) x[i] = x[i] - 0.97 * x[i - 1]

        val frames = (n - FRAME) / HOP + 1
        val energies = DoubleArray(frames)
        for (f in 0 until frames) {
            var e = 0.0
            val o = f * HOP
            for (i in 0 until FRAME) e += x[o + i] * x[o + i]
            energies[f] = e / FRAME
        }
        val sorted = energies.sortedArray()
        val gate = max(sorted[(sorted.size * 0.5).toInt().coerceAtMost(sorted.size - 1)] * 1.5, 1e-7)

        val win = DoubleArray(FRAME) { 0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1)) }
        val mel = melBank()
        val dct = Array(NCEP) { k -> DoubleArray(NMEL) { m -> cos(PI * k * (m + 0.5) / NMEL) } }

        val ceps = ArrayList<DoubleArray>()
        val pitches = ArrayList<Double>()
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        for (f in 0 until frames) {
            if (energies[f] < gate) continue
            val o = f * HOP
            java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
            for (i in 0 until FRAME) re[i] = x[o + i] * win[i]
            fft(re, im)
            val pw = DoubleArray(NFFT / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
            val logMel = DoubleArray(NMEL) { m ->
                var s = 0.0
                val w = mel[m]
                for (b in w.indices) s += w[b] * pw[b]
                ln(s + 1e-10)
            }
            ceps.add(DoubleArray(NCEP - 1) { k ->
                var s = 0.0
                for (m in 0 until NMEL) s += dct[k + 1][m] * logMel[m]
                s
            })
            pitchOf(x, o)?.let { pitches.add(ln(it)) }
        }
        if (ceps.size < MIN_VOICED_FRAMES) return null
        val dim = NCEP - 1
        val out = DoubleArray(dim * 2 + 2)
        for (k in 0 until dim) {
            val m = ceps.sumOf { it[k] } / ceps.size
            val v = ceps.sumOf { (it[k] - m) * (it[k] - m) } / ceps.size
            out[k] = m; out[dim + k] = sqrt(v)
        }
        if (pitches.size >= 10) {
            val pm = pitches.average()
            out[dim * 2] = pm
            out[dim * 2 + 1] = sqrt(pitches.sumOf { (it - pm) * (it - pm) } / pitches.size)
        } else { out[dim * 2] = ln(150.0); out[dim * 2 + 1] = 0.1 }
        return out
    }

    /** Autocorrelation pitch in 70..400 Hz for one frame, or null when the frame is not clearly voiced. */
    private fun pitchOf(x: DoubleArray, o: Int): Double? {
        val minLag = SR / 400; val maxLag = SR / 70
        var r0 = 0.0
        for (i in 0 until FRAME) r0 += x[o + i] * x[o + i]
        if (r0 < 1e-9) return null
        var best = 0.0; var bestLag = 0
        for (lag in minLag..maxLag) {
            var r = 0.0
            for (i in 0 until FRAME - lag) r += x[o + i] * x[o + i + lag]
            if (r > best) { best = r; bestLag = lag }
        }
        return if (bestLag > 0 && best / r0 > 0.35) SR.toDouble() / bestLag else null
    }

    private fun melBank(): Array<DoubleArray> {
        fun hz2mel(h: Double) = 2595.0 * Math.log10(1 + h / 700.0)
        fun mel2hz(m: Double) = 700.0 * (Math.pow(10.0, m / 2595.0) - 1)
        val lo = hz2mel(80.0); val hi = hz2mel(SR / 2.0 - 200)
        val pts = DoubleArray(NMEL + 2) { mel2hz(lo + (hi - lo) * it / (NMEL + 1)) }
        val bins = IntArray(NMEL + 2) { ((NFFT + 1) * pts[it] / SR).toInt().coerceIn(0, NFFT / 2) }
        return Array(NMEL) { m ->
            val w = DoubleArray(NFFT / 2 + 1)
            for (b in bins[m] until bins[m + 1]) w[b] = (b - bins[m]).toDouble() / max(1, bins[m + 1] - bins[m])
            for (b in bins[m + 1]..bins[m + 2]) w[b] = (bins[m + 2] - b).toDouble() / max(1, bins[m + 2] - bins[m + 1])
            w
        }
    }

    /** In-place radix-2 FFT. */
    internal fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    // ---------- storage ----------

    private fun load(context: Context): Profile? {
        if (loaded) return cached
        synchronized(this) {
            if (loaded) return cached
            val raw = PreferencesManager.getString(context, KEY, "")
            cached = if (raw.isBlank()) null else fromJson(raw)
            loaded = true
            return cached
        }
    }

    private fun toJson(p: Profile): String = JSONObject()
        .put("m", JSONArray(p.mean.toList())).put("s", JSONArray(p.sigma.toList())).put("t", p.threshold).toString()

    private fun fromJson(raw: String): Profile? = try {
        val o = JSONObject(raw)
        val m = o.getJSONArray("m"); val s = o.getJSONArray("s")
        Profile(DoubleArray(m.length()) { m.getDouble(it) }, DoubleArray(s.length()) { s.getDouble(it) }, o.getDouble("t"))
    } catch (e: Exception) { null }
}
