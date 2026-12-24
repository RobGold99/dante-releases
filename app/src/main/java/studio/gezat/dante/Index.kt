package studio.gezat.dante

import android.content.Context
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Looks into every song once for its cover and its words, so lyrics can be searched and gaps can be counted. Only new or changed files are opened again. */
object Index {
    private val pool = Executors.newSingleThreadExecutor { Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); it.run() }, "index") }
    @Volatile private var run = 0
    /** songs: [[id, changed, folder|file]]. Tells {id: [has cover, words]} in handfuls, then {done: true} */
    fun start(c: Context, songs: JSONArray, tell: (JSONObject) -> Unit) {
        val me = ++run
        pool.execute {
            val old = Store.obj(c, "index.json"); val out = JSONObject(); var part = JSONObject(); var n = 0; var fresh = 0
            for (i in 0 until songs.length()) {
                if (run != me) return@execute; val s = songs.getJSONArray(i); val id = s.getLong(0); val k = id.toString(); val m = s.optLong(1); var e = old.optJSONArray(k)?.takeIf { it.optLong(0) == m }
                if (e == null) { while (System.currentTimeMillis() - Heat.touched < 900 && run == me) Thread.sleep(150); e = JSONArray().put(m).put(if (runCatching { Library.art(c, id, 192) }.getOrNull() != null) 1 else 0).put(runCatching { strip(Library.lyrics(c, id).first) }.getOrDefault("")); fresh++ }
                out.put(k, e); val own = Words.own(c, s.getString(2))?.optString("t")?.let { strip(it) }; part.put(k, JSONArray().put(if (e.optInt(1) == 1 || Tags.own(c, id).exists()) 1 else 0).put(own ?: e.optString(2)))
                if (++n % 80 == 0) { tell(part); part = JSONObject(); Thread.sleep(12) }
            }
            if (fresh > 0 || out.length() != old.length()) Store.write(c, "index.json", out.toString())
            tell(part.put("done", true))
        }
    }
    private fun strip(t: String) = t.lineSequence().map { it.replace(Regex("\\[[^\\]]*\\]|<\\d+:[^>]*>"), "").trim() }.filter { it.isNotEmpty() }.joinToString("\n").take(12000)
}
