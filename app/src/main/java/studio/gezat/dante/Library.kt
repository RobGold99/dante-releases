package studio.gezat.dante

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** Reads the phone's own media index: songs, covers and lyrics. */
object Library {
    val base: Uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    fun uri(id: Long): Uri = ContentUris.withAppendedId(base, id)

    fun scan(c: Context): JSONArray {
        val out = JSONArray(); val r = Build.VERSION.SDK_INT
        val cols = mutableListOf("_id", "title", "artist", "album", "album_id", "duration", "track", "date_added", "date_modified", "_display_name", "mime_type", "year")
        if (r >= 29) cols += "relative_path" else cols += "_data"
        if (r >= 30) cols += listOf("album_artist", "bitrate", "genre")
        val gen = if (r < 30) genres(c) else emptyMap()
        c.contentResolver.query(base, cols.toTypedArray(), "is_music != 0", null, "date_added DESC")?.use { q ->
            val ix = cols.associateWith { q.getColumnIndex(it) }
            fun s(n: String) = ix[n]?.takeIf { it >= 0 }?.let { q.getString(it) }
            fun l(n: String) = ix[n]?.takeIf { it >= 0 }?.let { q.getLong(it) } ?: 0L
            while (q.moveToNext()) {
                val n = s("_display_name") ?: ""; val m = s("mime_type") ?: ""
                val p = if (r >= 29) s("relative_path") ?: "" else (s("_data") ?: "").substringBeforeLast('/').replace(Regex("^/storage/(emulated/\\d+|[^/]+)/?"), "").let { if (it.isEmpty()) "" else "$it/" }
                out.put(JSONObject().put("id", l("_id")).put("t", s("title") ?: n.substringBeforeLast('.')).put("a", s("artist") ?: "").put("aa", s("album_artist") ?: "").put("al", s("album") ?: "").put("ai", l("album_id"))
                    .put("d", l("duration")).put("tr", l("track")).put("c", l("date_added") * 1000).put("m", l("date_modified")).put("p", p).put("n", n).put("f", label(n, m)).put("br", l("bitrate")).put("g", s("genre") ?: gen[l("_id")] ?: "").put("y", l("year")))
            }
        }
        return out
    }

    /** folder|file name: the name lyrics are kept under */
    fun key(c: Context, id: Long): String = runCatching { val q29 = Build.VERSION.SDK_INT >= 29; c.contentResolver.query(uri(id), arrayOf("_display_name", if (q29) "relative_path" else "_data"), null, null, null)?.use { if (!it.moveToFirst()) return ""; val n = it.getString(0) ?: ""; val x = it.getString(1) ?: ""; (if (q29) x else x.substringBeforeLast('/').replace(Regex("^/storage/(emulated/\\d+|[^/]+)/?"), "").let { d -> if (d.isEmpty()) "" else "$d/" }) + "|" + n } }.getOrNull() ?: ""

    /** before Android 11 the genre of each song sits in a list of its own */
    private fun genres(c: Context): Map<Long, String> { val m = HashMap<Long, String>(); runCatching { c.contentResolver.query(MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI, arrayOf("_id", "name"), null, null, null)?.use { g -> while (g.moveToNext()) { val n = g.getString(1)?.trim(); if (n.isNullOrEmpty()) continue; c.contentResolver.query(MediaStore.Audio.Genres.Members.getContentUri("external", g.getLong(0)), arrayOf("audio_id"), null, null, null)?.use { while (it.moveToNext()) m[it.getLong(0)] = n } } } }; return m }

    private fun label(n: String, m: String): String { val e = n.substringAfterLast('.', "").uppercase(); return when { e in setOf("FLAC", "MP3", "WAV", "OPUS", "OGG", "M4A", "AAC", "APE", "WV", "AIFF", "WMA", "MKA") -> e; e == "AIF" -> "AIFF"; "flac" in m -> "FLAC"; "mpeg" in m -> "MP3"; "mp4" in m -> "M4A"; "ogg" in m -> "OGG"; "wav" in m -> "WAV"; else -> e.take(4).ifEmpty { "AUDIO" } } }

