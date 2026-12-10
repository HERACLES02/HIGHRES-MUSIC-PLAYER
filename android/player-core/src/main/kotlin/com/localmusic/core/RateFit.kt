package com.localmusic.core

import java.nio.ByteBuffer

/** The app halved the song's rate (once or twice), doubled it, or took the 44.1 kHz family to 96 kHz, before
 *  handing it to Android. */
data class AppResample(val fromHz: Int, val toHz: Int) {
    init { require(fromHz > 0 && (fromHz == toHz * 2 || fromHz == toHz * 4 || toHz == fromHz * 2 || polyphase)) {
        "Only 2:1, 4:1, 1:2 and the 44.1 kHz family to 96 kHz are supported" } }
    val up: Boolean get() = toHz > fromHz
    val stages: Int get() = if (fromHz == toHz * 4) 2 else 1
    /** A non-integer step, done by [PolyphaseResampler]. */
    val polyphase: Boolean get() = toHz == 96000 && fromHz in RateFit.FAMILY_441
}

/**
 * Normal-mode Android USB route only: hand Android a rate the one USB DAC lists. Down by integer steps: 176.4/352.8 →
 * 88.2, 192/384 → 96 kHz. Up (Android 11–13 only): 48 → 96 kHz, because there Android's USB route only takes rates
 * above 48 kHz and otherwise mixes them at 48 kHz. Also on Android 11–13, the whole 44.1 kHz family (44.1, 88.2,
 * 176.4, 352.8) goes to 96 kHz by a polyphase filter, so the DAC output never switches rate between songs.
 */
object RateFit {
    /** 352.8 kHz goes to 96 kHz too: 88.2 kHz, its integer target, is mixed at 48 kHz on the OPPO CPH1937 anyway,
     *  and keeping one output rate is what stops the song-change click. */
    val FAMILY_441 = setOf(44100, 88200, 176400, 352800)

    /** Media3's codec MIME types for MP3 (all layers), AAC, Opus and Vorbis. Judged by the decoder's input codec, never
     *  the file extension: `.m4a` can be ALAC and `.ogg` can be FLAC. An unknown or missing codec counts as lossless. */
    private val LOSSY_CODECS = setOf("audio/mpeg", "audio/mpeg-L1", "audio/mpeg-L2", "audio/mp4a-latm", "audio/opus", "audio/vorbis")

    fun isLossy(sampleMimeType: String?): Boolean = sampleMimeType in LOSSY_CODECS

    /** Returns [sourceHz] when the app should not resample. [dacRates] is empty unless the caller's conditions
     *  hold (Prefer Android USB and Match DAC rate on, exactly one USB DAC). A [lossy] song (see [isLossy]) is never
     *  resampled by the app. */
    fun target(sourceHz: Int, dacRates: Set<Int>, sdkInt: Int, channelCount: Int = 2, carriesEncoderTrim: Boolean = false, lossy: Boolean = false): Int {
        // Media3 trims encoder delay/padding in frames at the configured rate; skipping these formats keeps that exact.
        // Lossy songs are skipped by rule (purity), not for an audible fault.
        if (channelCount != 2 || carriesEncoderTrim || lossy) return sourceHz
        // On the OPPO CPH1937 (Android 11) the audio policy mixed an 88.2 kHz float track at 48 kHz/16-bit even though
        // the DAC listed 88.2 kHz, while 96 kHz reached a DIRECT output. Moving between those two outputs at a song
        // change clicks, so the 44.1 kHz family joins the 48 kHz family at 96 kHz, even when the DAC lists its rate.
        if (sdkInt in 30..33 && sourceHz in FAMILY_441 && 96000 in dacRates) return 96000
        // Android 14+ exact-rate mixer attributes already accept 44.1/48 kHz, so only Android 11–13 up-fits.
        if (!AndroidUsbBufferRules.eligibleRate(sourceHz)) {
            // Other 44.1 kHz family rates (22.05 kHz) are not doubled: 88.2 kHz is mixed anyway on that phone.
            if (sourceHz % 11025 == 0) return sourceHz
            val doubled = sourceHz * 2
            return if (sdkInt in 30..33 && doubled in dacRates && AndroidUsbBufferRules.eligibleRate(doubled)) doubled else sourceHz
        }
        if (sourceHz in dacRates) return sourceHz
        var rate = sourceHz
        repeat(2) {
            if (rate % 2 != 0) return sourceHz
            rate /= 2
            if (!AndroidUsbBufferRules.eligibleRate(rate)) return sourceHz
            if (rate in dacRates) return rate
        }
        return sourceHz
    }

