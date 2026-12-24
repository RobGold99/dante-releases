package studio.gezat.dante

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** Puts the DJ (Deck.java) into the player's sound. While it is off, sound passes through untouched. */
@OptIn(UnstableApi::class)
internal class Blend : BaseAudioProcessor() {
    val deck = Deck()
    @Volatile var dj = false
    @Volatile var rate = 0; private set
    private var ended = false; private var on = false; private var ch = 2
    /* renderer time of the first frame the deck has seen, and what is being heard right now: together they say where in the song a frame is */
    @Volatile var base = C.TIME_UNSET; private var now = C.TIME_UNSET; private var due = true; private var cut = true; private var since = 0L; private var stretch = 0L
    @Volatile var heard = 0L; @Volatile var heardAt = 0L

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(f)
        /* while the DJ is on, every song leaves here at the same rate in stereo, so one can run into the next */
        return if (dj && f.channelCount in 1..2) AudioProcessor.AudioFormat(if (rate > 0) rate else f.sampleRate, 2, C.ENCODING_PCM_16BIT) else f
    }
    override fun queueInput(b: ByteBuffer) {
        val n = b.remaining(); if (n == 0) return; val o = outputAudioFormat; val f = n / 2 / ch
        if (!on && dj && o.channelCount == 2) { on = true; deck.begin(inputAudioFormat.sampleRate, ch, rate, false); since = stretch }
        stretch += f
        if (!on || (!dj && !deck.busy && inputAudioFormat.sampleRate == o.sampleRate && ch == o.channelCount)) { on = false; val q = b.asReadOnlyBuffer(); replaceOutputBuffer(n).put(b).flip(); tee(q, n); return }
        val m = deck.run(b, f); val out = replaceOutputBuffer(m * 4); out.asShortBuffer().put(deck.o, 0, m * 2); out.limit(m * 4); tee(out.asReadOnlyBuffer(), m * 4)
    }
    /* test builds only: a copy of everything that goes to the speaker */
    @Volatile var tap: java.io.OutputStream? = null
    private fun tee(b: ByteBuffer, n: Int) { val t = tap ?: return; val a = ByteArray(n); b.get(a, 0, n); runCatching { t.write(a) } }
    override fun onQueueEndOfStream() { ended = true }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onFlush() {
        val smooth = ended && !cut; ended = false; ch = inputAudioFormat.channelCount; rate = outputAudioFormat.sampleRate; stretch = 0; since = 0; if (cut) due = true else base = now; cut = false
        on = (dj || deck.busy) && outputAudioFormat.channelCount == 2; if (on) deck.begin(inputAudioFormat.sampleRate, ch, rate, smooth) else { deck.plan = null; deck.skipped = 0 }
    }
    override fun onReset() { rate = 0; on = false }

    fun frames() = deck.seen()
    /** renderer time, in microseconds, of frame 0 as the deck counts */
    fun start() = if (base == C.TIME_UNSET) C.TIME_UNSET else base + since * 1_000_000L / maxOf(1, inputAudioFormat.sampleRate)

    /** what the player asks of its sound output: the DJ, then the equalizer, then Android's own speed control */
    inner class Chain(d: Dsp) : androidx.media3.common.audio.AudioProcessorChain {
        private val c = DefaultAudioSink.DefaultAudioProcessorChain(this@Blend, d)
        override fun getAudioProcessors(): Array<AudioProcessor> = c.audioProcessors
        override fun applyPlaybackParameters(p: PlaybackParameters) = c.applyPlaybackParameters(p)
        override fun applySkipSilenceEnabled(y: Boolean) = c.applySkipSilenceEnabled(y)
        override fun getMediaDuration(us: Long) = c.getMediaDuration(us)
        override fun getSkippedOutputFrameCount() = c.skippedOutputFrameCount + deck.skipped.coerceAtLeast(0)
    }
    inner class Sink(s: AudioSink) : ForwardingAudioSink(s) {
        private var n = 0
        override fun handleBuffer(b: ByteBuffer, us: Long, count: Int): Boolean { now = us; if (due) { due = false; base = us }; if (dj && n++ % 24 == 0) { val p = super.getCurrentPositionUs(false); if (p != AudioSink.CURRENT_POSITION_NOT_SET) { heard = p; heardAt = System.nanoTime() } }; return super.handleBuffer(b, us, count) }
        override fun flush() { cut = true; super.flush() }
        override fun reset() { cut = true; super.reset() }
    }
}

