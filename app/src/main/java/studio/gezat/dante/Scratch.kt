package studio.gezat.dante

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp

/**
 * The cover as a record. The player itself answers a finger far too slowly, so a stretch of the song around the needle is kept decoded here
 * and played by a short sound buffer of its own, forwards or backwards, at whatever speed the hand gives it. When the hand lets go it runs
 * back up to speed and the player takes over at that spot.
 */
object Scratch {
    private val pool = Executors.newSingleThreadExecutor(); private val h = Handler(Looper.getMainLooper())
    private class Side(val id: Long, val x: ShortArray, val from: Long, val rate: Int) { val n = x.size / 2 }
    @Volatile private var side: Side? = null; @Volatile private var wanted = 0L
    /* hand: the record follows 'goal'. free: it turns by itself towards 'speed' */
    @Volatile private var goal = 0.0; @Volatile private var hand = false; @Volatile private var speed = 1.0; @Volatile private var ease = .12; @Volatile private var live = false; @Volatile private var mute = false; @Volatile private var at = 0.0; @Volatile private var out = false
    private var thread: Thread? = null; private var after: Runnable? = null
    fun on() = live
    /** where the needle is, in ms, or -1 while the player has it */
    fun pos() = side?.let { if (live) it.from + (at * 1000 / it.rate).toLong() else -1L } ?: -1L

    /** decodes the song around ms, so the first touch already has sound */
    fun load(c: Context, id: Long, ms: Long, done: (Boolean) -> Unit) {
        val s = side; if (s != null && s.id == id && ms > s.from + (if (s.from > 0) 6000 else 0) && ms < s.from + s.n * 1000L / s.rate - 9000) return done(true); if (live) return done(s != null && s.id == id); wanted = id
        pool.execute {
            if (wanted != id) return@execute; val a = (ms - 14_000).coerceAtLeast(0)
            val r = runCatching { Heat.Reader(c, id).use { r -> var o = ShortArray(r.rate * 2 * 46); var n = 0; var first = -1L; r.from(a * 1000, { n >= r.rate * 45 }) { l, q, m, _, us -> if (first < 0) first = us; if (o.size < (n + m) * 2) o = o.copyOf((n + m) * 2 + 16384); for (i in 0 until m) { o[(n + i) * 2] = (l[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort(); o[(n + i) * 2 + 1] = (q[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }; n += m }; Side(id, o.copyOf(n * 2), first.coerceAtLeast(0) / 1000, r.rate) } }.onFailure { Log.w("Dante", "scratch", it) }.getOrNull()
            if (wanted == id && !live) side = r; h.post { done(r != null) }
        }
    }

    /* the finger touches on one thread and the record starts on another: what the hand does in between is kept, not lost */
    private var early = 0.0; private var due = false
    @Synchronized fun touch() { early = 0.0; due = true }
    @Synchronized private fun caught(s: Side) { goal = (at + early * s.rate / 1000).coerceIn(0.0, s.n - 2.0); early = 0.0; due = false }
    fun down(ms: Long) { val s = side ?: run { due = false; return }; after?.let { h.removeCallbacks(it) }; after = null; out = false; if (!live) { at = ((ms - s.from) * s.rate / 1000.0).coerceIn(0.0, s.n - 2.0); speed = 1.0; caught(s); hand = true; live = true; Engine.quiet(true); spin(s) } else { caught(s); hand = true } }
    /** the hand moved the record by this many milliseconds of music */
    @Synchronized fun move(ms: Double) { val s = side ?: return; if (due) { early += ms; return }; goal = (goal + ms * s.rate / 1000).coerceIn(0.0, s.n - 2.0) }
    fun cut(y: Boolean) { mute = y }
    /** how: "" let go, "back" spin it backwards first, "brake" let it run down */
    fun up(how: String) {
        if (!live) return; hand = false
        when (how) { "back" -> { speed = -5.5; ease = .1; h.postDelayed({ if (live && !hand) { speed = 1.0; ease = .16 } }, 650); land(1500) }; "brake" -> { speed = 0.0; ease = .35; val r = Runnable { stop(false) }; after = r; h.postDelayed(r, 1500) }; else -> { speed = 1.0; ease = .1; land(420) } }
    }
    /* back to the player: it starts underneath, and only once it really sounds does the record fade */
    private fun land(ms: Long) { after?.let { h.removeCallbacks(it) }; val r = Runnable { if (live && !hand) { val p = pos(); val t0 = System.nanoTime(); Engine.resumeAt(p + 90) { val late = (System.nanoTime() - t0) / 1_000_000; Log.i("Dante", "record to player: ${late} ms"); if (live && !hand) { out = true; h.postDelayed({ if (out) end() }, 140) } } } }; after = r; h.postDelayed(r, ms) }
    private fun stop(go: Boolean) { if (!live) return; val p = pos(); end(); Engine.landed(p, go) }
    private fun end() { live = false; out = false; mute = false; Engine.quiet(false) }
    fun off() { if (live) { after?.let { h.removeCallbacks(it) }; end() } }
    fun drop() { off(); side = null; wanted = 0 }

    private fun spin(s: Side) {
        val fmt = AudioFormat.Builder().setSampleRate(s.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(); val least = AudioTrack.getMinBufferSize(s.rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        thread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val t = runCatching { AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setBufferSizeInBytes(least).build() }.getOrNull() ?: return@Thread
            val B = 192; val o = ShortArray(B * 2); var v = 1.0; var g = 0f; val x = s.x; val top = Engine.loud(); runCatching { t.bufferSizeInFrames = maxOf(B * 3, least / 4 / 2) }; t.play()
            while (live) {
                /* the hand is reported about sixty times a second; between two reports the record glides, so the sound has no steps in it */
                for (i in 0 until B) {
                    if (hand) { val want = (goal - at) / (s.rate * .022); v += (want - v) * .004 } else v += (speed - v) * (1 - exp(-1 / (ease * s.rate)))
                    at = (at + v).coerceIn(0.0, s.n - 3.0); val k = at.toInt(); val f = (at - k).toFloat(); val m = abs(v).toFloat(); val loud = if (mute || out) 0f else minOf(1f, m * 5f) * minOf(1f, 1.6f / maxOf(1.6f, m)).let { q -> if (m > 1.6f) .5f + .5f * q else 1f } * top; g += (loud - g) * (if (out) .0009f else .004f)
                    /* faster than normal: a few neighbours are averaged, which keeps the squeal out */
                    val w = m.toInt().coerceIn(1, 6); var l = 0f; var r = 0f; for (q in 0 until w) { val a = (k + q).coerceAtMost(s.n - 2) * 2; l += x[a] * (1 - f) + x[a + 2] * f; r += x[a + 1] * (1 - f) + x[a + 3] * f }
                    o[i * 2] = (l / w * g).toInt().toShort(); o[i * 2 + 1] = (r / w * g).toInt().toShort()
                }
                if (t.write(o, 0, B * 2) < 0) break
            }
            runCatching { t.pause(); t.flush() }; t.release()
        }, "record").also { it.start() }
    }
}
