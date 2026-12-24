package studio.gezat.dante

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Writes sound into an .m4a file, a piece at a time, so a mix of two hours needs no more memory than a ringtone. */
class Aac(f: File, private val hz: Int, bits: Int = 192_000) : AutoCloseable {
    private val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); private val mux = MediaMuxer(f.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); private val info = MediaCodec.BufferInfo(); private var track = -1; private var at = 0L; private var over = false
    init { e.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, hz, 2).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, bits); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); e.start() }
    fun put(x: ShortArray, frames: Int) {
        var i = 0; var idle = 0; while (i < frames) { val b = e.dequeueInputBuffer(4000); if (b >= 0) { idle = 0; val d = e.getInputBuffer(b)!!.order(java.nio.ByteOrder.nativeOrder()); val m = minOf(d.remaining() / 4, frames - i); d.asShortBuffer().put(x, i * 2, m * 2); e.queueInputBuffer(b, 0, m * 4, at * 1_000_000L / hz, 0); at += m; i += m } else if (++idle > 1500) throw java.io.IOException("encoder stuck"); drain(0) }
    }
    private fun drain(wait: Long): Boolean {
        val o = e.dequeueOutputBuffer(info, wait); if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(e.outputFormat); mux.start(); return true }; if (o < 0) return false
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) mux.writeSampleData(track, e.getOutputBuffer(o)!!, info); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) over = true; e.releaseOutputBuffer(o, false); return true
    }
    fun end() { var idle = 0; while (idle++ < 500) { val b = e.dequeueInputBuffer(4000); if (b >= 0) { e.queueInputBuffer(b, 0, 0, at * 1_000_000L / hz, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }; drain(0) }; idle = 0; while (!over && idle < 500) { if (drain(4000)) idle = 0 else idle++ }; e.stop(); mux.stop() }
    override fun close() { runCatching { e.release() }; runCatching { mux.release() } }
}

/** Cuts a part out of a song and saves it as a ringtone. The song itself is only read. */
object Ring {
    /** a and b in ms; soft: fades at both ends. Answers the finished file */
    fun cut(c: Context, id: Long, a: Long, b: Long, soft: Boolean): File {
        val f = File(c.cacheDir, "ring.m4a").apply { delete() }
        Heat.Reader(c, id).use { r ->
            var pcm = ShortArray(0); var n = 0; var skip = 0L; var first = -1L; var want = 0
            r.from((a - 300).coerceAtLeast(0) * 1000, { want in 1..n }) { l, q, m, hz, us ->
                if (first < 0) { first = us; skip = ((a * 1000 - us) * hz / 1_000_000).coerceAtLeast(0); want = ((b - a) * hz / 1000).toInt(); pcm = ShortArray((want + 8192) * 2) }
                for (i in 0 until m) { if (skip > 0) { skip--; continue }; if (n >= want) break; pcm[n * 2] = (l[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort(); pcm[n * 2 + 1] = (q[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort(); n++ }
            }
            if (n < r.rate / 2) throw java.io.IOException("nothing to cut"); val rate = r.rate; val z = if (soft) rate * 6 / 10 else rate / 200; for (i in 0 until minOf(z, n / 3)) { val g = i / z.toFloat(); for (q in 0..1) { pcm[i * 2 + q] = (pcm[i * 2 + q] * g).toInt().toShort(); val e = (n - 1 - i) * 2 + q; pcm[e] = (pcm[e] * g).toInt().toShort() } }
            /* AAC only knows the usual rates; anything above 48 kHz is brought down first */
            val hz = if (rate in setOf(44100, 48000, 32000, 24000, 22050, 16000)) rate else 48000; if (hz != rate) { val k = Deck.Bend(rate, hz); k.put(pcm, n); n = k.n; pcm = ShortArray(n * 2) { val v = if (it % 2 == 0) k.l[it / 2] else k.r[it / 2]; v.toInt().coerceIn(-32768, 32767).toShort() } }
            Aac(f, hz).use { w -> w.put(pcm, n); w.end() }
        }
        if (f.length() < 1000) throw java.io.IOException("empty"); return f
    }
    private val KIND = mapOf("ring" to Triple(Environment.DIRECTORY_RINGTONES, MediaStore.Audio.AudioColumns.IS_RINGTONE, RingtoneManager.TYPE_RINGTONE), "note" to Triple(Environment.DIRECTORY_NOTIFICATIONS, MediaStore.Audio.AudioColumns.IS_NOTIFICATION, RingtoneManager.TYPE_NOTIFICATION), "alarm" to Triple(Environment.DIRECTORY_ALARMS, MediaStore.Audio.AudioColumns.IS_ALARM, RingtoneManager.TYPE_ALARM))
    /** puts it where Android's own sound list looks */
    @Suppress("DEPRECATION")
    fun keep(c: Context, f: File, name: String, artist: String, kind: String): Uri {
        val (dir, col, _) = KIND[kind]!!; val safe = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).ifEmpty { "Dante" }; val v = ContentValues().apply { put(MediaStore.MediaColumns.TITLE, name); put(MediaStore.Audio.AudioColumns.ARTIST, artist); put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4"); put(col, true); put(MediaStore.Audio.AudioColumns.IS_MUSIC, false) }
        if (Build.VERSION.SDK_INT >= 29) { v.put(MediaStore.MediaColumns.DISPLAY_NAME, "$safe.m4a"); v.put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/Dante/"); v.put(MediaStore.MediaColumns.IS_PENDING, 1); val u = c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!; c.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); return u }
        val d = File(Environment.getExternalStoragePublicDirectory(dir), "Dante").apply { mkdirs() }; var o = File(d, "$safe.m4a"); var i = 2; while (o.exists()) o = File(d, "$safe ${i++}.m4a"); f.copyTo(o); v.put(MediaStore.MediaColumns.DATA, o.path); c.contentResolver.delete(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "_data=?", arrayOf(o.path)); return c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!
    }
    fun use(c: Context, u: Uri, kind: String) = RingtoneManager.setActualDefaultRingtoneUri(c, KIND[kind]!!.third, u)
}
