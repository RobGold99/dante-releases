package studio.gezat.dante

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * What a car sees: four tabs with the same names, mixes and playlists Dante shows. The screens write it down after every change:
 * {s: [[id, title, artist, album, album id, length, cover version]], t: [{n, g: [{k, n, s, i: [places in s]}]}]}
 */
object Shelf {
    private val pool = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor()); private var o: JSONObject? = null
    private lateinit var c: Context
    fun <T> run(f: () -> T): ListenableFuture<T> = pool.submit<T> { f() }
    fun open(x: Context) { if (!::c.isInitialized) c = x.applicationContext }
    fun put(x: Context, t: String) { open(x); pool.execute { Store.write(c, "shelf.json", t); o = null; map = null } }
    private fun data() = o ?: Store.obj(c, "shelf.json").also { o = it }
    private var map: Map<String, JSONArray>? = null
    private fun songs() = data().optJSONArray("s") ?: JSONArray()
    private fun byId() = map ?: HashMap<String, JSONArray>().also { m -> val s = songs(); for (i in 0 until s.length()) s.getJSONArray(i).let { m[it.getLong(0).toString()] = it }; map = m }
    private fun tabs() = data().optJSONArray("t") ?: JSONArray()
    private fun group(k: String): JSONObject? { val t = tabs(); for (i in 0 until t.length()) { val g = t.getJSONObject(i).getJSONArray("g"); for (j in 0 until g.length()) if (g.getJSONObject(j).getString("k") == k) return g.getJSONObject(j) }; return null }
    private fun list(g: JSONObject): List<JSONArray> { val s = songs(); val i = g.getJSONArray("i"); return (0 until i.length()).mapNotNull { s.optJSONArray(i.getInt(it)) } }
    private fun pic(id: Long, v: Int) = Uri.parse("content://${BuildConfig.APPLICATION_ID}.art/$id?v=$v")
    private fun node(id: String, t: String, s: String, open: Boolean, play: Boolean, art: Uri?, type: Int) = MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder().setTitle(t).setSubtitle(s).setArtist(s).setIsBrowsable(open).setIsPlayable(play).setArtworkUri(art).setMediaType(type).build()).build()
    fun root() = node("root", "Dante", "", true, false, null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
    private fun line(a: JSONArray, g: String) = node("s|$g|${a.getLong(0)}", a.optString(1), a.optString(2), false, true, pic(a.getLong(0), a.optInt(6)), MediaMetadata.MEDIA_TYPE_MUSIC)
    fun item(id: String): MediaItem? = if (id == "root") root() else if (id.startsWith("t|")) tabs().optJSONObject(id.substring(2).toInt())?.let { node(id, it.getString("n"), "", true, false, null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED) } else if (id.startsWith("g|")) group(id.substring(2))?.let { top(it) } else byId()[id.substringAfterLast('|')]?.let { line(it, "") }
    private fun top(g: JSONObject): MediaItem { val a = songs().optJSONArray(g.getJSONArray("i").optInt(0)); return node("g|" + g.getString("k"), g.getString("n"), g.optString("s"), true, false, a?.let { pic(it.getLong(0), it.optInt(6)) }, MediaMetadata.MEDIA_TYPE_PLAYLIST) }
    fun kids(p: String): List<MediaItem> = when {
        p == "root" -> { val t = tabs(); (0 until t.length()).map { item("t|$it")!! } }
        p.startsWith("t|") -> { val g = tabs().optJSONObject(p.substring(2).toInt())?.getJSONArray("g") ?: JSONArray(); (0 until g.length()).map { top(g.getJSONObject(it)) } }
        p.startsWith("g|") -> group(p.substring(2))?.let { g -> val k = g.getString("k"); listOf(node("x|$k", data().optString("x", "Shuffle"), g.getString("n"), false, true, null, MediaMetadata.MEDIA_TYPE_PLAYLIST)) + list(g).map { line(it, k) } } ?: emptyList()
        else -> emptyList()
    }
    /** a song as the player wants it */
    fun song(id: String): MediaItem? = byId()[id]?.let { Engine.item(it) }
    fun queue(id: String): Pair<List<MediaItem>, Int> {
        val p = id.split('|'); val g = if (p.size > 1) group(p[1]) else null
        if (g != null && p[0] == "x") return list(g).shuffled().map { Engine.item(it) } to 0
        if (g != null) { val l = list(g); return l.map { Engine.item(it) } to l.indexOfFirst { it.getLong(0).toString() == p.getOrNull(2) }.coerceAtLeast(0) }
        val one = song(p.last()) ?: return emptyList<MediaItem>() to 0; return listOf(one) to 0
    }
    private fun has(w: List<String>, t: String): Boolean { val x = Match.plain(t).let { if (Ge.has(it)) it + " " + Ge.ways(it).joinToString(" ") else it }; return w.all { x.contains(it) } }
    fun search(q: String): List<MediaItem> { val w = Match.plain(q).split(' ').filter { it.isNotEmpty() }; if (w.isEmpty()) return emptyList(); val s = songs(); return (0 until s.length()).map { s.getJSONArray(it) }.filter { has(w, it.optString(1) + " " + it.optString(2) + " " + it.optString(3)) }.take(100).map { line(it, "") } }
    /** "play …" said out loud; nothing named means everything, mixed */
    fun said(q: String): Pair<List<MediaItem>, Int> { val hit = if (q.isBlank()) emptyList() else search(q).mapNotNull { song(it.mediaId.substringAfterLast('|')) }; if (hit.isNotEmpty()) return hit to 0; val s = songs(); return (0 until s.length()).map { s.getJSONArray(it) }.shuffled().take(1500).map { Engine.item(it) } to 0 }
}

/** Covers for the car's own screen. Pictures only; nothing else can be read here. */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor? {
        val c = context ?: return null; val id = u.lastPathSegment?.toLongOrNull() ?: throw java.io.FileNotFoundException(); val b = Library.art(c, id, 320) ?: throw java.io.FileNotFoundException("no cover"); val f = File(c.cacheDir, "art/${id}_320.jpg"); if (!f.exists() || f.length() == 0L) f.writeBytes(b)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(u: Uri) = "image/jpeg"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
