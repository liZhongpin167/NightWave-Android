package io.github.lizhongpin167.nightwave.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import io.github.lizhongpin167.nightwave.data.Appearance
import java.nio.ByteBuffer
import kotlin.math.*

internal data class Tone(val low:Float, val mid:Float, val high:Float, val level:Boolean) {
    constructor(a:Appearance):this(gain(a.bass),gain(a.middle),gain(a.treble),a.level)
    companion object { private fun gain(db:Int) = 10.0.pow(db / 20.0).toFloat() }
}

// Two complementary splits, shared gain across channels. Never changes the frame count.
internal class ToneFilter(private val rate:Int, channels:Int) {
    private val lows = FloatArray(channels)
    private val body = FloatArray(channels)
    private fun coefficient(hz:Int) = (1 - exp(-2 * PI * hz / rate)).toFloat()
    private val a = coefficient(200)
    private val b = coefficient(3200)
    private val attack = 1f / (rate * channels * .012f)
    private val release = attack / 45
    private var power = .0225f
    private var gain = 1f
    fun sample(input:Int, ch:Int, t:Tone):Short {
        lows[ch] += a * (input - lows[ch])
        body[ch] += b * (input - body[ch])
        val y = input*t.high + body[ch]*(t.mid-t.high) + lows[ch]*(t.low-t.mid)
        if(t.level) {
            val p = y*y / 1073741824f
            power += (p-power) * if(p>power) attack else release
            val target = (.15f/sqrt(power.coerceAtLeast(.01f))).coerceIn(.15f,1.5f)
            gain += (target-gain) * if(target<gain) attack else release
        } else gain=1f
        return (y*gain).roundToInt().coerceIn(-32768,32767).toShort()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class Studio(context:Context, val tone:()->Tone): DefaultRenderersFactory(context) {
    override fun buildAudioSink(context:Context, enableFloatOutput:Boolean, enableAudioTrackPlaybackParams:Boolean) =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(object:BaseAudioProcessor(){
            private lateinit var filter:ToneFilter
            override fun onConfigure(inputAudioFormat:AudioFormat) =
                if(inputAudioFormat.encoding==C.ENCODING_PCM_16BIT) inputAudioFormat else AudioFormat.NOT_SET
            override fun onFlush() {
                if(inputAudioFormat.channelCount>0) filter=ToneFilter(inputAudioFormat.sampleRate,inputAudioFormat.channelCount)
            }
            override fun queueInput(inputBuffer:ByteBuffer) {
                if (!inputBuffer.hasRemaining()) return
                val t=tone()
                val out=replaceOutputBuffer(inputBuffer.remaining())
                if(!t.level && t.low==1f && t.mid==1f && t.high==1f) out.put(inputBuffer)
                else while(inputBuffer.hasRemaining()) for(c in 0 until inputAudioFormat.channelCount)
                    out.putShort(filter.sample(inputBuffer.short.toInt(),c,t))
                out.flip()
            }
        })).build()
}
