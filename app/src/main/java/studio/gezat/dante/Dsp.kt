package studio.gezat.dante

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.*
import kotlin.random.Random

/** What the Sound screen and Audio output settings ask for. */
data class Sound(
    val on: Boolean = false, val bands: List<Float> = List(10) { 0f }, val bass: Float = 0f, val width: Float = 0f, val pre: Float = 0f, val balance: Float = 0f,
    val limiter: Boolean = true, val mono: Boolean = false, val dither: Boolean = true,
    /** headphone correction: a pre-amp and ten gains in dB, on top of the equalizer */
    val phones: List<Double>? = null
) { val idle get() = !mono && phones == null && (!on || (bands.all { it == 0f } && bass == 0f && width == 0f && pre == 0f && balance == 0f)) }

/** Ten-band equalizer, bass, width, balance, mono and limiter, worked out on 16-bit audio. Untouched when everything is off. */
class Dsp : BaseAudioProcessor() {
    @Volatile var sound = Sound()
    private var made: Sound? = null
    private var rate = 0
    private var ch = 2
    private var k = Array(0) { DoubleArray(5) }
    private var z = Array(0) { DoubleArray(0) }
    private var env = 1.0
    /* one song louder or quieter than the rest: what counts now, and what counts from the next song on */
    @Volatile private var now = 1f; @Volatile private var next = 1f; private var g1 = 1f; private var ended = false
    fun levels(a: Float, b: Float) { now = a; next = b }
    override fun onQueueEndOfStream() { ended = true }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onFlush() { if (ended) { now = next; g1 = now }; ended = false }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(f)
        return f
    }

    private fun peak(hz: Double, db: Double, q: Double = 1.1): DoubleArray {
        val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val al = sin(w) / (2 * q); val a0 = 1 + al / a
        return doubleArrayOf((1 + al * a) / a0, -2 * cos(w) / a0, (1 - al * a) / a0, -2 * cos(w) / a0, (1 - al / a) / a0)
    }

    private fun shelf(hz: Double, db: Double): DoubleArray {
        val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate; val c = cos(w); val b = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0); val a0 = (a + 1) + (a - 1) * c + b
        return doubleArrayOf(a * ((a + 1) - (a - 1) * c + b) / a0, 2 * a * ((a - 1) - (a + 1) * c) / a0, a * ((a + 1) - (a - 1) * c - b) / a0, -2 * ((a - 1) + (a + 1) * c) / a0, ((a + 1) + (a - 1) * c - b) / a0)
    }

    private fun make(s: Sound) {
        val r = inputAudioFormat.sampleRate; val c = inputAudioFormat.channelCount
        if (s === made && r == rate && c == ch) return
        rate = r; ch = c; made = s
        val l = ArrayList<DoubleArray>()
        s.phones?.let { p -> FREQ.forEachIndexed { i, hz -> if (p[i + 1] != 0.0 && hz < rate * .46) l.add(peak(hz, p[i + 1], 1.41)) } }
        if (s.on) {
            FREQ.forEachIndexed { i, hz -> if (s.bands[i] != 0f && hz < rate * .46) l.add(peak(hz, s.bands[i].toDouble())) }
            if (s.bass > 0) l.add(shelf(105.0, s.bass * .1))
        }
        if (l.size != k.size || z.size != c) z = Array(c) { DoubleArray(l.size * 2) }
        k = l.toTypedArray()
    }

    /** for the tests: what leaves this stage */
    @Volatile var tap: java.io.OutputStream? = null
    override fun queueInput(input: ByteBuffer) { work(input); tap?.let { t -> val o = output ?: return; val b = ByteArray(o.remaining()); o.duplicate().get(b); runCatching { t.write(b) } } }
    private var output: ByteBuffer? = null
    private fun work(input: ByteBuffer) {
        output = null; val n = input.remaining(); if (n == 0) return
        val out = replaceOutputBuffer(n); output = out; val s = sound
        val to = now
        if (s.idle && to == 1f && g1 == 1f) { out.put(input); out.flip(); return }
        if (s.idle) { level(input, out, n, to); return }
        make(s)
        val frames = n / 2 / ch; val x = DoubleArray(ch); val on = s.on
        if (g1 != to) g1 = to
        val g = g1 * (if (on) 10.0.pow(s.pre / 20.0) else 1.0) * (s.phones?.let { 10.0.pow(it[0] / 20.0) } ?: 1.0); val side = 1 + s.width / 100.0
        val gl = if (on && s.balance > 0) 1 - s.balance / 50.0 else 1.0; val gr = if (on && s.balance < 0) 1 + s.balance / 50.0 else 1.0
        val rel = 1 - exp(-1.0 / (rate * .12))
        for (f in 0 until frames) {
            for (c in 0 until ch) {
                var v = input.short.toDouble() * g; val t = z[c]
                for (i in k.indices) { val q = k[i]; val y = q[0] * v + t[i * 2]; t[i * 2] = q[1] * v - q[3] * y + t[i * 2 + 1]; t[i * 2 + 1] = q[2] * v - q[4] * y; v = y }
                x[c] = v
            }
            if (ch == 2) {
                if (on) { if (side != 1.0) { val m = (x[0] + x[1]) / 2; val d = (x[0] - x[1]) / 2 * side; x[0] = m + d; x[1] = m - d }; x[0] *= gl; x[1] *= gr }
                if (s.mono) { val m = (x[0] + x[1]) / 2; x[0] = m; x[1] = m }
            }
            if (s.limiter || g1 > 1f) {
                var p = 0.0; for (c in 0 until ch) p = max(p, abs(x[c])); val want = if (p > 32000) 32000 / p else 1.0
                env = if (want < env) want else env + (want - env) * rel; for (c in 0 until ch) x[c] *= env
            }
            for (c in 0 until ch) { val d = if (s.dither) Random.nextDouble() - Random.nextDouble() else 0.0; out.putShort((x[c] + d).roundToInt().coerceIn(-32768, 32767).toShort()) }
        }
        input.position(input.limit()); out.flip()
    }

    /* only a level: quick, and never clipping */
    private fun level(input: ByteBuffer, out: ByteBuffer, n: Int, to: Float) {
        val c = inputAudioFormat.channelCount; val hz = inputAudioFormat.sampleRate; val x = FloatArray(c); val step = 1f / (hz * .02f); val rel = 1f / (hz * .12f); var e = env.toFloat(); var g = g1
        for (f in 0 until n / 2 / c) {
            if (g != to) g = if (abs(to - g) <= step * 4) to else g + (if (to > g) step * 4 else -step * 4); var p = 0f; for (q in 0 until c) { x[q] = input.short * g; p = max(p, abs(x[q])) }
            val want = if (p > 32000f) 32000f / p else 1f; e = if (want < e) want else e + (want - e) * rel; for (q in 0 until c) out.putShort((x[q] * e).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        env = e.toDouble(); g1 = g; input.position(input.limit()); out.flip()
    }

    companion object { val FREQ = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0) }
}
