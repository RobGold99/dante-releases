package studio.gezat.dante

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Reads and changes the names and cover inside a song file. Works on a copy, checks the copy still plays, and only then replaces the file. */
object Tags {
    private val KEYS = linkedMapOf("t" to "TITLE", "a" to "ARTIST", "al" to "ALBUM", "aa" to "ALBUMARTIST", "y" to "DATE", "g" to "GENRE", "tr" to "TRACKNUMBER")
    private fun fd(f: File, w: Boolean = false) = ParcelFileDescriptor.open(f, if (w) ParcelFileDescriptor.MODE_READ_WRITE else ParcelFileDescriptor.MODE_READ_ONLY).detachFd()

    fun read(c: Context, id: Long): JSONObject = runCatching {
        val m = c.contentResolver.openFileDescriptor(Library.uri(id), "r")!!.use { TagLib.getMetadata(it.dup().detachFd(), true) } ?: return JSONObject()
        JSONObject().put("cover", m.pictures.isNotEmpty() || own(c, id).exists()).apply { KEYS.forEach { (k, n) -> put(k, m.propertyMap[n]?.joinToString("; ") ?: "") } }
    }.getOrDefault(JSONObject())

    /** a cover kept inside Dante, for files that must not or cannot be changed */
    fun own(c: Context, id: Long) = File(File(c.filesDir, "covers").apply { mkdirs() }, "$id.jpg")
    fun forget(c: Context, id: Long) { File(c.cacheDir, "art").listFiles { f -> f.name.startsWith("${id}_") }?.forEach { it.delete() } }

    /** the picture someone chose: square, not larger than needed */
    fun picture(c: Context, u: Uri): Boolean = runCatching {
        val raw = c.contentResolver.openInputStream(u)!!.use { it.readBytes() }; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, o); if (o.outWidth <= 0) return false
        var s = 1; while (minOf(o.outWidth, o.outHeight) / (s * 2) >= 1200) s *= 2
        var b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = s })!!
        val turn = when (runCatching { android.media.ExifInterface(raw.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        val q = minOf(b.width, b.height); b = Bitmap.createBitmap(b, (b.width - q) / 2, (b.height - q) / 2, q, q, android.graphics.Matrix().apply { postRotate(turn) }, true); if (q > 1200) b = Bitmap.createScaledBitmap(b, 1200, 1200, true)
        val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 90, out); File(c.cacheDir, "newcover.jpg").writeBytes(out.toByteArray()); true
    }.getOrDefault(false)

    private fun sound(f: File): Pair<String, Long>? { val x = MediaExtractor(); return runCatching { x.setDataSource(f.path); (0 until x.trackCount).map { x.getTrackFormat(it) }.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }?.let { it.getString(MediaFormat.KEY_MIME)!! to (if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L) } }.getOrNull().also { x.release() } }
    private fun main(f: () -> Unit) { val l = CountDownLatch(1); Handler(Looper.getMainLooper()).post { runCatching(f); l.countDown() }; l.await(4, TimeUnit.SECONDS) }

    /** null when the file was changed, otherwise why it was left as it was */
    fun write(c: Context, id: Long, set: JSONObject, cover: ByteArray?, drop: Boolean): String? {
        val u = Library.uri(id); val dir = File(c.cacheDir, "edit").apply { mkdirs() }
        val name = runCatching { c.contentResolver.query(u, arrayOf("_display_name"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: return "The file is gone"
        val ext = name.substringAfterLast('.', "mp3").lowercase(); val orig = File(dir, "o.$ext"); val edit = File(dir, "e.$ext")
        try {
            val size = c.contentResolver.openFileDescriptor(u, "r")!!.use { it.statSize }; if (dir.usableSpace < size * 2 + 20_000_000) return "Not enough free space"
            c.contentResolver.openInputStream(u)!!.use { i -> orig.outputStream().use { i.copyTo(it, 1 shl 16) } }; orig.copyTo(edit, true)
            val was = TagLib.getMetadata(fd(edit), false) ?: return "This kind of file has no editable details"
            val map = HashMap(was.propertyMap); var touched = false
            for ((k, n) in KEYS + ("ly" to "LYRICS")) if (set.has(k)) { if (k == "ly") map.keys.filter { it != "LYRICS" && "LYRICS" in it.uppercase() }.forEach { map.remove(it); touched = true }; val v = set.optString(k).trim(); val old = map[n]?.joinToString("; ") ?: ""; if (v == old || (k == "tr" && old.substringBefore('/') == v)) continue; touched = true; if (v.isEmpty()) map.remove(n) else map[n] = arrayOf(v) }
            if (touched && !TagLib.savePropertyMap(fd(edit, true), map)) return "The details could not be written"
            if (cover != null && !TagLib.savePictures(fd(edit, true), arrayOf(Picture(cover, "Cover", "Front Cover", "image/jpeg")))) return "This kind of file cannot hold a cover"
            if (cover == null && drop && !TagLib.savePictures(fd(edit, true), emptyArray())) return "The cover could not be removed"
            if (!touched && cover == null && !drop) return null
            val a = sound(orig); val b = sound(edit); if (edit.length() < 200 || (a != null && (b == null || a.first != b.first || abs(a.second - b.second) > 1500))) return "The changed file did not play, so yours was kept"
            val now = TagLib.getMetadata(fd(edit), cover != null) ?: return "The changed file could not be read, so yours was kept"
            for ((k, n) in KEYS + ("ly" to "LYRICS")) if (set.has(k) && map[n] != null && now.propertyMap[n].isNullOrEmpty()) return "This kind of file cannot hold every detail"
            if (cover != null && now.pictures.isEmpty()) return "This kind of file cannot hold a cover"
            main { Engine.hold(id) }
            try {
                fun put(f: File) = c.contentResolver.openFileDescriptor(u, "rwt")!!.use { p -> FileInputStream(f).use { i -> FileOutputStream(p.fileDescriptor).use { o -> i.copyTo(o, 1 shl 16); o.flush(); runCatching { o.fd.sync() } } } }
                try { put(edit); if (c.contentResolver.openFileDescriptor(u, "r")!!.use { it.statSize } != edit.length()) throw java.io.IOException("short") }
                catch (e: Exception) { android.util.Log.w("Dante", "write $id", e); val s = runCatching { c.contentResolver.openFileDescriptor(u, "r")!!.use { it.statSize } }.getOrDefault(0L); if (s != orig.length()) runCatching { put(orig) }; return "The phone does not let Dante change this file" }
            } finally { main { Engine.unhold() } }
            if (cover != null || drop) own(c, id).delete()
            return null
        } catch (e: Throwable) { android.util.Log.w("Dante", "tags $id", e); return "This file cannot be changed" }
        finally { orig.delete(); edit.delete() }
    }
}