/** Listens to songs for their beat, and gets the blend between two of them ready while the first one still plays. */
internal object Dj {
    private val pool = Executors.newSingleThreadExecutor { Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT + 5); it.run() }, "dj") }
    private val slow = Executors.newSingleThreadExecutor { Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST); it.run() }, "beats") }
    @Volatile private var run = 0; @Volatile private var known: JSONObject? = null
    fun all(c: Context): JSONObject = known ?: Store.obj(c, "beats.json").also { known = it }

    /** the tempo at both ends of each song, for picking songs that fit together: [start, sure, end, sure, loudness] */
    fun listen(c: Context, ids: List<Long>, emit: (JSONObject) -> Unit) {
        val me = ++run
        slow.execute {
            val a = all(c); var batch = JSONObject(); var n = 0; var at = System.currentTimeMillis()
            for (id in ids) {
                while (System.currentTimeMillis() - Heat.touched < 1500 && run == me) Thread.sleep(300); if (run != me) break; val k = id.toString(); if (synchronized(a) { a.has(k) }) continue
                val v = runCatching { Heat.Reader(c, id).use { r -> val x = r.take(0, 30000); val q = Mix.side(x, r.rate, 0, false); val y = if (r.durUs > 75_000_000) r.take(r.durUs - 32_000_000, 31000) else x; val z = Mix.side(y, r.rate, 0, true); JSONArray().put(bpm(q, r.rate)).put(rd(q.sure)).put(bpm(z, r.rate)).put(rd(z.sure)).put(rd(q.loud)) } }.getOrDefault(JSONArray())
                synchronized(a) { a.put(k, v) }; batch.put(k, v); n++; if (System.currentTimeMillis() - at > 1500) { at = System.currentTimeMillis(); emit(batch); batch = JSONObject(); if (n % 40 == 0) keep(c, a) }
            }
            if (n > 0) keep(c, a); if (run == me) emit(batch.put("done", true))
        }
    }
    private fun bpm(s: Mix.Side, rate: Int) = if (s.period > 0) Math.round(6000.0 * rate / s.period) / 100.0 else 0.0
    private fun rd(d: Double) = Math.round(d * 1000) / 1000.0
    fun hush() { run++ }
    private fun keep(c: Context, a: JSONObject) = Store.write(c, "beats.json", synchronized(a) { a.toString() })

    class Ready(val key: String, val plan: Deck.Plan, val shape: Mix.Shape, val tail: ShortArray, val tailAt: Long, val rate: Int) { var set = false }
    @Volatile var ready: Ready? = null; @Volatile var key = ""; @Volatile var note = ""

    private fun pack(l: FloatArray, r: FloatArray, n: Int, out: ShortArray, at: Int, size: Int) { for (i in 0 until n) { val p = ((at + i) % size) * 2; out[p] = (l[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort(); out[p + 1] = (r[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort() } }
    /* one song decoded from its very first frame, so that a frame number means the same thing every time; at most the last 'keep' frames stay */
    private fun decode(c: Context, s: Part, rate: Int, keep: Int, most: Long, stop: () -> Boolean): Pair<ShortArray, Long> {
        /* a song that starts later or ends earlier than its file: counted from its own start */
        val id = s.id; var skip = s.a * rate / 1000; val end = if (s.b > s.a) (s.b - s.a) * rate / 1000 else 0L; val until = if (end > 0 && (most == 0L || end < most)) end else most
        val ring = ShortArray(keep * 2); var n = 0L; var bend: Deck.Bend? = null; var tmp = ShortArray(0)
        Heat.Reader(c, id).use { r -> r.every({ stop() || (until > 0 && n >= until) }) { l, q, m, hz, _ ->
            if (tmp.size < m * 2) tmp = ShortArray(m * 2); pack(l, q, m, tmp, 0, m)
            fun one(a: Short, b: Short) { if (skip > 0) { skip--; return }; if (until > 0 && n >= until) return; val p = (n % keep).toInt() * 2; ring[p] = a; ring[p + 1] = b; n++ }
            if (hz == rate) for (i in 0 until m) one(tmp[i * 2], tmp[i * 2 + 1])
            else { val b = bend ?: Deck.Bend(hz, rate).also { bend = it }; b.put(tmp, m); for (i in 0 until b.n) one(b.l[i].toInt().coerceIn(-32768, 32767).toShort(), b.r[i].toInt().coerceIn(-32768, 32767).toShort()); b.n = 0 }
        } }
        if (n <= keep) return ring.copyOf((n * 2).toInt()) to 0L
        val a = (n % keep).toInt() * 2; val o = ShortArray(keep * 2); System.arraycopy(ring, a, o, 0, ring.size - a); System.arraycopy(ring, 0, o, ring.size - a, a); return o to n - keep
    }
    private fun mono(x: ShortArray, a: Int, n: Int): FloatArray { val m = n.coerceIn(0, x.size / 2 - a); return FloatArray(m) { (x[(a + it) * 2] + x[(a + it) * 2 + 1]) / 65536f } }

    /** a song as it is played: from a to b, in ms; b 0 is the end of the file */
    class Part(val id: Long, val a: Long = 0, val b: Long = 0)
    /** the blend from one song into the next, worked out from their sound; null with a reason in 'why' when there is no room for one */
    fun make(c: Context, old: Part, new: Part, rate: Int, bars: Int, gone: () -> Boolean, why: (String) -> Unit): Ready? {
        val t0 = System.currentTimeMillis(); val (tail, at) = decode(c, old, rate, 62 * rate, 0, gone); val (head, _) = decode(c, new, rate, 100 * rate, 100L * rate, gone); if (gone()) return null
        val total = at + tail.size / 2; val back = (tail.size / 2 - 46 * rate).coerceAtLeast(0); if (total < 40L * rate || head.size / 2 < 40 * rate) { why("too short"); return null }
        val o = Mix.side(mono(tail, back, tail.size / 2 - back), rate, at + back, true); val n = Mix.side(mono(head, 0, minOf(head.size / 2, 40 * rate)), rate, 0, false); val s = Mix.shape(o, n, bars, rate, total)
        val from = s.src.toInt(); val piece = head.copyOfRange(from * 2, minOf(head.size, (from + s.need(rate)) * 2)); val p = Mix.render(s, piece, rate); if (gone()) return null
        if (p.next.size / 2 < p.len + rate || s.at <= at) { why("no room"); return null }
        p.total = total; p.at = s.at; why("ready, mode ${s.mode}"); Log.i("Dante", "blend ready in ${System.currentTimeMillis() - t0} ms: $o > $n, $s, at ${s.at * 1000 / rate} of ${total * 1000 / rate} ms"); return Ready("", p, s, tail, at, rate)
    }
    fun prepare(c: Context, k: String, old: Part, new: Part, rate: Int, bars: Int) {
        if (key == k) return; key = k; ready = null; note = "getting ready"
        pool.execute {
            if (key != k) return@execute
            try { val r = make(c, old, new, rate, bars, { key != k }) { if (key == k) note = it }; if (r != null && key == k) ready = Ready(k, r.plan, r.shape, r.tail, r.tailAt, r.rate) } catch (e: Throwable) { note = "failed"; Log.w("Dante", "blend", e) }
        }
    }
    fun forget() { key = ""; ready = null; note = "" }

    /** finds, in what has gone through the player, the spot we know from our own decoding, and only then sets the blend. pos: where the player is, in microseconds */
    fun aim(b: Blend, r: Ready, pos: Long) {
        if (r.set) return; val st = b.start(); val h = b.heard; if (st == C.TIME_UNSET || h == 0L || b.rate != r.rate) return
        val zero = (st - (h + (System.nanoTime() - b.heardAt) / 1000) + pos) * r.rate / 1_000_000 // which frame of the song the deck's frame 0 is, give or take a few hundredths of a second
        r.set = true
        pool.execute {
            if (ready !== r) return@execute; val L = 8192; val f = zero + b.frames() - L - Deck.LAG - 9000; if (f < r.tailAt || f + L > r.tailAt + r.tail.size / 2) { r.set = false; return@execute }
            val at = (f - r.tailAt).toInt(); val ref = FloatArray(L) { (r.tail[(at + it) * 2] + r.tail[(at + it) * 2 + 1]) * .5f }; if (ref.maxOf { kotlin.math.abs(it) } < 200) { r.set = false; return@execute }
            val spot = b.deck.spot(ref, f - zero); if (spot < 0) { r.set = false; note = "not found yet"; Log.i("Dante", "blend: spot not found, zero $zero"); return@execute }
            val shift = f - spot; r.plan.at = r.shape.at - shift; r.plan.total = r.tailAt + r.tail.size / 2 - shift
            if (r.plan.at < b.frames() + r.rate / 4) { note = "too late"; return@execute }; if (ready === r) { b.deck.plan = r.plan; note = "set"; Log.i("Dante", "blend set, ${(r.plan.at - b.frames()) * 1000 / r.rate} ms from here, guess was off by ${shift - zero} frames") }
        }
    }
}