    /** The cover as a JPEG, cached; null when the song has none. */
    fun art(c: Context, id: Long, size: Int): ByteArray? {
        val dir = File(c.cacheDir, "art").apply { mkdirs() }; val f = File(dir, "${id}_$size.jpg")
        if (f.exists()) return if (f.length() == 0L) null else f.readBytes().also { f.setLastModified(System.currentTimeMillis()) }
        val b = bitmap(c, id, size); if (b == null) { runCatching { f.createNewFile() }; return null }
        val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 88, o); return o.toByteArray().also { runCatching { f.writeBytes(it) } }
    }

    fun bitmap(c: Context, id: Long, size: Int): Bitmap? {
        val raw = runCatching { Tags.own(c, id).takeIf { it.exists() }?.readBytes() }.getOrNull() ?: runCatching { MediaMetadataRetriever().let { m -> try { m.setDataSource(c, uri(id)); m.embeddedPicture } finally { m.release() } } }.getOrNull()
        if (raw != null) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, o)
            if (o.outWidth > 0) {
                val m = minOf(o.outWidth, o.outHeight); var s = 1; while (m / (s * 2) >= size) s *= 2
                BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = s })?.let { b -> val q = minOf(b.width, b.height); val sq = Bitmap.createBitmap(b, (b.width - q) / 2, (b.height - q) / 2, q, q); return if (q > size) Bitmap.createScaledBitmap(sq, size, size, true) else sq }
            }
        }
        return if (Build.VERSION.SDK_INT >= 29) runCatching { c.contentResolver.loadThumbnail(uri(id), Size(size, size), null) }.getOrNull() else null
    }

    fun cacheMb(c: Context) = ((File(c.cacheDir, "art").listFiles()?.sumOf { it.length() } ?: 0L) / 1_000_000).toInt()
    fun trim(c: Context, mb: Int) { val l = File(c.cacheDir, "art").listFiles()?.sortedBy { it.lastModified() } ?: return; var n = l.sumOf { it.length() }; for (f in l) { if (n <= mb * 1_000_000L) break; n -= f.length(); f.delete() } }

    /** Lyrics from the song's own tags, then from a matching .lrc in the folder the person picked. */
    fun lyrics(c: Context, id: Long): Pair<String, String> {
        var name = ""; var path = ""
        runCatching { c.contentResolver.query(uri(id), if (Build.VERSION.SDK_INT >= 29) arrayOf("_display_name", "relative_path") else arrayOf("_display_name", "_data"), null, null, null)?.use { q -> if (q.moveToFirst()) { name = q.getString(0) ?: ""; path = q.getString(1) ?: "" } } }
        val tag = runCatching { c.contentResolver.openInputStream(uri(id))?.use { fromTags(it, name.substringAfterLast('.').lowercase()) } }.getOrNull()?.trim().orEmpty()
        val lrc = lrc(c, path, name.substringBeforeLast('.'))
        if (lrc != null && (tag.isEmpty() || !Regex("\\[\\d+:\\d+").containsMatchIn(tag))) return lrc to "lrc"
        return tag to "tag"
    }

    private fun lrc(c: Context, path: String, stem: String): String? {
        val t = c.getSharedPreferences("d", 0).getString("tree", null) ?: return null
        return runCatching {
            val tree = Uri.parse(t); val root = DocumentsContract.getTreeDocumentId(tree); val vol = root.substringBefore(':'); val doc = "$vol:$path$stem.lrc"
            if (!doc.startsWith(root)) return null
            c.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, doc))?.use { text(it.readBytes()) }
        }.getOrNull()
    }

    fun text(b: ByteArray): String = when {
        b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        else -> String(b, Charsets.UTF_8).let { if ('\uFFFD' in it) String(b, Charsets.ISO_8859_1) else it }.removePrefix("\uFEFF")
    }

    private fun fromTags(i: InputStream, ext: String): String? {
        if (ext == "m4a" || ext == "mp4" || ext == "aac") return mp4(i)
        val b = ByteArray(3 shl 20); var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }
        if (n > 10 && b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) id3(b, n)?.let { return it }
        return vorbis(b, n)
    }

    private fun u(b: Byte) = b.toInt() and 255
    private fun id3(b: ByteArray, n: Int): String? {
        val v = u(b[3]); if (v < 3) return null
        val end = minOf(n, 10 + (u(b[6]) shl 21 or (u(b[7]) shl 14) or (u(b[8]) shl 7) or u(b[9]))); var p = 10
        if (u(b[5]) and 0x40 != 0) p += if (v == 4) (u(b[10]) shl 21 or (u(b[11]) shl 14) or (u(b[12]) shl 7) or u(b[13])) else 4 + (u(b[10]) shl 24 or (u(b[11]) shl 16) or (u(b[12]) shl 8) or u(b[13]))
        while (p + 10 < end) {
            val id = String(b, p, 4, Charsets.ISO_8859_1); if (b[p].toInt() == 0) return null
            val s = if (v == 4) u(b[p + 4]) shl 21 or (u(b[p + 5]) shl 14) or (u(b[p + 6]) shl 7) or u(b[p + 7]) else u(b[p + 4]) shl 24 or (u(b[p + 5]) shl 16) or (u(b[p + 6]) shl 8) or u(b[p + 7])
            if (s <= 0 || p + 10 + s > n) return null
            if (id == "USLT" && s > 5) {
                val e = u(b[p + 10]); var q = p + 14; val z = p + 10 + s
                if (e == 1 || e == 2) { while (q + 1 < z && !(b[q].toInt() == 0 && b[q + 1].toInt() == 0)) q += 2; q += 2 } else { while (q < z && b[q].toInt() != 0) q++; q++ }
                if (q >= z) return null
                return String(b, q, z - q, when (e) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }).trimEnd('\u0000')
            }
            if (id == "TXXX" && s > 12) { val e = u(b[p + 10]); val t = String(b, p + 11, s - 1, when (e) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }); if (t.substringBefore('\u0000').contains("lyrics", true)) return t.substringAfter('\u0000').trimStart('\uFEFF', '\uFFFE').trimEnd('\u0000') }
            p += 10 + s
        }
        return null
    }

    /** FLAC, Opus and OGG keep comments as length + "LYRICS=..." */
    private fun vorbis(b: ByteArray, n: Int): String? {
        val key = "LYRICS="; var i = 4
        while (i < n - 8) {
            if (u(b[i]).toChar().uppercaseChar() == 'L' && String(b, i, 7, Charsets.ISO_8859_1).equals(key, true)) {
                var k = i; while (k > 4 && i - k < 10 && u(b[k - 1]).toChar().isLetter()) k--
                for (s in intArrayOf(k, i)) { val l = u(b[s - 4]) or (u(b[s - 3]) shl 8) or (u(b[s - 2]) shl 16) or (u(b[s - 1]) shl 24); val from = i + 7; if (l in 8..400000 && s + l <= n) return String(b, from, s + l - from, Charsets.UTF_8) }
            }
            i++
        }
        return null
    }

    private fun mp4(i: InputStream): String? {
        val s = i.buffered(1 shl 16); var h = 0; var n = 0L
        while (n < 80_000_000) {
            val c = s.read(); if (c < 0) return null; n++; h = (h shl 8) or c
            if (h == 0xA96C7972.toInt()) { val d = ByteArray(16); if (s.read(d) < 16) return null; val len = (u(d[0]) shl 24 or (u(d[1]) shl 16) or (u(d[2]) shl 8) or u(d[3])) - 16; if (String(d, 4, 4, Charsets.ISO_8859_1) != "data" || len !in 1..400000) continue; val t = ByteArray(len); var r = 0; while (r < len) { val g = s.read(t, r, len - r); if (g < 0) break; r += g }; return String(t, 0, r, Charsets.UTF_8) }
        }
        return null
    }
}
