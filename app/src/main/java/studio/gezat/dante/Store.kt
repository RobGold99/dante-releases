package studio.gezat.dante

import android.app.Application
import android.content.Context
import org.json.JSONObject
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate(); val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> runCatching { Store.trouble(this, "closed by itself: $e\n" + generateSequence(e) { it.cause }.last().stackTrace.take(8).joinToString("\n") { "  at $it" }) }; old?.uncaughtException(t, e) }
    }
}

/** Small JSON files in the app's private folder. */
object Store {
    /** what went wrong lately, for "Report a problem". Never song names; leaves the phone only when the owner sends it */
    @Synchronized fun trouble(c: Context, t: String) { runCatching { val f = file(c, "trouble.txt"); val old = if (f.exists()) f.readText() else ""; f.writeText((old + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date()) + " " + t.take(900) + "\n").takeLast(4000)) } }
    fun file(c: Context, n: String) = File(c.filesDir, n)
    fun read(c: Context, n: String): String? = runCatching { file(c, n).takeIf { it.exists() }?.readText() }.getOrNull()
    fun obj(c: Context, n: String): JSONObject = runCatching { JSONObject(read(c, n) ?: "{}") }.getOrDefault(JSONObject())
    @Synchronized fun write(c: Context, n: String, s: String) { runCatching { val t = File(c.filesDir, "$n.tmp"); t.writeText(s); if (!t.renameTo(file(c, n))) file(c, n).writeText(s) } }
}
