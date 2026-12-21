package com.coreywarren.dashbuddy

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Listens to the music as it plays and works out its rhythm, for the colours that pulse with it.
 *
 * How it works, about 90 times a second:
 * 1. Takes the latest 1024 samples (mono) and splits them into frequencies (a spectrum, via FFT).
 * 2. "Spectral flux": how much the spectrum just jumped up compared to a moment ago. A drum hit,
 *    a strummed chord or a new note makes many frequencies jump at once. The bass range counts
 *    extra, since kicks carry the beat in most music.
 * 3. Onsets: flux well above its recent average. These are the "hits".
 * 4. Tempo: once a second, it compares the last 6 seconds of onsets with themselves shifted by
 *    different amounts (autocorrelation). The shift that lines up best is the beat length, between
 *    60 and 190 BPM, gently preferring common tempos around 120.
 * 5. Confidence: how clearly that best shift stands out. Steady music scores high; loose,
 *    rubato or ambient music scores low.
 * 6. Output: with a steady beat, a hit that lands on (or near) the predicted beat gives a strong
 *    pulse, and hits off the beat only a small one. With a loose rhythm, the pulse simply follows
 *    how much is happening in the music (smoothed flux), so it breathes rather than flickers.
 */
object Rhythm {
    /** 0..1, jumps on a hit and fades: what the colours follow. */
    @Volatile var pulse = 0f
    /** Estimated tempo, or 0 while unsure. */
    @Volatile var bpm = 0f
    /** 0..1, how steady the beat is. */
    @Volatile var confidence = 0f
    /** 0..1, how much is happening in the music right now. */
    @Volatile var activity = 0f

    private const val N = 1024
    private const val HOP = 512
    private const val HISTORY_SEC = 6f

    private var sampleRate = 44100
    private var channels = 2
    private var encoding = androidx.media3.common.C.ENCODING_PCM_16BIT

    private val ring = FloatArray(N)
    private var ringPos = 0
    private var sinceHop = 0
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private var prevMag = FloatArray(N / 2)

    private var fps = 44100f / HOP
    private var env = FloatArray(600)
    private var envLen = 0
    private var envPos = 0
    private var frames = 0L
    private var fluxMean = 0f
    private var fluxMax = 1e-3f
    private var lastTempoFrame = 0L
    private var beatFrames = 0f // beat length in frames
    private var nextBeat = 0f // frame index where the next beat is expected
    private var lastOnset = 0f
    private var lastOnsetFrame = -10L
    private var lastBeatHit = 0f

    @Synchronized
    fun configure(sampleRateHz: Int, channelCount: Int, enc: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(8000)
        channels = channelCount.coerceAtLeast(1)
        encoding = enc
        fps = sampleRate.toFloat() / HOP
        env = FloatArray((fps * HISTORY_SEC).toInt().coerceAtLeast(64))
        reset()
    }

    /** Song changed or the position jumped: start listening afresh. */
    @Synchronized
    fun reset() {
        ring.fill(0f); ringPos = 0; sinceHop = 0
        prevMag.fill(0f)
        env.fill(0f); envLen = 0; envPos = 0; frames = 0
        fluxMean = 0f; fluxMax = 1e-3f
        lastTempoFrame = 0; beatFrames = 0f; nextBeat = 0f; lastBeatHit = 0f
        pulse = 0f; bpm = 0f; confidence = 0f; activity = 0f
    }

    @Synchronized
    fun feed(buffer: ByteBuffer) {
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val bytesPer = when (encoding) {
            androidx.media3.common.C.ENCODING_PCM_16BIT -> 2
            androidx.media3.common.C.ENCODING_PCM_FLOAT -> 4
            else -> return
        }
        val frameBytes = bytesPer * channels
        var i = b.position()
        while (i + frameBytes <= b.limit()) {
            var sum = 0f
            for (ch in 0 until channels) {
                val at = i + ch * bytesPer
                sum += if (bytesPer == 2) b.getShort(at) / 32768f else b.getFloat(at)
            }
            ring[ringPos] = sum / channels
            ringPos = (ringPos + 1) % N
            if (++sinceHop >= HOP) { sinceHop = 0; analyse() }
            i += frameBytes
        }
    }

