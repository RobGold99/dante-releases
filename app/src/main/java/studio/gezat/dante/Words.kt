package studio.gezat.dante

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Lyrics the person added or synced, kept inside Dante. */
object Words {
    private fun dir(c: Context) = File(c.filesDir, "lyrics").apply { mkdirs() }
    private fun file(c: Context, k: String) = File(dir(c), MessageDigest.getInstance("MD5").digest(k.toByteArray()).joinToString("") { "%02x".format(it) } + ".json")

    /** k is folder|file name, so lyrics survive a new phone or a rebuilt library */
    fun own(c: Context, k: String): JSONObject? = runCatching { file(c, k).takeIf { it.exists() }?.let { JSONObject(it.readText()) } }.getOrNull()
    @Synchronized fun keep(c: Context, k: String, t: String, by: String): Boolean = runCatching { val f = file(c, k); val n = File(f.path + ".tmp"); n.writeText(JSONObject().put("k", k).put("t", t).put("by", by).toString()); n.renameTo(f) }.getOrDefault(false)
    fun drop(c: Context, k: String) { file(c, k).delete() }
    fun all(c: Context) = JSONObject().also { o -> dir(c).listFiles { f -> f.name.endsWith(".json") }?.forEach { f -> runCatching { val x = JSONObject(f.readText()); o.put(x.getString("k"), JSONArray().put(x.getString("t")).put(x.optString("by"))) } } }

    /** puts the kept lyrics into the song itself; once they read back the same, the copy in Dante is no longer needed */
    fun intoFile(c: Context, id: Long, k: String): String? {
        val o = own(c, k) ?: return null; val t = o.getString("t"); val why = Tags.write(c, id, JSONObject().put("ly", t), null, false); if (why != null) return why
        val (now, src) = Library.lyrics(c, id); val flat = { s: String -> s.replace("\r", "").trim() }
        if (flat(now) == flat(t) && (src == "tag" || t.isEmpty())) drop(c, k)
        return null
    }

}