    fun converter(fit: AppResample, channels: Int): PcmRateConverter = when {
        fit.polyphase -> PolyphaseResampler(channels, fit.fromHz, fit.toHz)
        fit.up -> HalfbandInterpolator(channels)
        else -> HalfbandDecimator(channels, fit.stages)
    }

    fun describe(fit: AppResample): String = "${PlaybackPresentation.khz(fit.fromHz)} → ${PlaybackPresentation.khz(fit.toHz)} kHz (" + when {
        fit.polyphase -> PolyphaseResampler.ratio(fit.fromHz, fit.toHz).let { (up, down) -> "$up:$down polyphase" }
        fit.up -> "1:2 halfband"
        fit.stages == 1 -> "2:1 halfband"
        else -> "4:1, two 2:1 halfband stages"
    } + ")"
}

/** One rate step on interleaved little-endian float PCM, history kept across buffers. */
interface PcmRateConverter {
    /** Consumes all of [input]; returns the converter's own output buffer, valid until the next call. */
    fun process(input: ByteBuffer): ByteBuffer
    fun reset()
}

/**
 * 2:1 decimation (4:1 as two stages) of interleaved little-endian float PCM: a linear-phase 111-tap Kaiser-windowed
 * halfband FIR in Double arithmetic, history kept across buffers. Per stage: flat within 0.00001 dB up to 0.208 of the
 * input rate (40 kHz at 192 kHz), at least 130 dB down from 0.292 (56 kHz). Delay: 55 input frames per stage.
 * Output can exceed ±1.0 (inter-sample peaks); nothing here limits it.
 */
class HalfbandDecimator(channels: Int, stages: Int) : PcmRateConverter {
    init { require(channels > 0 && stages in 1..2) }
    private val stageList = List(stages) { Stage(channels) }

    override fun process(input: ByteBuffer): ByteBuffer {
        var data = input
        for (stage in stageList) data = stage.process(data)
        return data
    }

    override fun reset() { stageList.forEach(Stage::reset) }

    private class Stage(private val channels: Int) {
        private val history = Array(channels) { DoubleArray(2 * TAPS) }
        private var position = 0
        private var odd = false
        private var output: ByteBuffer = ByteBuffer.allocateDirect(0).order(java.nio.ByteOrder.LITTLE_ENDIAN)

        fun reset() { history.forEach { it.fill(0.0) }; position = 0; odd = false }

        fun process(input: ByteBuffer): ByteBuffer {
            val frameBytes = 4 * channels
            require(input.remaining() % frameBytes == 0) { "Partial PCM frame" }
            val frames = input.remaining() / frameBytes
            val needed = (frames / 2 + 1) * frameBytes
            if (output.capacity() < needed) output = ByteBuffer.allocateDirect(needed).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            output.clear()
            val source = input.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
            var at = source.position()
            repeat(frames) {
                for (c in 0 until channels) {
                    val x = source.getFloat(at).toDouble(); at += 4
                    // Mirrored delay line: window history[position+1 .. position+TAPS] runs oldest to newest.
                    history[c][position] = x; history[c][position + TAPS] = x
                }
                if (odd) for (c in 0 until channels) {
                    val h = history[c]; val center = position + 1 + HALF
                    var y = 0.5 * h[center]
                    for (j in ODD.indices) { val k = 2 * j + 1; y += ODD[j] * (h[center - k] + h[center + k]) }
                    output.putFloat(y.toFloat())
                }
                odd = !odd
                position = if (position + 1 == TAPS) 0 else position + 1
            }
            input.position(input.limit())
            output.flip()
            return output
        }
    }

    private companion object {
        const val HALF = 55
        const val TAPS = 2 * HALF + 1
        /** Coefficients at offsets ±1, ±3, … ±55 from the centre tap (0.5). */
        val ODD: DoubleArray = halfbandOddTaps(HALF, 14.0)
    }
}

