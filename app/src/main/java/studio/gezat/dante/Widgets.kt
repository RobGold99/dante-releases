package studio.gezat.dante

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import java.io.File
import java.util.concurrent.Executors

open class DanteWidget : AppWidgetProvider() { override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { Engine.ensure(c); Widgets.update(c) } }
class BigWidget : DanteWidget()
class BarWidget : DanteWidget()
class CoverWidget : DanteWidget()
class HeatWidget : DanteWidget()

class WidgetButtons : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Engine.ensure(c); when (i.action) { "play" -> if (Engine.player.playWhenReady) Engine.pause() else Engine.play(); "next" -> { Engine.wake(); Engine.front.seekToNext(); Engine.play() }; "prev" -> { Engine.wake(); Engine.front.seekToPrevious(); Engine.play() } } }
}

object Widgets {
    private val pool = Executors.newSingleThreadExecutor(); private val h = Handler(Looper.getMainLooper()); private var due = false
    val kinds = mapOf("big" to BigWidget::class.java, "bar" to BarWidget::class.java, "cover" to CoverWidget::class.java, "heat" to HeatWidget::class.java)
    fun update(c: Context) { if (due) return; due = true; h.postDelayed({ due = false; draw(c.applicationContext) }, 250) }

    /** test builds only: draws each widget to a picture so it can be checked */
    fun preview(c: Context, dir: File) { if (BuildConfig.DEBUG) draw(c.applicationContext, dir) }
    private fun picture(c: Context, k: String, v: RemoteViews, dir: File) { runCatching { val d = c.resources.displayMetrics.density; val (w, hh) = when (k) { "big" -> 340 to 156; "bar" -> 340 to 72; else -> 164 to 164 }; val p = FrameLayout(c); val x = v.apply(c, p); p.addView(x); p.measure(View.MeasureSpec.makeMeasureSpec((w * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((hh * d).toInt(), View.MeasureSpec.EXACTLY)); p.layout(0, 0, p.measuredWidth, p.measuredHeight); val b = Bitmap.createBitmap(p.measuredWidth, p.measuredHeight, Bitmap.Config.ARGB_8888); p.draw(Canvas(b)); File(dir, "widget_$k.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.onFailure { android.util.Log.e("Dante", "widget $k", it) } }

    private fun draw(c: Context, look: File? = null) {
        val m = AppWidgetManager.getInstance(c) ?: return; val live = if (look != null) kinds else kinds.filter { m.getAppWidgetIds(ComponentName(c, it.value)).isNotEmpty() }; if (live.isEmpty()) return
        val t = Engine.title(); val on = Engine.player.playWhenReady; val p = c.getSharedPreferences("d", 0); val style = Engine.opt("Widget background", "Art gradient").toString(); val alpha = Engine.num("Widget opacity", 100) * 255 / 100
        val a = if (style == "Art gradient") p.getInt("c1", 0xFF1A2F7A.toInt()) else 0xFF1C1C21.toInt(); val b = if (style == "Art gradient") p.getInt("c2", 0xFF0A1C56.toInt()) else a; val clear = style == "Clear"
        pool.execute {
            val id = t?.optLong(0); val cover = id?.let { runCatching { Library.bitmap(c, it, 400) }.getOrNull() }
            for ((k, cls) in live) {
                val v = RemoteViews(c.packageName, when (k) { "big" -> R.layout.w_big; "bar" -> R.layout.w_bar; "cover" -> R.layout.w_cover; else -> R.layout.w_heat })
                v.setImageViewBitmap(R.id.bg, when (k) { "big" -> card(720, 330, 74f, a, b, if (clear) 0 else alpha, null); "bar" -> card(720, 152, 76f, a, b, if (clear) 0 else alpha, null); "cover" -> shade(cover?.let { round(it, 400, 74f) } ?: card(400, 400, 74f, a, b, 255, null)); else -> rings(a, if (clear) 0 else alpha) })
                val open = PendingIntent.getActivity(c, k.hashCode(), Intent(c, DanteActivity::class.java).putExtra("open", if (k == "heat") "home" else "player"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT); v.setOnClickPendingIntent(R.id.root, open)
                if (k != "heat") v.setTextViewText(R.id.title, t?.optString(1) ?: "Dante"); if (k == "big" || k == "bar") { v.setTextViewText(R.id.artist, t?.optString(2) ?: "Tap to choose music") }
                if (k == "bar") v.setImageViewBitmap(R.id.cover, cover?.let { round(it, 138, 69f) } ?: card(138, 138, 69f, b, a, 255, null)); if (k == "big") v.setImageViewBitmap(R.id.cover, cover?.let { round(it, 340, 74f) } ?: card(340, 340, 74f, b, a, 255, null))
                if (k != "heat") { v.setImageViewResource(R.id.play, if (on) R.drawable.i_pause else R.drawable.i_play); v.setOnClickPendingIntent(R.id.play, act(c, "play")) }
                if (k != "heat") v.setOnClickPendingIntent(R.id.next, act(c, "next")); if (k == "big") v.setOnClickPendingIntent(R.id.prev, act(c, "prev"))
                if (look != null) h.post { picture(c, k, v, look) } else runCatching { m.updateAppWidget(ComponentName(c, cls), v) }
            }
        }
    }
    private fun act(c: Context, a: String) = PendingIntent.getBroadcast(c, 0, Intent(c, WidgetButtons::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun shade(b: Bitmap): Bitmap { val cv = Canvas(b); val s = b.width.toFloat(); cv.drawRect(0f, s * .35f, s, s, Paint().apply { shader = LinearGradient(0f, s * .35f, 0f, s, 0, 0xCC000000.toInt(), Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }); return b }
    private fun round(b: Bitmap, s: Int, r: Float): Bitmap { val o = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); p.shader = BitmapShader(Bitmap.createScaledBitmap(b, s, s, true), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); Canvas(o).drawRoundRect(0f, 0f, s.toFloat(), s.toFloat(), r, r, p); return o }
    private fun card(w: Int, hh: Int, r: Float, a: Int, b: Int, alpha: Int, cover: Bitmap?): Bitmap {
        val o = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888); val cv = Canvas(o); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); cv.clipPath(Path().apply { addRoundRect(0f, 0f, w.toFloat(), hh.toFloat(), r, r, Path.Direction.CW) })
        p.shader = LinearGradient(0f, 0f, w.toFloat(), hh * .4f, a, b, Shader.TileMode.CLAMP); p.alpha = alpha; cv.drawRect(0f, 0f, w.toFloat(), hh.toFloat(), p)
        if (cover != null) { val x = w * .5f; val n = cv.saveLayer(x, 0f, w.toFloat(), hh.toFloat(), null); val s = w - x; cv.drawBitmap(cover, null, RectF(x, (hh - s) / 2, w.toFloat(), (hh + s) / 2), Paint(Paint.FILTER_BITMAP_FLAG)); cv.drawRect(x, 0f, w.toFloat(), hh.toFloat(), Paint().apply { shader = LinearGradient(x, 0f, w * .82f, 0f, 0, -0x1000000, Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }); cv.restoreToCount(n) }
        return o
    }
    private fun rings(a: Int, alpha: Int): Bitmap { val o = card(400, 400, 74f, 0xFF1C1C21.toInt(), 0xFF1C1C21.toInt(), alpha, null); val hsv = FloatArray(3); Color.colorToHSV(a, hsv); hsv[2] = 1f; val hot = Color.HSVToColor(hsv); val cv = Canvas(o); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 11f }; for (i in 0 until 9) { p.color = if (i < 6) hot else 0xFF2B2B32.toInt(); cv.drawCircle(200f, 200f, 22f + i * 19.5f, p) }; return o }
}
