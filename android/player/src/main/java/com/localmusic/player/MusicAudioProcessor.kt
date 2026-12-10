@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.localmusic.player

import android.content.Context
import android.os.Handler
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.localmusic.core.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Reuses output/filter buffers. Controls are immutable and published from the service thread. */
class MusicAudioProcessor:BaseAudioProcessor(){
    internal var outputAsFloat=false
    data class Pcm(val sampleRateHz:Int,val channelCount:Int,val inputEncoding:Int,val outputEncoding:Int)
    @Volatile var lastPcm:Pcm?=null
        private set
    @Volatile var configuration=DspConfiguration()
    private var applied:DspConfiguration?=null
    private var format:AudioProcessor.AudioFormat?=null
    private val kernel=DspKernel()
    var clock: () -> Long = { android.os.SystemClock.uptimeMillis() }
    @Volatile var lastClipUptimeMs: Long = 0L
        internal set
    @Volatile var totalClippedSamples: Long = 0L
        internal set
    var onClippingSummary: ((processor: MusicAudioProcessor, totalClipped: Long) -> Unit)? = null
    private var lastPublishedClipUptimeMs: Long = 0L

    fun resetClipping() {
        kernel.resetClipping()
        totalClippedSamples = 0L
        lastClipUptimeMs = 0L
        lastPublishedClipUptimeMs = 0L
    }