    private fun analyse() {
        // 1. Spectrum of the latest N samples.
        for (k in 0 until N) { re[k] = ring[(ringPos + k) % N] * window[k]; im[k] = 0f }
        fft(re, im)
        val binHz = sampleRate.toFloat() / N
        val bassTop = (180f / binHz).toInt().coerceAtLeast(2)
        val top = (9000f / binHz).toInt().coerceAtMost(N / 2 - 1)
        // 2. Spectral flux: how much louder each frequency got, bass counted double.
        var flux = 0f
        for (k in 1..top) {
            val m = ln(1f + 30f * sqrt(re[k] * re[k] + im[k] * im[k]))
            val d = m - prevMag[k]
            if (d > 0f) flux += if (k <= bassTop) 2f * d else d
            prevMag[k] = m
        }
        frames++

        // 3. Onset strength: flux above its recent average, scaled to this song's loudest jumps.
        fluxMean = fluxMean * 0.97f + flux * 0.03f
        fluxMax = max(fluxMax * 0.999f, flux)
        val onset = ((flux - fluxMean * 1.25f) / (fluxMax - fluxMean * 1.25f + 1e-3f)).coerceIn(0f, 1f)
        env[envPos] = onset
        envPos = (envPos + 1) % env.size
        if (envLen < env.size) envLen++
        activity = activity * 0.9f + (flux / (fluxMax + 1e-3f)).coerceIn(0f, 1f) * 0.1f

        // 4–5. Tempo and confidence, about once a second, once there's enough to go on.
        if (envLen >= (fps * 3).toInt() && frames - lastTempoFrame > fps) {
            lastTempoFrame = frames
            estimateTempo()
        }

        // 6. Pulse.
        val isPeak = onset > 0.25f && onset >= lastOnset && frames - lastOnsetFrame > (fps * 0.1f)
        val f = frames.toFloat()
        var hit = 0f
        if (confidence > 0.35f && beatFrames > 0f) {
            // Keep the expected beat moving forward.
            while (nextBeat < f - beatFrames * 0.5f) nextBeat += beatFrames
            val off = f - nextBeat
            // Live music drifts: accept hits within about 15% of a beat either side of where we expected one.
            val window = max(2f, beatFrames * 0.15f)
            if (isPeak) {
                lastOnsetFrame = frames
                if (abs(off) < window) {
                    hit = 0.55f + 0.45f * onset
                    // Follow the drift: pull the beat grid towards the real hit (phase), and let the
                    // beat length lean towards the gap since the last on-beat hit (tempo), a little at a time.
                    val sinceLast = f - lastBeatHit
                    if (lastBeatHit > 0f) {
                        val beats = (sinceLast / beatFrames).let { kotlin.math.round(it) }.coerceAtLeast(1f)
                        val measured = sinceLast / beats
                        if (abs(measured - beatFrames) < beatFrames * 0.12f) beatFrames = beatFrames * 0.85f + measured * 0.15f
                    }
                    lastBeatHit = f
                    nextBeat = f + beatFrames
                } else if (abs(off) < beatFrames * 0.3f) {
                    // A bit further out: probably still the beat, just late or early. Smaller pulse,
                    // and nudge the grid halfway towards it.
                    hit = 0.35f + 0.3f * onset
                    nextBeat += off * 0.5f
                } else {
                    hit = 0.15f * onset // off-beat sounds barely count
                }
            }
            pulse = max(pulse * exp(-1f / (fps * 0.12f)), hit)
        } else {
            // Loose rhythm: breathe with how much is going on, with a little lift on clear hits.
            if (isPeak) { lastOnsetFrame = frames; hit = 0.35f * onset }
            val target = max(activity * 1.4f, hit).coerceIn(0f, 1f)
            pulse = pulse * 0.85f + target * 0.15f
        }
        lastOnset = onset
    }

    private fun estimateTempo() {
        val n = envLen
        val seq = FloatArray(n) { env[(envPos - n + it + env.size) % env.size] }
        val mean = seq.average().toFloat()
        for (k in seq.indices) seq[k] -= mean
        val minLag = (fps * 60f / 190f).toInt().coerceAtLeast(2)
        val maxLag = (fps * 60f / 60f).toInt().coerceAtMost(n / 2)
        if (maxLag <= minLag) return
        var best = 0f; var bestLag = 0
        var total = 0f; var count = 0
        var zero = 0f
        for (k in 0 until n) zero += seq[k] * seq[k]
        if (zero < 1e-4f) { confidence *= 0.8f; return }
        for (lag in minLag..maxLag) {
            var s = 0f
            for (k in lag until n) s += seq[k] * seq[k - lag]
            s /= zero
            // Gentle preference for tempos near 120 BPM (halves and doubles are the usual mix-ups).
            val tempo = fps * 60f / lag
            val pref = exp(-0.5f * (ln(tempo / 120f) / 0.6f).let { it * it })
            val score = s * (0.6f + 0.4f * pref)
            if (score > best) { best = score; bestLag = lag }
            total += score; count++
        }
        val avg = if (count > 0) total / count else 0f
        val conf = ((best - avg) / 0.35f).coerceIn(0f, 1f)
        confidence = confidence * 0.6f + conf * 0.4f
        if (bestLag > 0 && conf > 0.2f) {
            // Refine to a fractional lag for a steadier beat length.
            beatFrames = when {
                beatFrames == 0f -> bestLag.toFloat()
                abs(bestLag - beatFrames) < beatFrames * 0.08f -> beatFrames * 0.85f + bestLag * 0.15f // small drift: follow gently
                conf > 0.5f -> bestLag.toFloat() // a clear new tempo: switch
                else -> beatFrames // unclear: keep what we have
            }
            bpm = fps * 60f / beatFrames
            if (nextBeat == 0f) nextBeat = frames.toFloat() + beatFrames
        } else if (confidence < 0.2f) {
            bpm = 0f
        }
    }

    /** In-place radix-2 FFT. */
    private fun fft(x: FloatArray, y: FloatArray) {
        val n = x.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val tr = x[i]; x[i] = x[j]; x[j] = tr; val ti = y[i]; y[i] = y[j]; y[j] = ti }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k; val bIdx = a + len / 2
                    val tr = x[bIdx] * cr - y[bIdx] * ci
                    val ti = x[bIdx] * ci + y[bIdx] * cr
                    x[bIdx] = x[a] - tr; y[bIdx] = y[a] - ti
                    x[a] += tr; y[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
