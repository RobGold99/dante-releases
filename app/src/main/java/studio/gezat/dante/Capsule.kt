package studio.gezat.dante

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

/** Tells you when a sealed playlist may be opened. The dates live in capsules.json, so they survive a restart of the phone. */
class Capsule : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val l = read(c); val now = System.currentTimeMillis(); var hit = false
        for (k in 0 until l.length()) { val o = l.getJSONObject(k); if (o.optLong("at") <= now && !o.optBoolean("told")) { o.put("told", true); hit = true; tell(c, o) } }
        if (hit) Store.write(c, FILE, JSONObject().put("l", l).toString()); plan(c)
    }
    companion object {
        private const val FILE = "capsules.json"
        private fun read(c: Context) = Store.obj(c, FILE).optJSONArray("l") ?: JSONArray()
        /** [{id, n, at}], as the screens know them */
        fun put(c: Context, a: JSONArray) { val old = HashMap<String, Long>(); read(c).let { l -> for (i in 0 until l.length()) l.getJSONObject(i).let { if (it.optBoolean("told")) old[it.optString("id")] = it.optLong("at") } }; for (i in 0 until a.length()) a.getJSONObject(i).let { if (old[it.optString("id")] == it.optLong("at")) it.put("told", true) }; Store.write(c, FILE, JSONObject().put("l", a).toString()); plan(c) }
        fun plan(c: Context) {
            val l = read(c); var next = Long.MAX_VALUE; for (i in 0 until l.length()) l.getJSONObject(i).let { if (!it.optBoolean("told")) next = minOf(next, it.optLong("at")) }
            val p = PendingIntent.getBroadcast(c, 7, Intent(c, Capsule::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT); val m = c.getSystemService(AlarmManager::class.java); m.cancel(p); if (next != Long.MAX_VALUE) m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next, System.currentTimeMillis() + 1000), p)
        }
        private fun tell(c: Context, o: JSONObject) {
            val en = Engine.runCatching { Store.obj(c, "cfg.json").optString("Language", "English") == "English" }.getOrDefault(true); val m = c.getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("capsule", if (en) "Time capsules" else "የጊዜ ሣጥኖች", NotificationManager.IMPORTANCE_DEFAULT))
            val go = PendingIntent.getActivity(c, 8, Intent(c, DanteActivity::class.java).putExtra("open", "capsule"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching { m.notify(("cap" + o.optString("id")).hashCode(), NotificationCompat.Builder(c, "capsule").setSmallIcon(R.drawable.ic_mono).setContentTitle(if (en) "Your time capsule can be opened" else "የጊዜ ሣጥንዎ ሊከፈት ይችላል").setContentText(o.optString("n")).setContentIntent(go).setAutoCancel(true).build()) }
        }
    }
}