/**
 * 1:2 interpolation of interleaved little-endian float PCM: zero-stuffing then a linear-phase 199-tap Kaiser-windowed
 * halfband FIR in Double arithmetic with gain 2 (level unchanged), history kept across buffers. Every other output
 * frame is an input frame passed through unchanged; the frames between are computed. Sharper than the decimator's
 * filter because 44.1 → 88.2 kHz leaves only 20 → 24.1 kHz for the transition: flat within 0.00001 dB up to 0.2268 of
 * the output rate (20 kHz at 88.2 kHz), images at least 130 dB down from 0.2732 (24.1 kHz). Delay: 50 input frames.
 * Output can exceed ±1.0 (inter-sample peaks); nothing here limits it.
 */
class HalfbandInterpolator(private val channels: Int) : PcmRateConverter {
    init { require(channels > 0) }
    private val history = Array(channels) { DoubleArray(2 * LENGTH) }
    private var position = 0
    private var output: ByteBuffer = ByteBuffer.allocateDirect(0).order(java.nio.ByteOrder.LITTLE_ENDIAN)

    override fun reset() { history.forEach { it.fill(0.0) }; position = 0 }

    override fun process(input: ByteBuffer): ByteBuffer {
        val frameBytes = 4 * channels
        require(input.remaining() % frameBytes == 0) { "Partial PCM frame" }
        val frames = input.remaining() / frameBytes
        val needed = 2 * frames * frameBytes
        if (output.capacity() < needed) output = ByteBuffer.allocateDirect(needed).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        output.clear()
        val source = input.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var at = source.position()
        repeat(frames) {
            for (c in 0 until channels) {
                val x = source.getFloat(at).toDouble(); at += 4
                // Mirrored delay line: window history[position+1 .. position+LENGTH] runs oldest to newest.
                history[c][position] = x; history[c][position + LENGTH] = x
            }
            // The window's two middle frames: the older one passes through, then the point halfway to the newer one.
            for (c in 0 until channels) output.putFloat(history[c][position + DELAY].toFloat())
            for (c in 0 until channels) {
                val h = history[c]; val older = position + DELAY
                var y = 0.0
                for (j in ODD.indices) y += ODD[j] * (h[older + 1 + j] + h[older - j])
                output.putFloat((2 * y).toFloat())
            }
            position = if (position + 1 == LENGTH) 0 else position + 1
        }
        input.position(input.limit())
        output.flip()
        return output
    }

    private companion object {
        const val HALF = 99
        /** Input frames held: the halfband's non-zero taps at the input rate. */
        const val LENGTH = HALF + 1
        const val DELAY = LENGTH / 2
        val ODD: DoubleArray = halfbandOddTaps(HALF, 14.5)
    }
}

/** Kaiser-windowed halfband taps at offsets ±1, ±3, … ±[half] from the centre tap (0.5); even offsets are zero. */
private fun halfbandOddTaps(half: Int, beta: Double): DoubleArray {
    val raw = DoubleArray((half + 1) / 2) { j ->
        val n = 2 * j + 1
        val window = besselI0(beta * kotlin.math.sqrt(1 - (n.toDouble() / half).let { it * it })) / besselI0(beta)
        kotlin.math.sin(kotlin.math.PI * n / 2) / (kotlin.math.PI * n) * window
    }
    // Both sides of the odd taps sum to exactly 0.5, so DC gain is exactly 1.
    val scale = 0.25 / raw.sum()
    return DoubleArray(raw.size) { raw[it] * scale }
}

/**
 * Rational resampling of interleaved little-endian float PCM by up:down = toHz:fromHz in lowest terms (44.1 → 96 kHz
 * is 320:147): a linear-phase Kaiser-windowed (beta 13.4) lowpass split into `up` phases, Double arithmetic, history
 * and phase kept across buffers. Each phase sums to exactly 1, so DC gain is 1.
 * Passband to 20 kHz at 44.1 kHz input (to 40 kHz from 88.2 kHz up), flat within 0.00001 dB in design.
 * Stopband from the input's Nyquist when going up (22.05 kHz at 44.1 kHz), at least 120 dB down (130 dB in design);
 * going down it starts at 96 kHz minus the passband edge (56 kHz), so aliases fold only above 40 kHz, as with
 * [HalfbandDecimator]. Taps per output frame: 183 (44.1 and 88.2 kHz), 94 (176.4), 188 (352.8).
 * Delay: (taps - 1/up) / 2 input frames, about 91 at 44.1 kHz (2.1 ms).
 * Output frames for n input frames, however the buffers are split: exactly ceil(n * up / down).
 * Output can exceed ±1.0 (inter-sample peaks); nothing here limits it.
 */
