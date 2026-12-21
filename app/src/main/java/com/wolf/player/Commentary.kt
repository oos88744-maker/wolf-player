package com.wolf.player

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * يلتقط "بصمة" الصوت: مستوى الطاقة كل 50ms مع وقت التشغيل الفعلي.
 * نستخدمها لمقارنة صوت الجمهور بين القناة والصوتية.
 */
@UnstableApi
class EnvCapture : TeeAudioProcessor.AudioBufferSink {
    companion object {
        const val SLOT = 50L
        const val N = 4096
        private const val STRIDE = 4
    }

    private val slots = LongArray(N) { -1L }
    private val vals = FloatArray(N)
    private var sr = 48000
    private var ch = 2
    private var enc = C.ENCODING_PCM_16BIT
    private var acc = 0.0
    private var n = 0

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        synchronized(this) {
            sr = if (sampleRateHz > 0) sampleRateHz else 48000
            ch = max(1, channelCount)
            enc = encoding
            acc = 0.0
            n = 0
        }
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        synchronized(this) {
            val bytesPer = when (enc) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_FLOAT -> 4
                else -> 0
            }
            if (bytesPer == 0) return
            val b = buffer.duplicate().order(ByteOrder.nativeOrder())
            val frame = bytesPer * ch
            val per = max(1, sr / 20 / STRIDE)
            val now = SystemClock.elapsedRealtime()
            var k = 0
            var i = b.position()
            val end = b.limit()
            while (i + frame <= end) {
                val s: Double = if (bytesPer == 2) b.getShort(i).toDouble() else b.getFloat(i).toDouble() * 32768.0
                acc += s * s
                n++
                if (n >= per) {
                    push(now + k * SLOT, acc / n)
                    k++
                    acc = 0.0
                    n = 0
                }
                i += frame * STRIDE
            }
        }
    }

    private fun push(t: Long, meanSq: Double) {
        val slot = t / SLOT
        val idx = (slot % N).toInt()
        slots[idx] = slot
        vals[idx] = ln(meanSq + 1.0).toFloat()
    }

    fun clear() {
        synchronized(this) { slots.fill(-1L) }
    }

    fun window(nowSlot: Long, h: Int): FloatArray = synchronized(this) {
        run {
            val out = FloatArray(h)
            for (i in 0 until h) {
                val s = nowSlot - h + i
                val idx = (s % N).toInt()
                out[i] = if (s >= 0 && slots[idx] == s) vals[idx] else Float.NaN
            }
            out
        }
    }
}

/** يحسب فرق التأخير بين القناة والصوتية بمقارنة بصمة الصوت (cross-correlation) */
@UnstableApi
object SyncEstimator {
    class Result(val lagMs: Long, val conf: Float, val margin: Float)

    private const val H = 2400        // آخر 120 ثانية
    private const val MAX_LAG = 1200  // حتى ±60 ثانية

    fun estimate(chan: EnvCapture, comm: EnvCapture): Result? {
        val nowSlot = SystemClock.elapsedRealtime() / EnvCapture.SLOT
        val a = onset(chan.window(nowSlot, H))
        val b = onset(comm.window(nowSlot, H))
        if (a.count { !it.isNaN() } < 700 || b.count { !it.isNaN() } < 700) return null

        val corrs = FloatArray(2 * MAX_LAG + 1) { -2f }
        var best = -2f
        var bestL = 0
        for (lag in -MAX_LAG..MAX_LAG) {
            var sxy = 0.0
            var sxx = 0.0
            var syy = 0.0
            var cnt = 0
            val i0 = max(0, lag)
            val i1 = min(H, H + lag)
            for (i in i0 until i1) {
                val x = a[i]
                val y = b[i - lag]
                if (x.isNaN() || y.isNaN()) continue
                sxy += x * y
                sxx += x * x
                syy += y * y
                cnt++
            }
            if (cnt >= 400 && sxx > 0.0 && syy > 0.0) {
                val c = (sxy / sqrt(sxx * syy)).toFloat()
                corrs[lag + MAX_LAG] = c
                if (c > best) { best = c; bestL = lag }
            }
        }
        if (best <= -1f) return null
        var second = -2f
        for (k in corrs.indices) {
            if (abs(k - MAX_LAG - bestL) > 20 && corrs[k] > second) second = corrs[k]
        }
        return Result(bestL * EnvCapture.SLOT, best, best - second)
    }

    /** يبرز "الارتفاعات المفاجئة" في الصوت (هتاف، صافرة) ويتجاهل الكلام المستمر */
    private fun onset(v: FloatArray): FloatArray {
        val out = FloatArray(v.size) { Float.NaN }
        for (i in v.indices) {
            if (v[i].isNaN()) continue
            var s = 0.0
            var c = 0
            for (j in max(0, i - 10) until i) {
                if (!v[j].isNaN()) { s += v[j]; c++ }
            }
            out[i] = if (c == 0) 0f else max(0.0, v[i] - s / c).toFloat()
        }
        var m = 0.0
        var c = 0
        for (x in out) if (!x.isNaN()) { m += x; c++ }
        if (c > 0) {
            val mean = (m / c).toFloat()
            for (i in out.indices) if (!out[i].isNaN()) out[i] -= mean
        }
        return out
    }
}

/** نفس مصنع المشغل الافتراضي لكن يمرر الصوت على EnvCapture */
@UnstableApi
class TeeRenderersFactory(
    private val ctx: Context,
    private val sink: TeeAudioProcessor.AudioBufferSink
) : RenderersFactory {
    private val base = DefaultRenderersFactory(ctx).setEnableDecoderFallback(true)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

    override fun createRenderers(
        eventHandler: Handler,
        videoRendererEventListener: VideoRendererEventListener,
        audioRendererEventListener: AudioRendererEventListener,
        textRendererOutput: TextOutput,
        metadataRendererOutput: MetadataOutput
    ): Array<Renderer> {
        val rs = base.createRenderers(
            eventHandler, videoRendererEventListener, audioRendererEventListener,
            textRendererOutput, metadataRendererOutput
        )
        val processors: Array<AudioProcessor> = arrayOf(TeeAudioProcessor(sink))
        val audioSink = DefaultAudioSink.Builder(ctx).setAudioProcessors(processors).build()
        val audio = MediaCodecAudioRenderer(
            ctx, MediaCodecSelector.DEFAULT, true, eventHandler, audioRendererEventListener, audioSink
        )
        return rs.map { r -> if (r is MediaCodecAudioRenderer) audio else r }.toTypedArray()
    }
}

/** يقرأ قائمة M3U ويرجع (الاسم، الرابط) */
fun parseM3u(text: String): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    var name: String? = null
    for (raw in text.lines()) {
        val l = raw.trim()
        if (l.startsWith("#EXTINF", true)) {
            name = l.substringAfterLast(",").trim()
        } else if (l.isNotEmpty() && !l.startsWith("#")) {
            val nm = name?.takeIf { it.isNotBlank() } ?: "صوت ${out.size + 1}"
            out.add(nm to l)
            name = null
        }
    }
    return out
}
