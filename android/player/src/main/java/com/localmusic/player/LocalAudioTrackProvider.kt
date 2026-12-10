@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.localmusic.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import com.localmusic.core.AndroidUsbBufferRules
import com.localmusic.core.AppResample
import com.localmusic.core.OutputParking
import com.localmusic.core.OutputRetirement
import com.localmusic.core.PcmOutputConverter
import com.localmusic.core.PcmOutputSession
import com.localmusic.core.ParkedOutput
import com.localmusic.core.PcmTargetEncoding
import com.localmusic.core.RateFit
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.nio.ByteBuffer

/**
 * Wraps Media3's AudioOutputProvider.
 * Keeps upstream sink in float PCM. For accepted integer formats on USB,
 * converts at the output boundary using a reusable direct buffer and PcmOutputSession.
 */
class LocalAudioOutputProvider(
    private val appContext: Context? = null,
    var routeManager: UsbRouteManager = UsbRouteManager(
        if (appContext != null) RealAudioPlatformRouter(appContext) else object : AudioPlatformRouter {
            override fun getConnectedUsbOutputs(): List<AudioDeviceInfo> = emptyList()
            override fun getSupportedMixerAttributes(device: AudioDeviceInfo) = emptyList<android.media.AudioMixerAttributes>()
            override fun setPreferredMixerAttributes(device: AudioDeviceInfo, attributes: android.media.AudioMixerAttributes) = false
            override fun clearPreferredMixerAttributes(device: AudioDeviceInfo) = true
            override fun isDirectPlaybackSupported(format: AudioFormat) = false
        }
    ),
    private val outputProviderOverride: AudioOutputProvider? = null
) : AudioOutputProvider, DefaultAudioSink.AudioTrackProvider {

    var preferAndroidUsb: Boolean
        get() = routeManager.activeDecision.preferAndroidUsb
        set(value) {
            val cur = routeManager.activeDecision
            if (cur.preferAndroidUsb != value) {
                routeManager.setPreference(value)
            }
        }

    var sourceBitDepthProvider: (() -> Int?)? = null

    /** "Match DAC rate (app resampling)"; only acts while [preferAndroidUsb] is on. */
    @Volatile var matchDacRate = true

    /** Written on the playback thread when a format starts playing; read by the badge tick and Audio info. */
    @Volatile var appResample: AppResample? = null
        private set

    /** The codec of the stream being decoded (e.g. "audio/mpeg"), set by the audio renderer before the sink is configured. */
    @Volatile var inputCodec: String? = null

    /** Prefer Android USB and Match DAC rate are on and the song is lossy, so the lossy rule applies (plan decision 6),
     *  even when another rule would also have kept its rate. Shown as "Not resampled by the app (lossy song)". */
    @Volatile var lossyKept = false
        private set

    /** Called by [PrecisionAudioSink] when a format is applied: the rate Media3 should be configured with. A lossy song
     *  ([RateFit.isLossy], judged by [inputCodec]) is never resampled by the app. */
    fun fitRate(format: Format): Int {
        val fitting = preferAndroidUsb && matchDacRate
        val lossy = RateFit.isLossy(inputCodec)
        val target = if (fitting) RateFit.target(format.sampleRate, routeManager.fitRates(), routeManager.sdkInt,
            format.channelCount, format.encoderDelay > 0 || format.encoderPadding > 0, lossy) else format.sampleRate
        appResample = if (target != format.sampleRate) AppResample(format.sampleRate, target) else null
        lossyKept = fitting && lossy
        return target
    }

    private var lastTrack = WeakReference<AudioTrack>(null)
    val retirement = OutputRetirement()

    private fun rememberTrack(track: AudioTrack) {
        if (BuildConfig.DIRECT_USB_ENABLED) retirement.remember { track.state == AudioTrack.STATE_UNINITIALIZED }
    }
    private val pcmConverter = PcmOutputConverter()

    data class Startup(
        val sampleRate: Int,
        val capacityFrames: Int,
        val originalFrames: Int?,
        val requestedFrames: Int?,
        val actualFrames: Int?,
        val status: String
    ) {
        fun json() = JSONObject().put("sampleRate", sampleRate).put("capacityFrames", capacityFrames)
            .put("originalThresholdFrames", originalFrames ?: JSONObject.NULL)
            .put("requestedThresholdFrames", requestedFrames ?: JSONObject.NULL)
            .put("actualThresholdFrames", actualFrames ?: JSONObject.NULL).put("status", status)
    }

    @Volatile var startup: Startup? = null
        private set

    data class PcmOutput(
        val requestedSampleRateHz: Int,
        val requestedEncoding: Int,
        val channelCount: Int,
        val audioTrackSampleRateHz: Int,
        val audioTrackEncoding: Int,
        val strategy: String,
        val preferredDevice: String?,
        val requestedBufferBytes: Int,
        val fallbackReason: String? = null
    ) {
        fun json() = JSONObject().put("requestedSampleRateHz", requestedSampleRateHz)
            .put("requestedEncoding", requestedEncoding)
            .put("channelCount", channelCount)
            .put("audioTrackSampleRateHz", audioTrackSampleRateHz)
            .put("audioTrackEncoding", audioTrackEncoding)
            .put("strategy", strategy)
            .put("preferredDevice", preferredDevice ?: JSONObject.NULL)
            .put("fallbackReason", fallbackReason ?: JSONObject.NULL)
            .put("requestedBufferBytes", requestedBufferBytes)
            .put("limits", "AudioTrack request and client format; not a measured mixer, HAL or physical DAC format.")
    }

    @Volatile var pcmOutput: PcmOutput? = null
        private set

    fun outputJson(): JSONObject? = pcmOutput?.json()?.put("routedDevice", routeManager.getRoutedDeviceName())

    // Base AudioTrackAudioOutputProvider without modifying TrackBuilder encoding underneath float config
    private val baseProvider: AudioOutputProvider by lazy {
        outputProviderOverride?.let { return@lazy it }
        val builder = if (appContext != null) {
            AudioTrackAudioOutputProvider.Builder(appContext)
        } else {
            throw IllegalStateException("Context required for AudioTrackAudioOutputProvider")
        }
        builder.build()
    }

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
        return baseProvider.getFormatSupport(formatConfig)
    }

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        return baseProvider.getOutputConfig(formatConfig)
    }

    override fun getAudioOutput(outputConfig: AudioOutputProvider.OutputConfig): AudioOutput {
        val manager = routeManager
        return synchronized(manager) { openOutput(outputConfig, manager) }
    }

    private fun openOutput(outputConfig: AudioOutputProvider.OutputConfig, manager: UsbRouteManager): AudioOutput {
        val preferUsb = manager.activeDecision.preferAndroidUsb
        val eligiblePcm = outputConfig.encoding == C.ENCODING_PCM_FLOAT &&
            outputConfig.channelMask == AudioFormat.CHANNEL_OUT_STEREO &&
            !outputConfig.isOffload && !outputConfig.isTunneling
        val (decision, token) = manager.applyRouteForOutput(
            preferAndroidUsb = preferUsb && eligiblePcm,
            sampleRateHz = outputConfig.sampleRate,
            channelMask = outputConfig.channelMask,
            sourceBitDepth = sourceBitDepthProvider?.invoke()
        )
        if (preferUsb && !eligiblePcm) {
            manager.setPreference(true)
            manager.fallbackToNormal("USB preference requires stereo float PCM")
        }
        val targetEncoding = decision.targetEncoding
        val isConverting = decision.isUsbActive && targetEncoding != PcmTargetEncoding.PCM_FLOAT
        val isLegacyUsb = decision.isUsbActive && manager.sdkInt in 30..33

        var openedConfig = if (isConverting) {
            val media3Encoding = when (targetEncoding) {
                PcmTargetEncoding.PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
                PcmTargetEncoding.PCM_32BIT -> C.ENCODING_PCM_32BIT
                PcmTargetEncoding.PCM_16BIT -> C.ENCODING_PCM_16BIT
                PcmTargetEncoding.PCM_FLOAT -> C.ENCODING_PCM_FLOAT
            }
            val frameBytes = targetEncoding.frameBytes(2)
            val minBuf = AudioTrack.getMinBufferSize(decision.sampleRateHz, decision.channelMask, decision.acceptedEncoding)
            val floatFrames = outputConfig.bufferSize / PcmTargetEncoding.PCM_FLOAT.frameBytes(2)
            val alignedMinimum = if (minBuf > 0) (minBuf + frameBytes - 1) / frameBytes * frameBytes else 0
            val alignedBufferSize = maxOf(floatFrames * frameBytes, alignedMinimum)

            outputConfig.buildUpon()
                .setEncoding(media3Encoding)
                .setSampleRate(decision.sampleRateHz)
                .setChannelMask(decision.channelMask)
                .setBufferSize(alignedBufferSize)
                .build()
        } else if (isLegacyUsb) {
            val frameBytes = PcmTargetEncoding.PCM_FLOAT.frameBytes(2)
            val minimum = AudioTrack.getMinBufferSize(outputConfig.sampleRate, outputConfig.channelMask, AudioFormat.ENCODING_PCM_FLOAT)
            val size = AndroidUsbBufferRules.bytes(minimum, outputConfig.bufferSize, frameBytes, true, true)
            if (size < outputConfig.bufferSize) {
                outputConfig.buildUpon().setBufferSize(size).build()
            } else {
                manager.fallbackToNormal("USB minimum buffer is unavailable")
                outputConfig
            }
        } else {
            outputConfig
        }

        fun openNormal(reason: String): AudioOutput {
            manager.fallbackToNormal(reason)
            openedConfig = outputConfig
            return baseProvider.getAudioOutput(outputConfig)
        }

        val usbDeviceId = if (decision.isUsbActive) decision.targetUsbDevice?.id else null
        val parkedTrack = takeParked(openedConfig, usbDeviceId)
        // A fresh AudioTrackAudioOutput gives Media3 a new position tracker and written-byte count on the reused track.
        // The parked track still carries its first output's routing listener, so this one passes none.
        var baseOutput = if (parkedTrack != null) AudioTrackAudioOutput(parkedTrack, openedConfig, null, MAX_PLAYBACK_SPEED, clock) else try {
            baseProvider.getAudioOutput(openedConfig)
        } catch (e: AudioOutputProvider.InitializationException) {
            if (!manager.activeDecision.isUsbActive) throw e
            openNormal("USB output initialization failed")
        }
        if (isLegacyUsb && manager.activeDecision.isUsbActive) {
            val usbTrack = (baseOutput as? AudioTrackAudioOutput)?.audioTrack
            // Android 11 rebuilds the track whenever its selected device changes, even to the device it already plays
            // to. On the single direct USB output that rebuild collides with the old track and the DAC output opens
            // twice (audible click at Play), so a track the policy already routed to the DAC is left as it is.
            val alreadyRouted = usbTrack?.routedDevice?.id == decision.targetUsbDevice?.id
            if (usbTrack != null && !alreadyRouted && !usbTrack.setPreferredDevice(decision.targetUsbDevice)) {
                rememberTrack(usbTrack)
                baseOutput.release()
                baseOutput = openNormal("Device preference rejected by platform")
            }
        }

        val track = (baseOutput as? AudioTrackAudioOutput)?.audioTrack
        if (track != null) {
            lastTrack = WeakReference(track)
            rememberTrack(track)
            manager.registerActiveTrack(track)
            configureTrackStartup(track, openedConfig.sampleRate)
            val finalDecision = manager.activeDecision
            pcmOutput = PcmOutput(
                requestedSampleRateHz = outputConfig.sampleRate,
                requestedEncoding = outputConfig.encoding,
                channelCount = track.channelCount,
                audioTrackSampleRateHz = track.sampleRate,
                audioTrackEncoding = track.audioFormat,
                strategy = finalDecision.strategy,
                preferredDevice = finalDecision.usbDeviceName,
                requestedBufferBytes = openedConfig.bufferSize,
                fallbackReason = finalDecision.fallbackReason
            )
        }

        val usbOutput = if (manager.activeDecision.isUsbActive) {
            ParkingAudioOutput(baseOutput, track, openedConfig, usbDeviceId) { manager.releaseOutput(token) }
        } else null
        return when {
            openedConfig.encoding != outputConfig.encoding -> ConvertingAudioOutput(
                delegate = usbOutput ?: baseOutput,
                session = PcmOutputSession(pcmConverter, channelCount = 2, targetEncoding = targetEncoding),
                onRelease = if (usbOutput == null) ({ manager.releaseOutput(token) }) else null
            )
            usbOutput != null -> usbOutput
            else -> baseOutput
        }
    }

    private companion object {
        /** One slot for every deck: the direct USB output takes one client, so a second parked track is never kept. */
        val parkLock = Any()
        var slot: Slot? = null
        /** AudioTrackAudioOutputProvider.Builder's default, which [baseProvider] uses. */
        const val MAX_PLAYBACK_SPEED = 8f
    }

    private class Slot(val rule: ParkedOutput<AudioOutputProvider.OutputConfig>, val track: AudioTrack, val releaseRoute: () -> Unit)

    /** Reuses this provider's parked track for [config], or frees any parked track (any deck) before a new one opens. */
    private fun takeParked(config: AudioOutputProvider.OutputConfig, usbDeviceId: Int?): AudioTrack? {
        synchronized(parkLock) {
            val s = slot ?: return null
            if (OutputParking.onOpen(s.rule, this, config, usbDeviceId, s.track.state == AudioTrack.STATE_INITIALIZED,
                    SystemClock.uptimeMillis()) == OutputParking.Open.REUSE) { slot = null; return s.track }
        }
        dropParked()
        return null
    }

    private fun park(track: AudioTrack, config: AudioOutputProvider.OutputConfig, usbDeviceId: Int?, releaseRoute: () -> Unit): Boolean {
        val connected = usbDeviceId != null && routeManager.router.getConnectedUsbOutputs().any { it.id == usbDeviceId }
        if (!OutputParking.shouldPark(usbActive = true, connected, track.state == AudioTrack.STATE_INITIALIZED)) return false
        try { track.pause(); track.flush() } catch (_: IllegalStateException) { return false }
        dropParked()
        synchronized(parkLock) { slot = Slot(ParkedOutput(config, usbDeviceId!!, this, SystemClock.uptimeMillis()), track, releaseRoute) }
        Handler(Looper.myLooper() ?: Looper.getMainLooper()).postDelayed({
            dropParked { OutputParking.expired(it.rule, SystemClock.uptimeMillis()) }
        }, OutputParking.HOLD_MS)
        return true
    }

    /** The USB DAC went away: free any parked track now instead of at the next open or the hold timeout. */
    fun releaseParkedOutput() = dropParked()

    /** Releases the parked track synchronously, so the next track never overlaps it on the single direct output. */
    private fun dropParked(only: (Slot) -> Boolean = { true }) {
        // The track goes inside the lock; the route release takes the route manager's lock, so it runs after.
        val dropped = synchronized(parkLock) {
            slot?.takeIf(only)?.also { slot = null; try { it.track.release() } catch (_: Exception) {} }
        } ?: return
        dropped.releaseRoute()
    }

    /** A USB-active output. When Media3 releases it, its track is parked for the next open instead of freed. */
    private inner class ParkingAudioOutput(
        private val base: AudioOutput,
        private val track: AudioTrack?,
        private val config: AudioOutputProvider.OutputConfig,
        private val usbDeviceId: Int?,
        private val releaseRoute: () -> Unit
    ) : ForwardingAudioOutput(base) {
        private val listeners = ArrayList<AudioOutput.Listener>()
        override fun addListener(listener: AudioOutput.Listener) { listeners += listener; super.addListener(listener) }
        override fun removeListener(listener: AudioOutput.Listener) { listeners -= listener; super.removeListener(listener) }

        override fun release() {
            if (track != null && park(track, config, usbDeviceId, releaseRoute)) {
                listeners.forEach(base::removeListener)
                // DefaultAudioSink counts each release until onReleased arrives; Media3 posts it the same way.
                val released = listeners.toList(); listeners.clear()
                Handler(Looper.myLooper() ?: Looper.getMainLooper()).post { released.forEach { it.onReleased() } }
                return
            }
            try {
                super.release()
            } finally {
                releaseRoute()
            }
        }
    }

    override fun addListener(listener: AudioOutputProvider.Listener) {
        baseProvider.addListener(listener)
    }

    override fun removeListener(listener: AudioOutputProvider.Listener) {
        baseProvider.removeListener(listener)
    }

    private var clock: Clock = Clock.DEFAULT

    override fun setClock(clock: Clock) {
        this.clock = clock
        baseProvider.setClock(clock)
    }

    override fun release() {
        dropParked { it.rule.owner === this }
        baseProvider.release()
    }

    // Backwards-compatible getAudioTrack for tests / legacy sinks
    override fun getAudioTrack(
        config: AudioSink.AudioTrackConfig,
        attributes: AudioAttributes,
        sessionId: Int,
        context: Context?
    ): AudioTrack {
        val decision = routeManager.activeDecision
        val isUsb = decision.isUsbActive
        val encoding = if (isUsb) decision.acceptedEncoding else config.encoding
        val builder = AudioTrack.Builder()
            .setAudioAttributes(attributes.audioAttributesV21.audioAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(config.sampleRate)
                    .setChannelMask(config.channelConfig)
                    .setEncoding(encoding)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(config.bufferSize)
            .setSessionId(sessionId)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
        val track = builder.build()
        lastTrack = WeakReference(track)
        rememberTrack(track)
        routeManager.registerActiveTrack(track)
        configureTrackStartup(track, config.sampleRate)
        pcmOutput = PcmOutput(
            config.sampleRate, config.encoding, track.channelCount, track.sampleRate, track.audioFormat,
            decision.strategy, decision.usbDeviceName, config.bufferSize, decision.fallbackReason
        )
        return track
    }

    private fun configureTrackStartup(track: AudioTrack, sampleRate: Int) {
        val pcm = track.audioFormat in setOf(
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            AudioFormat.ENCODING_PCM_32BIT,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        if (Build.VERSION.SDK_INT < 31 || !pcm || track.isOffloadedPlayback) {
            startup = Startup(
                sampleRate, track.bufferCapacityInFrames, null, null, null,
                if (Build.VERSION.SDK_INT < 31) "Platform startup threshold (Android 11)" else "Encoded/offloaded output unchanged"
            )
            return
        }
        val original = track.startThresholdInFrames
        val requested = minOf(original, (sampleRate / 10).coerceAtLeast(1))
        try {
            val actual = track.setStartThresholdInFrames(requested)
            startup = Startup(
                sampleRate, track.bufferCapacityInFrames, original, requested, actual,
                if (actual <= requested) "Local PCM startup threshold applied" else "Platform clamped startup threshold"
            )
        } catch (_: Exception) {
            startup = Startup(
                sampleRate, track.bufferCapacityInFrames, original, requested, null,
                "Platform rejected startup threshold; default retained"
            )
        }
    }

    internal class ConvertingAudioOutput(
        val delegate: AudioOutput,
        val session: PcmOutputSession,
        val onRelease: (() -> Unit)? = null
    ) : ForwardingAudioOutput(delegate) {
        override fun write(audioData: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
            return session.write(audioData, presentationTimeUs) { buffer, size, timeUs ->
                val posBefore = buffer.position()
                val fullyHandled = delegate.write(buffer, encodedAccessUnitCount, timeUs)
                val bytesWritten = buffer.position() - posBefore
                if (bytesWritten > 0) bytesWritten else if (fullyHandled) size else 0
            }
        }

        override fun flush() {
            session.flush()
            super.flush()
        }

        override fun release() {
            session.flush()
            try {
                super.release()
            } finally {
                onRelease?.invoke()
            }
        }
    }
}

// Typealias so existing code expecting LocalAudioTrackProvider continues seamlessly
typealias LocalAudioTrackProvider = LocalAudioOutputProvider