class PolyphaseResampler(private val channels: Int, fromHz: Int, toHz: Int) : PcmRateConverter {
    private val up: Int
    private val down: Int
    private val taps: Int
    /** Phase p's taps at [p * taps], ordered oldest input frame first. */
    private val coefficients: DoubleArray

    init {
        require(channels > 0 && fromHz > 0 && toHz > 0)
        ratio(fromHz, toHz).let { (u, d) -> up = u; down = d }
        val passHz = minOf(20000.0 * fromHz / 44100, 40000.0)
        val stopHz = if (toHz > fromHz) fromHz / 2.0 else toHz - passHz
        require(stopHz > passHz) { "No room for a transition band" }
        // Kaiser's estimate for 130 dB: taps at the input rate for a transition (stop - pass) / fromHz wide.
        val attenuationDb = 130.0
        taps = kotlin.math.ceil((attenuationDb - 7.95) / (2.285 * 2 * PI * (stopHz - passHz) / fromHz)).toInt()
        val beta = 0.1102 * (attenuationDb - 8.7)
        val length = up * taps
        val center = (length - 1) / 2.0
        val cutoff = (passHz + stopHz) / 2 / (fromHz.toDouble() * up) // cycles per sample at the up-sampled rate
        val prototype = DoubleArray(length) { n ->
            val t = n - center
            val sinc = if (t == 0.0) 2 * cutoff else kotlin.math.sin(2 * PI * cutoff * t) / (PI * t)
            sinc * besselI0(beta * kotlin.math.sqrt(maxOf(0.0, 1 - (t / center) * (t / center)))) / besselI0(beta)
        }
        coefficients = DoubleArray(length)
        for (p in 0 until up) {
            var sum = 0.0
            for (j in 0 until taps) { val v = prototype[p + (taps - 1 - j) * up]; coefficients[p * taps + j] = v; sum += v }
            for (j in 0 until taps) coefficients[p * taps + j] /= sum
        }
    }

    private val history = Array(channels) { DoubleArray(2 * taps) }
    private var position = 0
    /** Phase of the next output frame, and how many more input frames arrive before it. */
    private var phase = 0
    private var ahead = 0
    private var output: ByteBuffer = ByteBuffer.allocateDirect(0).order(java.nio.ByteOrder.LITTLE_ENDIAN)

    override fun reset() { history.forEach { it.fill(0.0) }; position = 0; phase = 0; ahead = 0 }

    override fun process(input: ByteBuffer): ByteBuffer {
        val frameBytes = 4 * channels
        require(input.remaining() % frameBytes == 0) { "Partial PCM frame" }
        val frames = input.remaining() / frameBytes
        val needed = ((frames.toLong() * up / down).toInt() + 2) * frameBytes
        if (output.capacity() < needed) output = ByteBuffer.allocateDirect(needed).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        output.clear()
        val source = input.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var at = source.position()
        repeat(frames) {
            for (c in 0 until channels) {
                val x = source.getFloat(at).toDouble(); at += 4
                // Mirrored delay line: window history[position+1 .. position+taps] runs oldest to newest.
                history[c][position] = x; history[c][position + taps] = x
            }
            while (ahead == 0) {
                val base = phase * taps
                for (c in 0 until channels) {
                    val h = history[c]; val from = position + 1
                    var y = 0.0
                    for (j in 0 until taps) y += coefficients[base + j] * h[from + j]
                    output.putFloat(y.toFloat())
                }
                phase += down; ahead += phase / up; phase %= up
            }
            ahead--
            position = if (position + 1 == taps) 0 else position + 1
        }
        input.position(input.limit())
        output.flip()
        return output
    }

    companion object {
        /** toHz:fromHz in lowest terms. */
        fun ratio(fromHz: Int, toHz: Int): Pair<Int, Int> {
            tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            val g = gcd(fromHz, toHz)
            return toHz / g to fromHz / g
        }
    }
}

private fun besselI0(x: Double): Double { var sum = 1.0; var term = 1.0; var k = 1
    while (term > 1e-20 * sum) { term *= (x / (2 * k)) * (x / (2 * k)); sum += term; k++ }; return sum }

private const val PI = kotlin.math.PI
