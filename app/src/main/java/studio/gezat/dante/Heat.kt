package studio.gezat.dante

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.BatteryManager
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.*

/** Listens to a few seconds of each song to place it in the nine circles, and draws the seek bar waveform. */
object Heat {
    private val pool = Executors.newSingleThreadExecutor { Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); it.run() }, "heat") }
    private val quick = Executors.newSingleThreadExecutor()
    @Volatile private var run = 0
    @Volatile var touched = 0L
    @Volatile var data: JSONObject? = null
    fun all(c: Context): JSONObject = data ?: Store.obj(c, "heat.json").also { data = it }
    fun clear(c: Context) { run++; data = JSONObject(); Store.write(c, "heat.json", "{}") }

    internal class Reader(c: Context, id: Long) : AutoCloseable {
        val ex = MediaExtractor(); val codec: MediaCodec; val fmt: MediaFormat; var rate = 44100; var ch = 2; var enc = AudioFormat.ENCODING_PCM_16BIT; val info = MediaCodec.BufferInfo(); val durUs: Long
        init {
            var made: MediaCodec? = null
            try {
                ex.setDataSource(c, Library.uri(id), null); val t = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
                ex.selectTrack(t); fmt = ex.getTrackFormat(t); durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0
                rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                made = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!); made.configure(fmt, null, null, 0); made.start(); codec = made
            } catch (e: Throwable) { made?.release(); ex.release(); throw e }
        }
        /** mono samples, -1..1 */
        fun take(fromUs: Long, ms: Int): FloatArray {
            ex.seekTo(fromUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC); codec.flush(); var out = FloatArray(rate * ms / 1000 + 8192); var n = 0; var idle = 0; var fed = false
            while (n < rate * ms / 1000 && idle < 60) {
                if (!fed) { val i = codec.dequeueInputBuffer(4000); if (i >= 0) { val s = ex.readSampleData(codec.getInputBuffer(i)!!, 0); if (s < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(i, 0, s, ex.sampleTime, 0); ex.advance() } } }
                val o = codec.dequeueOutputBuffer(info, 4000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val f = codec.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING); if (out.size < rate * ms / 1000 + 8192) out = out.copyOf(rate * ms / 1000 + 8192) }
                else if (o >= 0) {
                    idle = 0; val b = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size); val w = if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2; val frames = info.size / w / max(1, ch)
                    for (f in 0 until frames) { var v = 0f; for (c in 0 until ch) v += if (w == 4) b.float else b.short / 32768f; if (n < out.size) out[n++] = v / ch }
                    codec.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else idle++
            }
            return out.copyOf(n)
        }
        /** the whole song, left and right, as it is decoded */
        fun every(stop: () -> Boolean, f: (FloatArray, FloatArray, Int, Int, Long) -> Unit) = from(0, stop, f)
        /** the same from somewhere in the middle; the last value handed over says where each piece belongs */
        fun from(us: Long, stop: () -> Boolean, f: (FloatArray, FloatArray, Int, Int, Long) -> Unit) {
            ex.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); codec.flush(); var fed = false; var idle = 0; var l = FloatArray(8192); var r = FloatArray(8192); var raw = ByteArray(32768)
            while (!stop() && idle < 500) {
                if (!fed) { val i = codec.dequeueInputBuffer(if (idle > 0) 4000 else 0); if (i >= 0) { val s = ex.readSampleData(codec.getInputBuffer(i)!!, 0); if (s < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(i, 0, s, ex.sampleTime, 0); ex.advance() } } }
                val o = codec.dequeueOutputBuffer(info, 4000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val q = codec.outputFormat; rate = q.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = q.getInteger(MediaFormat.KEY_CHANNEL_COUNT); if (q.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = q.getInteger(MediaFormat.KEY_PCM_ENCODING) }
                else if (o >= 0) {
                    idle = 0; val w = if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2; val c = max(1, ch); val n = info.size / w / c
                    if (n > 0) {
                        if (l.size < n) { l = FloatArray(n); r = FloatArray(n) }; if (raw.size < info.size) raw = ByteArray(info.size); val b = codec.getOutputBuffer(o)!!; b.position(info.offset); b.get(raw, 0, info.size)
                        if (w == 2) for (i in 0 until n) { val p = i * c * 2; l[i] = ((raw[p].toInt() and 255) or (raw[p + 1].toInt() shl 8)) / 32768f; r[i] = if (c > 1) ((raw[p + 2].toInt() and 255) or (raw[p + 3].toInt() shl 8)) / 32768f else l[i] }
                        else { val z = java.nio.ByteBuffer.wrap(raw, 0, info.size).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer(); for (i in 0 until n) { l[i] = z.get(i * c); r[i] = if (c > 1) z.get(i * c + 1) else l[i] } }
                        f(l, r, n, rate, info.presentationTimeUs)
                    }
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; codec.releaseOutputBuffer(o, false); if (end) break
                } else idle++
            }
        }
        override fun close() { runCatching { codec.stop() }; codec.release(); ex.release() }
    }

    /** loudness, beat density, brightness, sample rate, bits */
    private fun measure(c: Context, id: Long): JSONArray {
        Reader(c, id).use { r ->
            val x = r.take((r.durUs * .35).toLong(), 9000); val w = r.rate / 50; val m = x.size / max(1, w); if (m < 20) return JSONArray()
            val e = DoubleArray(m); var z = 0; var sum = 0.0
            for (i in 0 until m) { var s = 0.0; for (j in i * w until (i + 1) * w) { s += x[j] * x[j]; if (j > 0 && (x[j] >= 0) != (x[j - 1] >= 0)) z++ }; e[i] = ln(s / w + 1e-7); sum += s / w }
            var on = 0.0; for (i in 2 until m) on += max(0.0, e[i] - max(e[i - 1], e[i - 2]) - .25)
            fun rd(v: Double) = (v * 1000).roundToInt() / 1000.0
            return JSONArray().put(rd(10 * log10(sum / m + 1e-7))).put(rd(on / m * 50)).put(rd(z / 9.0)).put(r.fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)).put(bits(c, id))
        }
    }

    private fun bits(c: Context, id: Long): Int = runCatching { c.contentResolver.openInputStream(Library.uri(id))!!.use { s -> val b = ByteArray(40); var n = 0; while (n < 40) { val g = s.read(b, n, 40 - n); if (g < 0) break; n += g }; val t = String(b, 0, 4, Charsets.ISO_8859_1)
        fun u(i: Int) = b[i].toInt() and 255
        when (t) { "fLaC" -> ((u(20) and 1) shl 4 or (u(21) shr 4)) + 1; "RIFF" -> u(34); else -> 0 }
    } }.getOrDefault(0)

    fun start(c: Context, ids: List<Long>, whenCharging: Boolean, emit: (JSONObject) -> Unit) {
        val me = ++run
        pool.execute {
            val all = all(c); var batch = JSONObject(); var n = 0
            for (id in ids) {
                while (System.currentTimeMillis() - touched < 2500 && run == me) Thread.sleep(400)
                if (run != me) break
                val k = id.toString(); if (all.has(k)) continue
                if (whenCharging && !(c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).isCharging) break
                val v = runCatching { measure(c, id) }.getOrDefault(JSONArray()); synchronized(all) { all.put(k, v) }; batch.put(k, v)
                if (++n % 12 == 0) { emit(batch); batch = JSONObject(); if (n % 96 == 0) save(c, all) }
            }
            if (batch.length() > 0) emit(batch); if (n > 0) save(c, all)
        }
    }
    private fun save(c: Context, o: JSONObject) = Store.write(c, "heat.json", synchronized(o) { o.toString() })

    /** the whole song drawn finely, four bars a second, for cutting */
    fun fine(c: Context, id: Long, emit: (JSONObject) -> Unit) = quick.execute {
        val f = java.io.File(c.cacheDir, "f$id"); val hit = runCatching { JSONArray(f.readText()) }.getOrNull(); if (hit != null) { emit(JSONObject().put("id", id.toString()).put("w", hit)); return@execute }
        val l = ArrayList<Float>(); var s = 0.0; var n = 0; runCatching { Reader(c, id).use { r -> r.every({ false }) { x, y, m, hz, _ -> val q = hz / 4; for (i in 0 until m) { val v = (x[i] + y[i]) / 2; s += v * v; if (++n >= q) { l += sqrt(s / n).toFloat(); s = 0.0; n = 0 } } } } }; if (l.size < 8) return@execute
        val m = max(.001f, l.max()); val a = JSONArray(); l.forEach { a.put(((it / m).pow(.8f) * 100).roundToInt() / 100.0) }; runCatching { f.writeText(a.toString()) }; emit(JSONObject().put("id", id.toString()).put("w", a))
    }
    fun wave(c: Context, id: Long, emit: (JSONObject) -> Unit) = quick.execute {
        val f = java.io.File(c.cacheDir, "w$id"); val hit = runCatching { JSONArray(f.readText()) }.getOrNull(); if (hit != null) { emit(JSONObject().put("id", id.toString()).put("w", hit)); return@execute }
        val p = runCatching { Reader(c, id).use { r -> FloatArray(52) { i -> val x = r.take(r.durUs * (i * 2 + 1) / 104, 60); sqrt(x.fold(0f) { a, v -> a + v * v } / max(1, x.size)) } } }.getOrNull() ?: return@execute
        val m = max(.001f, p.max()); val a = JSONArray(); p.forEach { a.put(((it / m).pow(.8f) * 100).roundToInt() / 100.0) }
        runCatching { f.writeText(a.toString()) }; emit(JSONObject().put("id", id.toString()).put("w", a))
    }
}
