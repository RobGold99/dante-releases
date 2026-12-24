package studio.gezat.dante

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A whole party as one file: the same DJ as in the player (Deck.java), fed as fast as the phone can read the songs. */
internal object Replay {
    @Volatile var stop = false
    private fun short(v: Float) = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()

    /** answers the length in ms */
    fun mix(c: Context, l: List<Dj.Part>, bars: Int, f: File, step: (Double) -> Unit): Long {
        stop = false; val lock = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dante:mix").apply { acquire(3_600_000) }
        try {
            val rate = if (Heat.Reader(c, l[0].id).use { it.rate } == 48000) 48000 else 44100; val deck = Deck(); var out = 0L; var buf = ByteBuffer.allocate(0); var joined = 0
            Aac(f, rate).use { w ->
                for ((i, s) in l.withIndex()) {
                    if (stop) throw IOException("stopped"); step(i / l.size.toDouble())
                    val plan = if (i + 1 < l.size) runCatching { Dj.make(c, s, l[i + 1], rate, bars, { stop }) {} }.getOrNull()?.plan else null; if (stop) throw IOException("stopped"); step((i + .6) / l.size)
                    var given = plan == null; var begun = false; var skip = 0L; var left = Long.MAX_VALUE
                    try { Heat.Reader(c, s.id).use { r -> r.every({ stop || left <= 0 }) { x, y, m, hz, _ ->
                        if (!begun) { begun = true; deck.begin(hz, 2, rate, i > 0); skip = s.a * hz / 1000; if (s.b > s.a) left = (s.b - s.a) * hz / 1000 }
                        val from = minOf(skip, m.toLong()).toInt(); skip -= from; val n = minOf((m - from).toLong(), left).toInt(); if (n <= 0) return@every; left -= n
                        if (buf.capacity() < n * 4) buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()); buf.clear(); for (j in from until from + n) { buf.putShort(short(x[j])); buf.putShort(short(y[j])) }; buf.flip()
                        /* the blend before this one has to be over first */
                        if (!given && !deck.busy && deck.plan == null) { deck.plan = plan; given = true; joined++ }
                        val k = deck.run(buf, n); if (k > 0) { w.put(deck.o, k); out += k }
                    } } } catch (e: Exception) { if (stop) throw e; Log.w("Dante", "mix: song ${s.id} left out", e) }
                }
                if (stop) throw IOException("stopped"); if (out < rate * 5L) throw IOException("empty"); w.end()
            }
            Log.i("Dante", "mix of ${l.size} songs, $joined blends, ${out * 1000 / rate} ms, ${f.length() / 1000} kB"); return out * 1000 / rate
        } finally { runCatching { lock.release() } }
    }

    /** into Music/Dante, where every player and this library find it */
    @Suppress("DEPRECATION")
    fun keep(c: Context, f: File, name: String): Uri {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.TITLE, name); put(MediaStore.Audio.AudioColumns.ARTIST, "Dante"); put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4"); put(MediaStore.Audio.AudioColumns.IS_MUSIC, true) }; val safe = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).ifEmpty { "Party" }
        val u = if (Build.VERSION.SDK_INT >= 29) { v.put(MediaStore.MediaColumns.DISPLAY_NAME, "$safe.m4a"); v.put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Dante/"); v.put(MediaStore.MediaColumns.IS_PENDING, 1); val u = c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!; c.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); u }
        else { val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Dante").apply { mkdirs() }; var o = File(d, "$safe.m4a"); var i = 2; while (o.exists()) o = File(d, "$safe ${i++}.m4a"); f.copyTo(o); v.put(MediaStore.MediaColumns.DATA, o.path); c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!! }
        runCatching { Tags.write(c, android.content.ContentUris.parseId(u), org.json.JSONObject().put("t", name).put("a", "Dante"), null, false) }; return u
    }
}
