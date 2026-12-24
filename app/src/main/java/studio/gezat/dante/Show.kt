package studio.gezat.dante

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.*
import android.os.*
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Over the lock screen: a big cover and big buttons. The phone stays locked; a swipe leads to Android's own lock screen. */
class LockActivity : ShowActivity() { override val stand = false }
/** On a stand: phone sideways and charging. Cover, clock and the words of the song, dimmed at night. */
class StandActivity : ShowActivity() { override val stand = true }

abstract class ShowActivity : Activity() {
    abstract val stand: Boolean
    private lateinit var v: NowView; private val h = Handler(Looper.getMainLooper()); private var tilt: OrientationEventListener? = null
    private val ears = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { when (i.action) { Intent.ACTION_USER_PRESENT -> if (!stand) finish(); Intent.ACTION_POWER_DISCONNECTED -> if (stand) leave() } } }
    @Suppress("DEPRECATION")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Engine.ensure(this); WindowCompat.setDecorFitsSystemWindows(window, false); overridePendingTransition(if (stand) android.R.anim.fade_in else 0, 0)
        if (!stand) locking = true; if (stand) { standing = true; window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } else if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true) else window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        v = NowView(this, stand) { leave() }; setContentView(v); WindowCompat.getInsetsController(window, v).apply { isAppearanceLightStatusBars = false; systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; if (stand) hide(WindowInsetsCompat.Type.systemBars()) }
        ViewCompat.setOnApplyWindowInsetsListener(v) { _, i -> val s = i.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.statusBars()); v.pad(if (stand) max(s.left, s.right) else s.top, if (stand) 0 else buttons(this, i)); i }
        ContextCompat.registerReceiver(this, ears, IntentFilter().apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_POWER_DISCONNECTED) }, ContextCompat.RECEIVER_EXPORTED)
        /* picked up again: back to the normal screen */
        if (stand) tilt = object : OrientationEventListener(this) { private var was = false; private val go = Runnable { leave() }; override fun onOrientationChanged(a: Int) { if (a == ORIENTATION_UNKNOWN) return; val up = a < 35 || a > 325; if (up == was) return; was = up; if (up) h.postDelayed(go, 700) else h.removeCallbacks(go) } }.also { if (it.canDetectOrientation()) it.enable() }
    }
    override fun onStart() { super.onStart(); v.live(true) }
    override fun onStop() { super.onStop(); v.live(false); if (stand) finish() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()
    @Suppress("DEPRECATION") fun leave() { if (stand) closed = SystemClock.uptimeMillis(); finish(); overridePendingTransition(0, if (stand) android.R.anim.fade_out else 0) }
    override fun onDestroy() { if (stand) standing = false else locking = false; tilt?.disable(); runCatching { unregisterReceiver(ears) }; h.removeCallbacksAndMessages(null); super.onDestroy() }
    companion object {
        @Volatile var standing = false; @Volatile var locking = false; var closed = 0L
        /** Android lets an app come forward over the lock screen only with "Appear on top" */
        fun may(c: Context) = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(c)
        /** Room for the back, home and recents buttons. Android 10 says 0 for them, so there the bar itself counts, when it is tall enough to hold buttons (the thin gesture line is not) */
        fun buttons(c: Context, i: WindowInsetsCompat): Int { val t = i.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom; val n = i.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom; return if (t == 0 && Build.VERSION.SDK_INT <= 29 && n >= 38 * c.resources.displayMetrics.density) n else t }
        fun charging(c: Context) = (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }
}

/** Draws both screens by hand, so nothing has to be loaded while the phone wakes up. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class NowView(val c: Activity, private val stand: Boolean, private val leave: () -> Unit) : View(c) {
    private class Look(val bg: Int, val sf: Int, val ac: Int, val on: Int, val tc: Int, val ot: Int, val tx: Int, val mu: Int)
    private class Face(val id: String, val t: String, val a: String, val pic: Bitmap?, val look: Look, val words: List<Pair<Long, String>>)
    private val io = Executors.newSingleThreadExecutor(); private val ui = Handler(Looper.getMainLooper()); private val dp = resources.displayMetrics.density
    private var now: Face? = null; private var old: Face? = null; private var turn = 1f; private var turnAt = 0L; private var want = "-"; private var awake = false; private var inset = 0
    private val ease = PathInterpolator(.2f, 0f, 0f, 1f); private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG); private val box = RectF(); private val path = Path()
    private val spots = Array(5) { RectF() }; private var down = -1; private var dx = 0f; private var dy = 0f; private var x0 = 0f; private var y0 = 0f; private var t0 = 0L; private var drag = false; private var slide = 0f; private var seekTo = -1f
    private var play = if (Engine.on()) 1f else 0f; private var line = -1; private var lineAt = 0L; private var lineWas = -1; private var frame = 0L
    /* with one of the two plain themes nothing here takes a tint either */
    private val grey = c.getSharedPreferences("d", 0).getBoolean("grey", false)
    private val plain = if (grey) Look(0xff121214.toInt(), 0xff2a2a2e.toInt(), 0xfff5f5f7.toInt(), 0xff17171a.toInt(), 0xffdcfd35.toInt(), 0xff202600.toInt(), 0xfff5f5f7.toInt(), 0xffb5b5bc.toInt()) else Look(0xff15160f.toInt(), 0xff26281c.toInt(), 0xffcfe08a.toInt(), 0xff1f240a.toInt(), 0xffe9c28e.toInt(), 0xff2c1c05.toInt(), 0xfff1f2e6.toInt(), 0xffb9bba8.toInt())
    private val secret = !stand && Engine.yes("Lock Dante", 0) && !Engine.yes("Song names on the lock screen", 0)
    private val logo by lazy { ContextCompat.getDrawable(c, R.drawable.ic_mono) }; private val ico = HashMap<Int, android.graphics.drawable.Drawable>()
    private fun am(e: String, a: String) = if (Engine.opt("Language", "English") == "English") e else a
    init { isHapticFeedbackEnabled = true; contentDescription = "Now playing" }
    private var foot = 0
    fun pad(n: Int, b: Int) { inset = n; foot = b; invalidate() }
    private val beat = object : Runnable { override fun run() { if (!awake) return; fresh(); invalidate(); ui.postDelayed(this, if (Engine.on()) 250 else 1000) } }
    fun live(on: Boolean) { awake = on; ui.removeCallbacks(beat); if (on) { slide = 0f; beat.run() } }
    override fun onDetachedFromWindow() { io.shutdownNow(); ui.removeCallbacksAndMessages(null); super.onDetachedFromWindow() }

    private fun fresh() {
        val a = Engine.title(); val id = a?.optLong(0)?.toString() ?: ""; if (id == want) return; want = id
        if (a == null) { now = Face("", am("Nothing playing", "ምንም እየተጫወተ አይደለም"), "", null, plain, emptyList()); return }
        val say = if (secret) "Dante" to am("Locked", "ተቆልፏል") else a.optString(1) to a.optString(2)
        runCatching { io.execute {
            val b = if (secret) null else runCatching { Library.bitmap(c, id.toLong(), min(1080, max(width, height).coerceAtLeast(720))) }.getOrNull(); val l = if (b == null || grey) plain else look(b); val w = if (stand && Engine.yes("Show synced lyrics", 1)) runCatching { words(id.toLong()) }.getOrDefault(emptyList()) else emptyList(); val f = Face(id, say.first, say.second, b, l, w)
            ui.post { if (want == id) { old = now; now = f; turn = if (old == null) 1f else 0f; turnAt = SystemClock.uptimeMillis(); line = -1; lineWas = -1; invalidate() } }
        } }
    }
    private fun words(id: Long): List<Pair<Long, String>> {
        val k = Library.key(c, id); val t = Words.own(c, k)?.optString("t")?.takeIf { it.isNotEmpty() } ?: Library.lyrics(c, id).first; val off = (Engine.cfg.optJSONObject("lyoff")?.optLong(k) ?: 0L) * 100; val r = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]"); val o = ArrayList<Pair<Long, String>>()
        for (l in t.lines()) { val s = l.replace(Regex("\\[\\d+:\\d+[^\\]]*\\]|<\\d+:\\d+[^>]*>"), "").trim(); if (s.isEmpty() || s.startsWith("[")) continue; for (m in r.findAll(l)) o += (m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + (m.groupValues[3].takeIf { it.isNotEmpty() }?.let { ("0.$it").toDouble() * 1000 }?.toLong() ?: 0) + off) to s }
        return o.sortedBy { it.first }
    }
    /* the strongest colour of the cover, turned into a dark set of tones */
    private fun look(b: Bitmap): Look {
        val s = Bitmap.createScaledBitmap(b, 24, 24, true); val w = FloatArray(18); val hue = FloatArray(18); val sat = FloatArray(18); val v = FloatArray(3)
        for (x in 0 until 24) for (y in 0 until 24) { Color.colorToHSV(s.getPixel(x, y), v); val k = v[1] * v[1] * (.3f + v[2]); if (v[2] < .16f) continue; val i = (v[0] / 20).toInt().coerceIn(0, 17); w[i] += k; hue[i] += v[0] * k; sat[i] += v[1] * k }
        val i = w.indices.maxByOrNull { w[it] } ?: 0; if (w[i] < 6f) return Look(0xff17171a.toInt(), 0xff29292d.toInt(), 0xffe2e0e6.toInt(), 0xff1d1d20.toInt(), 0xffc9c4b8.toInt(), 0xff1f1d18.toInt(), 0xfff3f2f5.toInt(), 0xffbdbcc2.toInt())
        val h = hue[i] / w[i]; val q = (sat[i] / w[i]).coerceIn(.3f, .9f); fun t(a: Float, l: Float, d: Float = 0f) = Color.HSVToColor(floatArrayOf((h + d + 360) % 360, a, l))
        return Look(t(q * .72f, .2f), t(q * .62f, .33f), t(q * .38f, .96f), t(q * .7f, .17f), t(q * .42f, .93f, 48f), t(q * .7f, .18f, 48f), t(.05f, .97f), t(q * .2f, .8f))
    }

    private fun mix(a: Int, b: Int, k: Float) = Color.argb(255, (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt())
    private fun text(g: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, bold: Boolean, w: Float, a: Float = 1f, mid: Boolean = false) { tp.typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT; tp.textSize = size; tp.color = col; tp.alpha = (255 * a).toInt().coerceIn(0, 255); tp.textAlign = if (mid) Paint.Align.CENTER else Paint.Align.LEFT; g.drawText(TextUtils.ellipsize(s, tp, w, TextUtils.TruncateAt.END).toString(), x, y, tp) }
    private fun wrap(s: String, size: Float, w: Float, most: Int): List<String> { tp.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); tp.textSize = size; val o = ArrayList<String>(); var l = ""; for (x in s.split(' ')) { val n = if (l.isEmpty()) x else "$l $x"; if (l.isNotEmpty() && tp.measureText(n) > w) { o += l; l = x } else l = n }; o += l; return if (o.size > most) o.take(most - 1) + o.drop(most - 1).joinToString(" ") else o }
    private fun cover(g: Canvas, f: Face?, l: Float, t: Float, s: Float, a: Float) {
        if (f == null || a <= 0) return; val r = 28 * dp; box.set(l, t, l + s, t + s); p.shader = null; p.alpha = (255 * a).toInt()
        if (f.pic != null) { g.save(); path.reset(); path.addRoundRect(box, r, r, Path.Direction.CW); val sh = BitmapShader(f.pic, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP); val m = Matrix(); m.setScale(s / f.pic.width, s / f.pic.height); m.postTranslate(l, t); sh.setLocalMatrix(m); p.shader = sh; g.drawRoundRect(box, r, r, p); p.shader = null; g.restore() }
        else { p.color = f.look.sf; p.alpha = (255 * a).toInt(); g.drawRoundRect(box, r, r, p); logo?.let { val n = (s * .42f).toInt(); val x = (l + (s - n) / 2).toInt(); val y = (t + (s - n) / 2).toInt(); it.setBounds(x, y, x + n, y + n); it.setTint(f.look.ac); it.alpha = (255 * a).toInt(); it.draw(g) } }
        p.alpha = 255
    }
    private fun icon(g: Canvas, r: Int, b: RectF, s: Float, col: Int) { val d = ico.getOrPut(r) { ContextCompat.getDrawable(c, r)!!.mutate() }; val x = (b.centerX() - s / 2).toInt(); val y = (b.centerY() - s / 2).toInt(); d.setBounds(x, y, (x + s).toInt(), (y + s).toInt()); d.setTint(col); d.draw(g) }
    private fun buttons(g: Canvas, l: Float, t: Float, w: Float, h: Float, k: Look) {
        val gap = 6 * dp; val u = (w - 2 * gap) / 3.5f; val rd = h / 2; val s = 18 * dp; spots[0].set(l, t, l + u, t + h); spots[1].set(l + u + gap, t, l + u + gap + u * 1.5f, t + h); spots[2].set(spots[1].right + gap, t, l + w, t + h)
        fun key(i: Int, col: Int, lr: Float, rr: Float) { path.reset(); path.addRoundRect(spots[i], floatArrayOf(lr, lr, rr, rr, rr, rr, lr, lr), Path.Direction.CW); p.color = if (down == i) mix(col, k.bg, .22f) else col; g.drawPath(path, p) }
        val side = mix(k.sf, k.ac, .1f); key(0, side, rd, rd); key(2, side, rd, rd); val pr = rd + (26 * dp - rd) * play; key(1, k.ac, pr, pr); icon(g, R.drawable.i_prev, spots[0], h * .42f, k.tx); icon(g, R.drawable.i_next, spots[2], h * .42f, k.tx); icon(g, if (Engine.on()) R.drawable.i_pause else R.drawable.i_play, spots[1], h * .46f, k.on)
    }
    private fun bar(g: Canvas, l: Float, y: Float, w: Float, k: Look) {
        val d = Engine.len(); val f = if (seekTo >= 0) seekTo else if (d > 0) (Engine.pos() / d.toFloat()).coerceIn(0f, 1f) else 0f; spots[3].set(l - 8 * dp, y - 22 * dp, l + w + 8 * dp, y + 22 * dp); val b = 3 * dp; val x = l + w * f; p.color = k.sf; box.set(min(l + w, x + 6 * dp), y - b, l + w, y + b); g.drawRoundRect(box, b, b, p); p.color = k.ac; box.set(l, y - b, max(l, x - 3 * dp), y + b); g.drawRoundRect(box, b, b, p); box.set(x - 2 * dp, y - 13 * dp, x + 2 * dp, y + 13 * dp); g.drawRoundRect(box, 2 * dp, 2 * dp, p)
        val at = (f * d).toLong(); val m = { t: Long -> "${t / 60000}:${"%02d".format(t / 1000 % 60)}" }; text(g, m(at), l, y + 32 * dp, 14 * dp, k.mu, false, 90 * dp); tp.textAlign = Paint.Align.RIGHT; tp.textSize = 14 * dp; g.drawText(m(d), l + w, y + 32 * dp, tp)
    }

    override fun onDraw(g: Canvas) {
        val t = SystemClock.uptimeMillis(); val dt = if (frame == 0L) 0f else ((t - frame) / 1000f).coerceAtMost(.05f); frame = t; var more = false; val f = now ?: return g.drawColor(plain.bg); if (turn < 1f) { turn = ((t - turnAt) / 420f).coerceIn(0f, 1f); more = turn < 1f; if (!more) old = null }
        val e = ease.getInterpolation(turn); val o = old; val k = if (o == null) f.look else Look(mix(o.look.bg, f.look.bg, e), mix(o.look.sf, f.look.sf, e), mix(o.look.ac, f.look.ac, e), mix(o.look.on, f.look.on, e), mix(o.look.tc, f.look.tc, e), mix(o.look.ot, f.look.ot, e), mix(o.look.tx, f.look.tx, e), mix(o.look.mu, f.look.mu, e))
        val goal = if (Engine.on()) 1f else 0f; if (play != goal) { play = if (goal > play) min(1f, play + dt * 6) else max(0f, play - dt * 6); more = more || play != goal }
        val cal = Calendar.getInstance(); val hr = if (android.text.format.DateFormat.is24HourFormat(c)) "%02d".format(cal.get(Calendar.HOUR_OF_DAY)) else "${cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }}"; val clock = hr + ":%02d".format(cal.get(Calendar.MINUTE)); val W = width.toFloat(); val H = height.toFloat()
        if (!stand) {
            val q = (abs(slide) / (H * .5f)).coerceIn(0f, 1f); g.drawColor(Color.argb((255 * (1 - q * .85f)).toInt(), Color.red(k.bg), Color.green(k.bg), Color.blue(k.bg)), PorterDuff.Mode.SRC); g.save(); g.translate(0f, slide)
            val M = 26 * dp; val top = inset + 26 * dp; text(g, clock, W / 2, top + 62 * dp, 76 * dp, k.tx, true, W, 1f, true); text(g, android.text.format.DateFormat.format("EEEE, d MMMM", cal).toString(), W / 2, top + 92 * dp, 18 * dp, k.mu, false, W, 1f, true)
            val bh = 84 * dp; val by = H - foot - 78 * dp - bh; val seek = by - 62 * dp; val names = seek - 76 * dp; val room = names - 30 * dp - (top + 116 * dp); val s = min(W - 2 * M, room); val cx = (W - s) / 2; val cy = top + 116 * dp + (room - s) / 2
            cover(g, o, cx, cy, s, 1f); cover(g, f, cx, cy, s, if (o == null) 1f else e); text(g, f.t, M, names + 20 * dp, 26 * dp, k.tx, true, W - 2 * M, e); text(g, f.a, M, names + 48 * dp, 18 * dp, k.mu, false, W - 2 * M, e); bar(g, M, seek, W - 2 * M, k); buttons(g, M, by, W - 2 * M, bh, k); text(g, am("Swipe up", "ወደ ላይ ያንሸራትቱ"), W / 2, H - foot - 30 * dp, 14 * dp, k.mu, false, W, .8f, true); g.restore()
        } else {
            /* a few points of movement every two minutes, so nothing is ever burnt into the screen */
            val mv = (System.currentTimeMillis() / 120_000).toInt(); val sx = intArrayOf(0, 8, 14, 8, 0, -8, -14, -8)[mv % 8] * dp; val sy = intArrayOf(0, 6, 0, -6, -10, -4, 4, 10)[mv % 8] * dp; g.drawColor(k.bg); g.save(); g.translate(sx, sy)
            val M = 30 * dp; val L = inset + M; val s = min(H - 2 * M, W * .46f); val cy = (H - s) / 2; cover(g, o, L, cy, s, 1f); cover(g, f, L, cy, s, if (o == null) 1f else e); val x = L + s + 34 * dp; val w = W - x - M - inset * .5f
            text(g, clock, x, M + 58 * dp, 74 * dp, k.tx, true, w - 60 * dp); text(g, android.text.format.DateFormat.format("EEEE, d MMMM", cal).toString(), x + 3 * dp, M + 86 * dp, 16 * dp, k.mu, false, w)
            spots[4].set(x + w - 48 * dp, M - 6 * dp, x + w + 6 * dp, M + 48 * dp); icon(g, R.drawable.i_close, spots[4], 26 * dp, k.mu); val bh = 72 * dp; val by = H - M - bh; buttons(g, x, by, w, bh, k); val mid = M + 104 * dp; val end = by - 22 * dp
            val at = Engine.pos() + 120; val i = f.words.indexOfLast { it.first <= at }
            if (f.words.isEmpty()) { val y = (mid + end) / 2; text(g, f.t, x, y, 32 * dp, k.tx, true, w, e); text(g, f.a, x, y + 30 * dp, 19 * dp, k.mu, false, w, e) } else {
                if (i != line) { lineWas = line; line = i; lineAt = t }; val z = ease.getInterpolation(((t - lineAt) / 380f).coerceIn(0f, 1f)); if (z < 1f) more = true; g.save(); g.clipRect(x - 4 * dp, mid - 6 * dp, x + w + 10 * dp, end); val big = 27 * dp; val lh = 33 * dp; var y = mid + 24 * dp
                /* the line before moves up and out while the next one arrives */
                fun block(n: Int, y1: Float, col: Int, a: Float): Float { var yy = y1; val ls = f.words.getOrNull(n)?.let { wrap(it.second, big, w, 3) } ?: return yy; for (l in ls) { text(g, l, x, yy, big, col, true, w, a); yy += lh }; return yy + 8 * dp }
                val hPrev = if (z < 1f && lineWas in f.words.indices && line == lineWas + 1) (wrap(f.words[lineWas].second, big, w, 3).size * lh + 8 * dp) else 0f; if (hPrev > 0) block(lineWas, y - hPrev * z, k.mu, 1 - z); y += hPrev * (1 - z); if (i < 0) { text(g, f.t, x, y, big, k.tx, true, w); y += lh + 8 * dp } else y = block(i, y, mix(k.mu, k.ac, z), 1f); var n = i + 1; while (y < end && n < f.words.size) { y = block(n, y, k.mu, .55f); n++ }; g.restore()
                /* wake exactly when the next line begins */
                f.words.getOrNull(i + 1)?.let { val left = it.first - at; if (Engine.on() && left in 1..260) postInvalidateDelayed(left) }
            }
            g.restore(); val hrs = cal.get(Calendar.HOUR_OF_DAY); if (Engine.yes("Dim the stand at night", 1) && (hrs >= 22 || hrs < 6)) g.drawColor(0xa8000000.toInt())
        }
        if (more) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val sx = ev.x; val sy = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = sx; y0 = sy; t0 = SystemClock.uptimeMillis(); drag = false; down = spots.indexOfFirst { it.contains(sx, sy) }; if (down == 3 && Engine.len() > 0) { seekTo = at(sx) }
                invalidate() }
            MotionEvent.ACTION_MOVE -> { dx = sx - x0; dy = sy - y0; if (down == 3) { seekTo = at(sx); invalidate() } else if (!stand && (drag || abs(dy) > 14 * dp)) { drag = true; down = -1; slide = dy * if (dy < 0) 1f else .5f; invalidate() } else if (abs(dx) + abs(dy) > 40 * dp) { down = -1; invalidate() } }
            MotionEvent.ACTION_UP -> { val i = down; down = -1; if (i == 3) { if (seekTo >= 0) Engine.seek((seekTo * Engine.len()).toLong()); seekTo = -1f } else if (drag) { val v = slide / max(1L, SystemClock.uptimeMillis() - t0) / dp; if (abs(slide) > 90 * dp || abs(v) > .5f) fly() else back() } else if (i >= 0) press(i); invalidate() }
            MotionEvent.ACTION_CANCEL -> { down = -1; seekTo = -1f; if (drag) back(); invalidate() }
        }
        return true
    }
    private fun at(x: Float) = ((x - spots[3].left - 8 * dp) / (spots[3].width() - 16 * dp)).coerceIn(0f, 1f)
    private fun press(i: Int) { if (Engine.yes("Vibrate on touch", 1)) Engine.buzz(8); when (i) { 0 -> { Engine.front.seekToPrevious(); Engine.play() }; 1 -> if (Engine.on()) Engine.pause() else Engine.play(); 2 -> { Engine.front.seekToNext(); Engine.play() }; 4 -> leave() }; ui.removeCallbacks(beat); beat.run() }
    private fun move(to: Float, ms: Long, done: () -> Unit) { android.animation.ValueAnimator.ofFloat(slide, to).apply { duration = ms; interpolator = ease; addUpdateListener { slide = it.animatedValue as Float; invalidate() }; addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) = done() }); start() } }
    private fun back() = move(0f, 260) {}
    private fun fly() = move(if (slide < 0) -height.toFloat() else height.toFloat(), 220) { leave() }
}
