package io.github.lizhongpin167.nightwave.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.equalizerHz
import io.github.lizhongpin167.nightwave.data.legacyBand
import java.nio.ByteBuffer
import kotlin.math.*

internal data class Tone(val low: Float, val mid: Float, val high: Float, val level: Boolean,
                         private val overrides: Map<Int, Int> = emptyMap()) {
    constructor(a: Appearance) : this(gain(a.bass), gain(a.middle), gain(a.treble), a.level, a.eqOverrides)
    // Publish a snapshot to both renderers; no map lookups or pow() in the sample loop.
    val gains = equalizerHz.map { hz ->
        overrides[hz]?.let { gain(it) } ?: legacyBand(hz, low, mid, high)
    }
    companion object { private fun gain(db: Int) = 10.0.pow(db.coerceIn(-9, 9) / 20.0).toFloat() }
}

// One constant-Q peaking biquad, transposed direct form II. Double precision
// keeps the two low octaves stable even at high sample rates.
private class Peak(hz: Int, rate: Int, channels: Int) {
    private val valid = hz * 2 < rate
    private val omega = 2 * PI * hz / rate
    private val alpha = sin(omega) / (2 * sqrt(2.0))
    private val cosine = cos(omega)
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)
    private var previous = 1f
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a2 = 0.0

    fun configure(gain: Float): Boolean {
        if (!valid) return false // Center is at or above this stream's Nyquist limit.
        if (gain != previous) {
            previous = gain
            z1.fill(0.0)
            z2.fill(0.0)
            if (gain != 1f) {
                val a = sqrt(gain.toDouble())
                val norm = 1.0 / (1.0 + alpha / a)
                b0 = (1.0 + alpha * a) * norm
                b1 = -2.0 * cosine * norm // a1 == b1
                b2 = (1.0 - alpha * a) * norm
                a2 = (1.0 - alpha / a) * norm
            }
        }
        return gain != 1f
    }

    fun process(input: Double, ch: Int): Double {
        val output = b0 * input + z1[ch]
        z1[ch] = b1 * (input - output) + z2[ch]
        z2[ch] = b2 * input - a2 * output
        return output
    }
}

// Independent filter history for each channel and player; one shared dynamics gain.
internal class ToneFilter(private val rate:Int, channels:Int) {
    private val peaks = Array(equalizerHz.size) { Peak(equalizerHz[it], rate, channels) }
    private val active = peaks.copyOf()
    private var count = 0
    private var configured: Tone? = null
    private val attack = 1f / (rate * channels * .012f)
    private val release = attack / 45
    private var power = .0225f
    private var gain = 1f

    fun bypass(t: Tone): Boolean {
        if (configured !== t) {
            count = 0
            for (i in peaks.indices) {
                if (peaks[i].configure(t.gains[i])) active[count++] = peaks[i]
            }
            if (!t.level) {
                gain = 1f
                power = .0225f
            }
            configured = t
        }
        return count == 0 && !t.level
    }

    fun sample(input:Int, ch:Int, t:Tone):Short {
        if (configured !== t) bypass(t)
        var sample = input.toDouble()
        for (i in 0 until count) sample = active[i].process(sample, ch)
        val y = sample.toFloat()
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
                if(filter.bypass(t)) out.put(inputBuffer)
                else while(inputBuffer.hasRemaining()) for(c in 0 until inputAudioFormat.channelCount)
                    out.putShort(filter.sample(inputBuffer.short.toInt(),c,t))
                out.flip()
            }
        })).build()
}