    override fun onConfigure(input:AudioProcessor.AudioFormat):AudioProcessor.AudioFormat {
        val supported=if(outputAsFloat)PrecisionAudioSink.PCM_ENCODINGS else setOf(C.ENCODING_PCM_16BIT,C.ENCODING_PCM_24BIT,C.ENCODING_PCM_32BIT,C.ENCODING_PCM_FLOAT)
        if(input.encoding !in supported)throw AudioProcessor.UnhandledAudioFormatException(input)
        return if(outputAsFloat)AudioProcessor.AudioFormat(input.sampleRate,input.channelCount,C.ENCODING_PCM_FLOAT)else input
    }
    override fun onFlush(){
        kernel.reset()
        applied=null
        format=null
        lastPcm=null
        totalClippedSamples = 0L
        lastClipUptimeMs = 0L
        lastPublishedClipUptimeMs = 0L
    }
    override fun queueInput(input:ByteBuffer){
        // Media3 can pass its shared EMPTY_BUFFER while draining the pipeline.
        // Do not copy it into itself or replace PCM still waiting for the sink.
        if(!input.hasRemaining())return
        val current=configuration
        if(current!=applied||format!=inputAudioFormat){
            kernel.configure(inputAudioFormat.sampleRate,inputAudioFormat.channelCount,current)
            kernel.reset()
            applied=current
            format=inputAudioFormat
            lastPcm=Pcm(inputAudioFormat.sampleRate,inputAudioFormat.channelCount,inputAudioFormat.encoding,if(outputAsFloat)C.ENCODING_PCM_FLOAT else inputAudioFormat.encoding)
            totalClippedSamples = 0L
            lastClipUptimeMs = 0L
            lastPublishedClipUptimeMs = 0L
        }
        val encoding=inputAudioFormat.encoding;val bytes=when(encoding){
            C.ENCODING_PCM_8BIT->1
            C.ENCODING_PCM_16BIT,C.ENCODING_PCM_16BIT_BIG_ENDIAN->2
            C.ENCODING_PCM_24BIT,C.ENCODING_PCM_24BIT_BIG_ENDIAN->3
            else->4}
        val channels=inputAudioFormat.channelCount
        require(input.remaining()%(bytes*channels)==0){"Decoder returned partial PCM frames."}
        val output=replaceOutputBuffer(input.remaining()/bytes*(if(outputAsFloat)4 else bytes)).order(ByteOrder.LITTLE_ENDIAN)
        val bypass=!current.settings.eqEnabled&&current.replayGain.gainDb(current.settings.replayGain)==0.0
        if(!outputAsFloat&&bypass){output.put(input);output.flip();return}
        val bigEndian=encoding==C.ENCODING_PCM_16BIT_BIG_ENDIAN||encoding==C.ENCODING_PCM_24BIT_BIG_ENDIAN||encoding==C.ENCODING_PCM_32BIT_BIG_ENDIAN
        input.order(if(bigEndian)ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
        var channel=0
        val clippedBefore = kernel.clippedSamples
        while(input.hasRemaining()){
            val sample=when(encoding){
                C.ENCODING_PCM_8BIT->((input.get().toInt()and 255)-128)/128.0
                C.ENCODING_PCM_16BIT,C.ENCODING_PCM_16BIT_BIG_ENDIAN->input.short/32768.0
                C.ENCODING_PCM_24BIT,C.ENCODING_PCM_24BIT_BIG_ENDIAN->{
                    val a=input.get().toInt()and 255;val b=input.get().toInt()and 255;val c=input.get().toInt()and 255
                    val bits=if(bigEndian)(a shl 16)or(b shl 8)or c else a or(b shl 8)or(c shl 16)
                    ((bits shl 8)shr 8)/8388608.0}
                C.ENCODING_PCM_32BIT,C.ENCODING_PCM_32BIT_BIG_ENDIAN->input.int/2147483648.0
                else->input.float.toDouble()
            }
            val value=if(bypass){if(sample.isFinite())sample else 0.0}else kernel.sample(sample,channel)
            when(if(outputAsFloat)C.ENCODING_PCM_FLOAT else encoding){
                C.ENCODING_PCM_16BIT->output.putShort((value*32768).roundToInt().coerceIn(-32768,32767).toShort())
                C.ENCODING_PCM_24BIT->{val bits=(value*8388608).roundToInt().coerceIn(-8388608,8388607);output.put(bits.toByte());output.put((bits shr 8).toByte());output.put((bits shr 16).toByte())}
                C.ENCODING_PCM_32BIT->output.putInt((value*2147483648.0).toLong().coerceIn(Int.MIN_VALUE.toLong(),Int.MAX_VALUE.toLong()).toInt())
                else->output.putFloat(value.toFloat())
            }
            channel++;if(channel==channels)channel=0
        }
        val clippedAfter = kernel.clippedSamples
        val bufferClips = clippedAfter - clippedBefore
        if (bufferClips > 0) {
            totalClippedSamples += bufferClips
            val now = clock()
            lastClipUptimeMs = now
            if (now - lastPublishedClipUptimeMs >= 100L) {
                lastPublishedClipUptimeMs = now
                onClippingSummary?.invoke(this, totalClippedSamples)
            }
        }
        output.flip()
    }
}

class MusicRenderers(context:Context,private val processor:MusicAudioProcessor,
    private val output:LocalAudioOutputProvider=LocalAudioOutputProvider(context)):DefaultRenderersFactory(context){
    public override fun buildAudioSink(context:Context,enableFloatOutput:Boolean,enableAudioTrackPlaybackParams:Boolean):AudioSink {
        val sink=DefaultAudioSink.Builder(context).setEnableFloatOutput(true)
            .setAudioOutputProvider(output).build()
        return PrecisionAudioSink(sink,processor,output::fitRate)
    }
    override fun buildAudioRenderers(context:Context,extensionRendererMode:Int,mediaCodecSelector:MediaCodecSelector,
        enableDecoderFallback:Boolean,audioSink:AudioSink,eventHandler:Handler,eventListener:AudioRendererEventListener,out:ArrayList<Renderer>) {
        super.buildAudioRenderers(context,extensionRendererMode,mediaCodecSelector,enableDecoderFallback,audioSink,eventHandler,eventListener,out)
        val index=out.indexOfFirst{it.javaClass==MediaCodecAudioRenderer::class.java}
        if(index>=0)out[index]=CodecRecordingAudioRenderer(context,codecAdapterFactory,mediaCodecSelector,enableDecoderFallback,
            eventHandler,eventListener,audioSink,output)
    }
}

/** Media3 1.10.1 calls onInputFormatChanged when it reads a stream's format, and configures the sink only later, when
 *  that stream's first decoded output arrives (also for a gapless next song). So the codec recorded here is the one
 *  [LocalAudioOutputProvider.fitRate] sees; the sink itself only receives decoded PCM. */
private class CodecRecordingAudioRenderer(context:Context,codecAdapterFactory:MediaCodecAdapter.Factory,selector:MediaCodecSelector,
    enableDecoderFallback:Boolean,eventHandler:Handler,eventListener:AudioRendererEventListener,sink:AudioSink,
    private val output:LocalAudioOutputProvider):MediaCodecAudioRenderer(context,codecAdapterFactory,selector,enableDecoderFallback,eventHandler,eventListener,sink) {
    override fun onInputFormatChanged(formatHolder:FormatHolder):DecoderReuseEvaluation? {
        output.inputCodec=formatHolder.format?.sampleMimeType
        return super.onInputFormatChanged(formatHolder)
    }
}

/** Reconfigure output without changing media items, occurrence identity or pause intent. */
internal fun reprepareForAudioRoute(player:ExoPlayer):Boolean {
    if(player.mediaItemCount==0||player.playbackState !in listOf(Player.STATE_READY,Player.STATE_BUFFERING))return false
    val index=player.currentMediaItemIndex
    if(index !in 0 until player.mediaItemCount)return false
    val position=player.currentPosition.coerceAtLeast(0)
    val playing=player.playWhenReady
    player.stop();player.seekTo(index,position);player.prepare();player.playWhenReady=playing
    return true
}
