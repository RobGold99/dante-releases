package studio.gezat.dante

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.util.UnstableApi
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.Executors

object Perm {
    val name = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    fun audio(c: Context) = ContextCompat.checkSelfPermission(c, name) == PackageManager.PERMISSION_GRANTED
}

/** One full-screen page holding Dante's screens, and the bridge between them and Android. */
@androidx.annotation.OptIn(UnstableApi::class)
class DanteActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val h = Handler(Looper.getMainLooper()); private val io = Executors.newFixedThreadPool(2); private val mixer = Executors.newSingleThreadExecutor()
    private var top = 0; private var ime = 0; private var alive = false; private var opened: String? = null
    private val prefs by lazy { getSharedPreferences("d", 0) }
    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { emit("perm", JSONObject().put("ok", it)) }
    private val askNotes = registerForActivityResult(ActivityResultContracts.RequestPermission()) { emit("dev", dev()) }
    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> io.execute { emit("file", if (u == null) JSONObject() else runCatching { JSONObject().put("name", nameOf(u)).put("text", contentResolver.openInputStream(u)!!.use { Library.text(it.readBytes()) }) }.getOrDefault(JSONObject())) } }
    private val openPic = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> io.execute { emit("file", JSONObject().put("cover", u != null && Tags.picture(this, u)).put("none", u == null)) } }
    private var asked: ((Boolean) -> Unit)? = null
    private val askWrite = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r -> asked?.also { asked = null }?.invoke(r.resultCode == RESULT_OK) }
    private val askStore = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> asked?.also { asked = null }?.invoke(ok) }
    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) { runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; prefs.edit().putString("tree", u.toString()).apply() }; emit("file", JSONObject().apply { if (u != null) put("name", lrcName()) }) }
    private val saver = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = emit("dev", dev()) }
    private var watch: ContentObserver? = null
    private lateinit var frame: android.widget.FrameLayout

    /* Lock Dante: a plain cover stays over everything until the phone's own fingerprint, face or PIN says yes. A minute away does not count */
    private var gate: View? = null; private var asking = false; private var away = 0L; private var open = false; private var proof: ((Boolean) -> Unit)? = null
    private val confirm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> proven(r.resultCode == RESULT_OK) }
    private fun locked() = Engine.yes("Lock Dante", 0) && getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
    private fun proven(ok: Boolean) { asking = false; proof?.let { proof = null; it(ok) }; if (ok) { open = true; gate?.let { g -> gate = null; g.animate().alpha(0f).setDuration(220).withEndAction { frame.removeView(g) }.start() } } }
    private fun guard() {
        if (Engine.yes("Lock Dante", 0)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE); if (open && System.currentTimeMillis() - away > 60_000) open = false; if (open || !locked()) return
        if (gate == null) { val d = resources.displayMetrics.density; gate = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setBackgroundColor(Color.parseColor("#15160f")); isClickable = true
            addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_mono); setColorFilter(Color.parseColor("#cfe08a")) }, android.widget.LinearLayout.LayoutParams((96 * d).toInt(), (96 * d).toInt()))
            addView(android.widget.TextView(context).apply { text = if (Engine.opt("Language", "English") == "English") "Unlock" else "ክፈት"; setTextColor(Color.parseColor("#1f240a")); textSize = 17f; typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = android.view.Gravity.CENTER; background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 28 * d; setColor(Color.parseColor("#cfe08a")) }; setOnClickListener { prove() } }, android.widget.LinearLayout.LayoutParams((168 * d).toInt(), (56 * d).toInt()).apply { topMargin = (40 * d).toInt() }) }.also { frame.addView(it, android.widget.FrameLayout.LayoutParams(-1, -1)) } }
        prove()
    }
    @Suppress("DEPRECATION")
    private fun prove() {
        if (asking) return; asking = true; val t = if (Engine.opt("Language", "English") == "English") "Unlock Dante" else "ዳንቴን ይክፈቱ"
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            android.hardware.biometrics.BiometricPrompt.Builder(this).setTitle(t).apply { if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL) else setDeviceCredentialAllowed(true) }.build().authenticate(CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) = proven(true)
                override fun onAuthenticationError(code: Int, m: CharSequence?) = proven(false)
            }); return }
        val i = getSystemService(android.app.KeyguardManager::class.java).createConfirmDeviceCredentialIntent(t, null); if (i == null) proven(true) else confirm.launch(i)
    }

    /* phone sideways, charging, Dante open: the stand. Turned off by one switch, and closing it by hand keeps it closed until the phone was upright again */
    private var tilt: android.view.OrientationEventListener? = null; private var side = false; private var rested = true
    /* Android only speaks up when the angle changes, and a phone on a stand keeps still: so a timer, not a second reading */
    private val lie = Runnable { if (side && rested && ime <= 0 && gate == null && !ShowActivity.standing && Engine.yes("Stand mode", 1) && ShowActivity.charging(this)) stand() }
    private fun lean() {
        if (tilt == null) tilt = object : android.view.OrientationEventListener(this) { override fun onOrientationChanged(a: Int) {
            if (a == ORIENTATION_UNKNOWN) return; val lying = a in 65..115 || a in 245..295; if (!lying) { side = false; h.removeCallbacks(lie); if (a < 35 || a > 325) rested = true; return }
            if (!side) { side = true; h.postDelayed(lie, 900) } } }
        tilt?.let { if (it.canDetectOrientation() && Engine.yes("Stand mode", 1)) it.enable() else { it.disable(); side = false; h.removeCallbacks(lie) } }
    }
    private fun stand() { rested = false; runCatching { startActivity(Intent(this, StandActivity::class.java)) } }

    /* icons: the same Dante in other colours. The launcher shows whichever one is switched on */
    private val icons = listOf("MainActivity", "IconBlue", "IconCoral", "IconViolet", "IconMint", "IconNight")
    private fun icon(n: Int) { val pm = packageManager; for ((i, x) in icons.withIndex()) if (i == n) pm.setComponentEnabledSetting(ComponentName(packageName, "studio.gezat.dante.$x"), if (i == 0) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP); for ((i, x) in icons.withIndex()) if (i != n) pm.setComponentEnabledSetting(ComponentName(packageName, "studio.gezat.dante.$x"), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }

    /** songs leave the phone for good. Android asks once more where it wants to */
    private fun delete(ids: List<Long>) {
        val us = ids.map { Library.uri(it) }; fun gone(ok: List<Long>) { ok.forEach { Tags.own(this, it).delete(); Tags.forget(this, it) }; emit("deleted", JSONObject().put("ids", JSONArray(ok.map { it.toString() }))); if (ok.isNotEmpty()) scan() }
        fun left() = ids.filter { id -> contentResolver.query(Library.uri(id), arrayOf("_id"), null, null, null)?.use { it.moveToFirst() } == true }.toSet()
        ids.forEach { Engine.drop(it) }
        if (Build.VERSION.SDK_INT >= 30) { asked = { _ -> io.execute { val l = left(); gone(ids.filter { it !in l }) } }; askWrite.launch(IntentSenderRequest.Builder(MediaStore.createDeleteRequest(contentResolver, us).intentSender).build()); return }
        mayWrite(ids) { ok -> io.execute { if (ok) us.forEach { runCatching { contentResolver.delete(it, null, null) }.onFailure { e -> android.util.Log.w("Dante", "delete", e) } }; val l = left(); gone(ids.filter { it !in l }) } }
    }
    private val askCar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { emit("paired", paired()) }
    @SuppressLint("MissingPermission")
    private fun paired(): JSONObject { val o = JSONObject(); if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return o.put("no", true); val a = JSONArray(); runCatching { getSystemService(android.bluetooth.BluetoothManager::class.java).adapter?.bondedDevices?.forEach { a.put(JSONObject().put("a", it.address).put("n", it.name ?: it.address)) } }; return o.put("l", a).put("off", runCatching { getSystemService(android.bluetooth.BluetoothManager::class.java).adapter?.isEnabled == false }.getOrDefault(false)) }
    /** a part of a song as the phone's ringtone. Choosing it as the phone's own sound needs one permission page; without it the sound is still saved */
    private var ringing: Pair<Uri, String>? = null
    private fun ring(o: JSONObject) {
        val kind = o.optString("kind", "ring"); val go = { io.execute {
            val r = runCatching { val f = Ring.cut(this, o.getLong("id"), o.getLong("a"), o.getLong("b"), o.optBoolean("soft", true)); Ring.keep(this, f, o.optString("name"), o.optString("artist"), kind) }.onFailure { android.util.Log.w("Dante", "ring", it) }
            val u = r.getOrNull(); if (u == null) emit("rung", JSONObject().put("why", "failed")) else if (!o.optBoolean("set")) emit("rung", JSONObject().put("saved", true)) else if (Settings.System.canWrite(this)) emit("rung", JSONObject().put("set", runCatching { Ring.use(this, u, kind) }.isSuccess).put("saved", true)) else { ringing = u to kind; emit("rung", JSONObject().put("saved", true).put("ask", true)) }
        } }
        if (Build.VERSION.SDK_INT < 29 && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) h.post { asked = { ok -> if (ok) go() else emit("rung", JSONObject().put("why", "no")) }; askStore.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } else go()
    }
    private fun rang() { val r = ringing ?: return; if (Settings.System.canWrite(this)) { ringing = null; io.execute { emit("rung", JSONObject().put("set", runCatching { Ring.use(this, r.first, r.second) }.isSuccess)) } } }

    /* the S Pen button, and any keyboard: Samsung sends what res/xml/spen.xml promises */
    override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
        val m = if (!e.isCtrlPressed) 0 else when (e.keyCode) { android.view.KeyEvent.KEYCODE_P -> 1; android.view.KeyEvent.KEYCODE_N -> 2; android.view.KeyEvent.KEYCODE_B -> 3; android.view.KeyEvent.KEYCODE_L -> 4; android.view.KeyEvent.KEYCODE_F -> 5; android.view.KeyEvent.KEYCODE_R -> 6; else -> 0 }
        if (m == 0) return super.dispatchKeyEvent(e); if (e.action == android.view.KeyEvent.ACTION_DOWN && e.repeatCount == 0) when (m) { 1 -> if (Engine.on()) Engine.pause() else Engine.play(); 2 -> Engine.front.seekToNext(); 3 -> Engine.front.seekToPrevious(); 4 -> emit("pen", JSONObject().put("w", "like")); 5 -> Engine.front.seekForward(); 6 -> Engine.front.seekBack() }; return true
    }

    /** an email with everything filled in; it is sent by the owner, from their own mail app */
    private fun mail(o: JSONObject) {
        val u = Uri.parse("mailto:" + Uri.encode(o.getString("to"), "@") + "?subject=" + Uri.encode(o.getString("subject")) + "&body=" + Uri.encode(o.getString("body")))
        try { startActivity(Intent(Intent.ACTION_SENDTO, u)) } catch (e: ActivityNotFoundException) { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Dante", o.getString("body"))); emit("say", JSONObject().put("t", "No mail app was found. The report is copied; send it to ${o.getString("to")}")) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); WindowCompat.setDecorFitsSystemWindows(window, false); if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply { if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        volumeControlStream = AudioManager.STREAM_MUSIC; Engine.ensure(this); Engine.sink = { e, s -> emit(e, s) }; opened = intent?.getStringExtra("open")
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#111114")); overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false; isLongClickable = false; setOnLongClickListener { true }
            settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; textZoom = 100; setSupportZoom(false); allowFileAccess = false; allowContentAccess = false; cacheMode = WebSettings.LOAD_NO_CACHE }
            if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true); settings.blockNetworkLoads = true; webViewClient = Files(); setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); addJavascriptInterface(Bridge(), "Native")
        }
        frame = android.widget.FrameLayout(this).apply { addView(web) }; setContentView(frame)
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, i ->
            val nav = ShowActivity.buttons(this, i); top = maxOf(i.getInsets(WindowInsetsCompat.Type.statusBars()).top, i.getInsets(WindowInsetsCompat.Type.displayCutout()).top); ime = (i.getInsets(WindowInsetsCompat.Type.ime()).bottom - nav).coerceAtLeast(0)
            (v.layoutParams as android.widget.FrameLayout.LayoutParams).let { l -> if (l.bottomMargin != nav) { l.bottomMargin = nav; v.layoutParams = l } }; emit("dev", dev()); i
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { web.evaluateJavascript("!!(window.back&&window.back())") { if (it != "true") moveTaskToBack(true) } } })
        ContextCompat.registerReceiver(this, saver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        web.loadUrl("https://$HOST/index.html"); io.execute { Library.trim(this, Engine.num("Cache limit", 500)) }
    }

    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { Heat.touched = System.currentTimeMillis(); return super.dispatchTouchEvent(e) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); i.getStringExtra("open")?.let { web.evaluateJavascript("window.open1&&window.open1(${JSONObject.quote(it)})", null) } }
    /* Android closes an app for a moment when its icon changes, so this happens once the app has really been left */
    private val dress = Runnable { io.execute { val n = prefs.getInt("icon", 0); prefs.edit().putInt("iconNow", n).commit(); runCatching { icon(n) }.onFailure { android.util.Log.w("Dante", "icon", it) } } }
    override fun onStart() { super.onStart(); stopped = false; h.removeCallbacks(dress); guard(); if (gate != null) cover?.let { frame.removeView(it); cover = null } else unveil() }
    override fun onStop() { super.onStop(); stopped = true; veil(); Scratch.off(); if (!isChangingConfigurations) Engine.untaste(false); if (prefs.getInt("icon", 0) != prefs.getInt("iconNow", 0)) h.postDelayed(dress, 2000); away = System.currentTimeMillis() }
    /* Android may throw away the drawn page while another app is in front, and drawing it again takes a moment: that was a blink. So a still picture of the
       last screen waits on top, and leaves once the page underneath has really been drawn */
    private var still: android.graphics.Bitmap? = null; private var cover: android.widget.ImageView? = null; private var coming = 0
    private fun shoot() {
        val v = window.decorView; if (v.width == 0 || gate != null || window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) { still = null; return }
        val b = still?.takeIf { it.width == v.width && it.height == v.height && cover == null } ?: runCatching { android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888) }.getOrNull() ?: return; still = null
        runCatching { android.view.PixelCopy.request(window, b, { ok -> if (ok == android.view.PixelCopy.SUCCESS) { still = b; if (away > 0 && stopped) veil() } }, h) }
    }
    private var stopped = false
    private fun veil() { if (BuildConfig.DEBUG && Engine.yes("noveil", 0)) return; val b = still ?: return; if (cover != null || gate != null) return; cover = android.widget.ImageView(this).apply { setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.FIT_XY }; frame.addView(cover, android.widget.FrameLayout.LayoutParams(-1, -1)) }
    private fun unveil() {
        val me = ++coming; val c = cover ?: return; fun go() { if (cover !== c || me != coming) return; cover = null; c.animate().alpha(0f).setDuration(140).withEndAction { frame.removeView(c); c.setImageDrawable(null) }.start() }
        web.invalidate(); web.postVisualStateCallback(me.toLong(), object : WebView.VisualStateCallback() { override fun onComplete(id: Long) { web.postOnAnimation { web.postOnAnimation { go() } } } }); h.postDelayed({ go() }, 900)
    }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE && cover == null) still = null }
    override fun onPause() { super.onPause(); shoot(); tilt?.disable() }
    override fun onResume() { super.onResume(); lean(); rang(); emit("dev", dev()); if (Perm.audio(this)) emit("perm", JSONObject().put("ok", true).put("quiet", true)) }
    override fun onConfigurationChanged(n: Configuration) { super.onConfigurationChanged(n); emit("dev", dev()) }
    override fun onDestroy() { tilt?.disable(); Engine.sink = null; watch?.let { contentResolver.unregisterContentObserver(it) }; runCatching { unregisterReceiver(saver) }; web.destroy(); super.onDestroy() }

    private fun emit(e: String, o: Any) { h.post { if (!isDestroyed && alive) web.evaluateJavascript("window.dn&&window.dn(${JSONObject.quote(e)},${o.toString().replace("\u2028", " ").replace("\u2029", " ")})", null) } }
    private fun nameOf(u: Uri): String = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Playlist"
    private fun lrcName(): String = prefs.getString("tree", null)?.let { Uri.decode(it).substringAfterLast(':').ifEmpty { "phone storage" } } ?: ""
    private fun dev(): JSONObject {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager; val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }; val pm = getSystemService(POWER_SERVICE) as PowerManager
        return JSONObject().put("w", resources.displayMetrics.widthPixels).put("top", top).put("ime", ime).put("version", BuildConfig.VERSION_NAME).put("rate", (getSystemService(AUDIO_SERVICE) as AudioManager).getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000)
            .put("notes", NotificationManagerCompat.from(this).areNotificationsEnabled()).put("night", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES).put("save", pm.isPowerSaveMode).put("free", pm.isIgnoringBatteryOptimizations(packageName)).put("lite", am.isLowRamDevice || mi.totalMem < 3_300_000_000L).put("noblur", Build.VERSION.SDK_INT <= 30).put("over", ShowActivity.may(this)).put("safe", getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure).put("lrc", lrcName()).put("sdk", Build.VERSION.SDK_INT).put("quiet", Build.VERSION.SDK_INT < 30 && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
    }

    private fun scan() = io.execute {
        val l = runCatching { Library.scan(this) }.getOrDefault(JSONArray()); Store.write(this, "lib.json", l.toString()); emit("lib", l)
        h.post { if (watch == null) watch = object : ContentObserver(h) { override fun onChange(s: Boolean) { h.removeCallbacks(changed); h.postDelayed(changed, 4000) } }.also { contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, it) } }
        if (Engine.yes("Sort my library by heat", 1)) Heat.start(this, (0 until l.length()).map { l.getJSONObject(it).getLong("id") }, Engine.opt("Analyse new songs", "Any time") == "Only while charging") { emit("heat", it) }
    }
    /* Android wants a yes from the owner before an app changes a song it did not make */
    private fun mayWrite(ids: List<Long>, then: (Boolean) -> Unit) {
        val us = ids.map { Library.uri(it) }
        if (Build.VERSION.SDK_INT >= 30) { if (us.all { checkUriPermission(it, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED }) return then(true); asked = then; runCatching { askWrite.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(contentResolver, us).intentSender).build()) }.onFailure { asked = null; then(false) }; return }
        fun each(i: Int) {
            if (Build.VERSION.SDK_INT < 29 || i >= us.size) return then(true)
            try { contentResolver.openFileDescriptor(us[i], "rw")?.close(); each(i + 1) } catch (e: android.app.RecoverableSecurityException) { asked = { ok -> if (ok) each(i + 1) else then(false) }; askWrite.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build()) } catch (e: Exception) { each(i + 1) }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) each(0) else { asked = { ok -> if (ok || Build.VERSION.SDK_INT >= 29) each(0) else then(false) }; askStore.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
    }
    /** {items: [{id, set}], cover: "new" | "none" | "", file: bool} */
    private fun edit(o: JSONObject) {
        val l = o.getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }; val how = o.optString("cover"); val pic = if (how.startsWith("web:")) Online.picture(this, how.substring(4))?.readBytes() else if (how == "new") runCatching { File(cacheDir, "newcover.jpg").readBytes() }.getOrNull() else null; val ids = l.map { it.getLong("id") }
        /* covers drawn for many songs at once: each item names its own picture */
        val each = HashMap<String, ByteArray?>(); val mine = HashMap<Long, String>(); if (how == "each") l.forEach { mine[it.getLong("id")] = it.optString("pic") }; fun pic(id: Long): ByteArray? = if (how != "each") pic else synchronized(each) { each.getOrPut(mine[id] ?: "") { runCatching { File(cacheDir, "newcover${mine[id]}.jpg").readBytes() }.getOrNull() } }
        fun inside(id: Long) { pic(id)?.let { Tags.own(this, id).writeBytes(it) } }
        fun finish(ok: List<Long>, bad: JSONObject, no: Boolean) { ids.forEach { Tags.forget(this, it) }; emit("edited", JSONObject().put("ok", JSONArray(ok.map { it.toString() })).put("bad", bad).put("no", no)); if (ok.isNotEmpty()) scan() }
        if (!o.optBoolean("file")) return io.execute { ids.forEach { if (how == "none") Tags.own(this, it).delete() else inside(it) }; finish(emptyList(), JSONObject(), false) }
        mayWrite(ids) { yes -> io.execute {
            if (!yes) return@execute finish(emptyList(), JSONObject(), true); val ok = ArrayList<Long>(); val bad = JSONObject(); val paths = ArrayList<String>()
            l.forEachIndexed { i, x -> val id = x.getLong("id"); val why = Tags.write(this, id, x.optJSONObject("set") ?: JSONObject(), pic(id), how == "none"); if (why == null) { ok += id; runCatching { contentResolver.query(Library.uri(id), arrayOf("_data"), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0)?.let { paths += it } } } } else { bad.put(id.toString(), why); inside(id) }; emit("editing", JSONObject().put("n", i + 1).put("of", l.size)) }
            if (paths.isEmpty()) return@execute finish(ok, bad, false)
            var left = paths.size; val done = Runnable { io.execute { finish(ok, bad, false) } }; h.postDelayed(done, 8000)
            android.media.MediaScannerConnection.scanFile(this, paths.toTypedArray(), null) { _, _ -> h.post { if (--left == 0) { h.removeCallbacks(done); done.run() } } }
        } }
    }
    /** a finished picture: to Instagram, to any app, or into the gallery */
    private fun shareImage(o: JSONObject): String {
        val raw = android.util.Base64.decode(o.getString("b64"), android.util.Base64.DEFAULT); val name = o.optString("name", "dante") + ".jpg"
        if (o.optString("to") == "save") {
            if (Build.VERSION.SDK_INT >= 29) { val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put("_display_name", name); put("mime_type", "image/jpeg"); put("relative_path", "Pictures/Dante/") })!!; contentResolver.openOutputStream(u)!!.use { it.write(raw) } }
            else { val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Dante").apply { mkdirs() }.resolve(name); f.writeBytes(raw); android.media.MediaScannerConnection.scanFile(this, arrayOf(f.path), null, null) }; return "Saved in your gallery, Pictures/Dante"
        }
        val d = File(cacheDir, "share").apply { mkdirs() }; d.listFiles()?.forEach { it.delete() }; val f = File(d, name).apply { writeBytes(raw) }; val u = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(name, u) }
        if (o.optString("to") == "instagram") try { startActivity(Intent(i).setPackage("com.instagram.android")); return "" } catch (e: android.content.ActivityNotFoundException) { startActivity(Intent.createChooser(i, null)); return "Instagram is not on this phone" }
        startActivity(Intent.createChooser(i, null)); return ""
    }
    private val changed = Runnable { emit("changed", JSONObject()) }

    /** Serves the screens and covers from inside the app. Nothing here ever reaches a network. */
    private inner class Files : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
            val p = r.url.path ?: "/"
            if (r.url.host == HOST) runCatching {
                if (p.startsWith("/newcover") && p != "/newcover.jpg") return ok("image/jpeg", File(cacheDir, p.substring(1)).inputStream(), false)
                if (p == "/newcover.jpg") return ok("image/jpeg", File(cacheDir, "newcover.jpg").inputStream(), false)
                if (p.startsWith("/web/")) return Online.picture(this@DanteActivity, p.substring(5))?.let { ok("image/jpeg", it.inputStream(), true) } ?: WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
                if (p.startsWith("/who/")) return Online.face(this@DanteActivity, p.substring(5))?.let { ok("image/jpeg", it.inputStream(), true) } ?: WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
                if (p.startsWith("/art/")) { val id = p.substring(5).toLong(); val a = Library.art(this@DanteActivity, id, (r.url.getQueryParameter("s")?.toIntOrNull() ?: 192).coerceIn(48, 1200)); return if (a != null) ok("image/jpeg", a.inputStream(), true) else ok("image/svg+xml", assets.open("www/cover${r.url.getQueryParameter("c")?.toIntOrNull()?.coerceIn(0, 2) ?: (id % 3)}.svg"), true) }
                return ok(when (p.substringAfterLast('.')) { "html" -> "text/html"; "js" -> "text/javascript"; "svg" -> "image/svg+xml"; "woff2" -> "font/woff2"; else -> "application/octet-stream" }, assets.open("www$p"), false)
            }
            return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
        }
        private fun ok(m: String, s: java.io.InputStream, keep: Boolean) = WebResourceResponse(m, if (m.startsWith("text")) "utf-8" else null, 200, "OK", mapOf("Cache-Control" to if (keep) "max-age=3600" else "no-store"), s)
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != HOST
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { recreate(); return true }
    }

    private inner class Bridge {
        @JavascriptInterface fun call(m: String, a: String): String {
            val v = runCatching { JSONTokener(a).nextValue() }.getOrNull(); val o = v as? JSONObject; val n = (v as? Number)?.toLong() ?: v?.toString()?.toLongOrNull() ?: 0L; val c = this@DanteActivity
            return runCatching { when (m) {
                "init" -> { alive = true; val ok = Perm.audio(c); JSONObject().put("perm", ok).put("lib", if (ok) JSONArray(Store.read(c, "lib.json") ?: "[]") else JSONArray()).put("heat", Heat.all(c)).put("plays", Store.obj(c, "plays.json")).put("state", JSONObject(Engine.last)).put("dev", dev()).toString().also { opened?.let { x -> opened = null; h.postDelayed({ web.evaluateJavascript("window.open1&&window.open1(${JSONObject.quote(x)})", null) }, 900) } } }
                "scan" -> { scan(); "" }
                "perm" -> { ui { askMusic.launch(Perm.name) }; "" }
                "askNotes" -> { if (Build.VERSION.SDK_INT >= 33) ui { askNotes.launch(Manifest.permission.POST_NOTIFICATIONS) }; "" }
                "play" -> { ui { Engine.start(o!!.getJSONArray("q"), o.getInt("i"), o.optBoolean("shuf"), o.optBoolean("dj"), o.optLong("pos", -1)) }; "" }
                "listen" -> { val l = v as JSONArray; Dj.listen(c, (0 until l.length()).map { l.getLong(it) }) { emit("beats", it) }; "" }
                "hush" -> { Dj.hush(); "" }
                "tap" -> { Engine.tap(if (v == true || v == "last") File(filesDir, "tap.raw") else null, v == "last"); "" }
                "beats" -> synchronized(Dj.all(c)) { Dj.all(c).toString() }
                "taste" -> { ui { if (o == null) Engine.untaste(v != false) else if (o.optBoolean("hush")) Engine.hushTaste() else Engine.taste(o.getLong("id"), o.getLong("a"), o.getLong("ms"), o.optBoolean("soft", true), o.optBoolean("again")) }; "" }
                "scr" -> { when (o!!.getString("w")) { "load" -> Scratch.load(c, o.getLong("id"), o.getLong("at")) { emit("scratch", JSONObject().put("ok", it)) }; "down" -> { Scratch.touch(); ui { Scratch.down(o.getLong("at")) } }; "move" -> Scratch.move(o.getDouble("by")); "up" -> ui { Scratch.up(o.optString("how")) }; "cut" -> Scratch.cut(o.optBoolean("on")); "off" -> ui { Scratch.drop() } }; JSONObject().put("p", Scratch.pos()).toString() }
                "ring" -> { ring(o!!); "" }
                "mixdown" -> { val l = o!!.getJSONArray("items").let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { Dj.Part(it.getLong(0), it.optLong(1), it.optLong(2)) } } }
                    mixer.execute { val f = File(cacheDir, "mix.m4a").apply { delete() }; try { var last = 0L; val ms = Replay.mix(c, l, o.optInt("bars", 8), f) { p -> val t = System.currentTimeMillis(); if (t - last > 300) { last = t; emit("mixdown", JSONObject().put("p", p)) } }; val u = Replay.keep(c, f, o.optString("name", "Party")); emit("mixdown", JSONObject().put("uri", u.toString()).put("ms", ms)); h.post { scan() } } catch (e: Throwable) { android.util.Log.w("Dante", "mix", e); emit("mixdown", JSONObject().put("why", if (Replay.stop) "stopped" else if (cacheDir.usableSpace < 200_000_000) "space" else "failed")) } finally { f.delete() } }; "" }
                "unmix" -> { Replay.stop = true; "" }
                "sharesound" -> { ui { val u = Uri.parse(v.toString()); startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri("", u) }, null)) }; "" }
                "capsules" -> { io.execute { Capsule.put(c, v as JSONArray) }; "" }
                "pickdate" -> { ui { val k = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DATE, 30) }; android.app.DatePickerDialog(c, { _, y, m, d -> emit("date", JSONObject().put("t", java.util.Calendar.getInstance().apply { clear(); set(y, m, d, 9, 0) }.timeInMillis)) }, k.get(java.util.Calendar.YEAR), k.get(java.util.Calendar.MONTH), k.get(java.util.Calendar.DATE)).apply { datePicker.minDate = System.currentTimeMillis() + 86_400_000 }.show() }; "" }
                "drawn" -> { io.execute { val ok = runCatching { File(cacheDir, "newcover${o!!.optString("id")}.jpg").writeBytes(android.util.Base64.decode(o.getString("b64"), android.util.Base64.DEFAULT)) }.isSuccess; emit("drawn", JSONObject().put("ok", ok)) }; "" }
                "order" -> { ui { Engine.order(o!!.getJSONArray("q"), o.getInt("i"), o.optBoolean("shuf")) }; "" }
                "jump" -> { ui { Engine.jump(n.toInt()) }; "" }
                "toggle" -> { ui { if (v == true) Engine.play() else Engine.pause() }; "" }
                "seek" -> { ui { Engine.seek(n) }; "" }
                "repeat" -> { ui { Engine.repeat(n.toInt()) }; "" }
                "timer" -> { ui { Engine.timer(n.toInt()) }; "" }
                "cfg" -> { ui { Engine.setCfg(o!!) }; "" }
                "tint" -> { val t = v as JSONArray; prefs.edit().putInt("c1", Color.parseColor(t.getString(0))).putInt("c2", Color.parseColor(t.getString(1))).putBoolean("grey", t.optBoolean(2)).apply(); Widgets.update(c); "" }
                "wave" -> { Heat.wave(c, n) { emit("wave", it) }; "" }
                "fine" -> { Heat.fine(c, n) { emit("fine", it) }; "" }
                "lyrics" -> { io.execute { val id = o!!.getLong("id"); val k = o.optString("k"); val own = Words.own(c, k); val r = JSONObject().put("id", id.toString()); if (own != null) r.put("text", own.getString("t")).put("src", "dante").put("by", own.optString("by")) else { val (t, s) = Library.lyrics(c, id); r.put("text", t).put("src", s) }; emit("lyrics", r) }; "" }
                "setlyrics" -> { io.execute { Words.keep(c, o!!.getString("k"), o.getString("text"), o.optString("by")) }; "" }
                "lyfile" -> { ui { val id = o!!.getLong("id"); val k = o.getString("k"); mayWrite(listOf(id)) { yes -> io.execute { val why = if (yes) Words.intoFile(c, id, k) else "Not allowed"; emit("lyfiled", JSONObject().put("id", id.toString()).put("why", why ?: "")) } } }; "" }
                "look" -> { Online.look(c, o!!) { emit("looked", it) }; "" }
                "find1" -> { Online.find(c, o!!) { emit("found", it) }; "" }
                "askwrite" -> { ui { if (Build.VERSION.SDK_INT < 30 && ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED && asked == null) { asked = { emit("dev", dev()) }; askStore.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } }; "" }
                "shareimg" -> { io.execute { emit("shared", JSONObject().put("t", runCatching { shareImage(o!!) }.getOrElse { android.util.Log.w("Dante", "share", it); "The picture could not be shared" })) }; "" }
                "unlook" -> { Online.stop(); "" }
                "complete" -> { Online.put(c, o!!) { emit("completed", it) }; "" }
                "open" -> { ui { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(v.toString()))) }; "" }
                "alllyrics" -> Words.all(c).toString()
                "putlyrics" -> { io.execute { o!!.keys().forEach { k -> val x = o.getJSONArray(k); Words.keep(c, k, x.getString(0), x.optString(1)) } }; "" }
                "clip" -> { val x = getSystemService(android.content.ClipboardManager::class.java).primaryClip; JSONObject().put("t", if (x != null && x.itemCount > 0) x.getItemAt(0).coerceToText(c).toString() else "").toString() }
                "copy" -> { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Dante", v.toString())); "" }
                "find" -> { ui { val q = v.toString(); try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))) } catch (e: Exception) { runCatching { startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q)) }.onFailure { emit("say", JSONObject().put("t", "No browser was found on this phone")) } } }; "" }
                "loop" -> { ui { Engine.loop(o!!.getLong("a"), o.getLong("b"), o.optInt("s", 100)) }; "" }
                "shelf" -> { Shelf.put(c, v.toString()); "" }
                "index" -> { Index.start(c, o!!.getJSONArray("l")) { emit("index", it) }; "" }
                "face" -> { Online.face(c, o!!) { emit("face", it) }; "" }
                "faces" -> { if (v == "clear") Online.forgetFaces(c); Online.faceList(c).toString() }
                "prove" -> { ui { if (!getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure) emit("proof", JSONObject().put("none", true)) else { proof = { ok -> emit("proof", JSONObject().put("ok", ok)) }; asking = false; prove() } }; "" }
                "guard" -> { ui { guard() }; "" }
                "lean" -> { ui { lean() }; "" }
                "stand" -> { ui { stand() }; "" }
                "icon" -> { prefs.edit().putInt("icon", n.toInt().coerceIn(0, 5)).apply(); "" }
                "delete" -> { ui { val l = v as JSONArray; delete((0 until l.length()).map { l.getLong(it) }) }; "" }
                "paired" -> { ui { if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) askCar.launch(Manifest.permission.BLUETOOTH_CONNECT) else emit("paired", paired()) }; "" }
                "mail" -> { ui { mail(o!!) }; "" }
                "trouble" -> { if (v is String && v.isNotEmpty()) Store.trouble(c, v); JSONObject().put("t", Store.read(c, "trouble.txt") ?: "").toString() }
                "buzz" -> { Engine.buzz(n); "" }
                "awake" -> { ui { if (v == true) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }; "" }
                "floor" -> { val to = Color.parseColor(v as String); ui { val from = (frame.background as? android.graphics.drawable.ColorDrawable)?.color ?: to; android.animation.ValueAnimator.ofArgb(from, to).apply { duration = 300; addUpdateListener { frame.setBackgroundColor(it.animatedValue as Int) } }.start(); web.setBackgroundColor(to) }; "" }
                "bars" -> { ui { WindowCompat.getInsetsController(window, web).apply { isAppearanceLightStatusBars = v == true; isAppearanceLightNavigationBars = v == true } }; "" }
                "plays" -> { Store.write(c, "plays.json", o.toString()); "" }
                "rebuild" -> { Heat.clear(c); File(cacheDir, "art").deleteRecursively(); "" }
                "cache" -> { if (v == "clear") File(cacheDir, "art").deleteRecursively(); JSONObject().put("mb", Library.cacheMb(c)).toString() }
                "save" -> JSONObject().put("ok", save(o!!.getString("name"), o.getString("text"))).toString()
                "file" -> { ui { if (v == "folder") openTree.launch(null) else if (v == "picture") openPic.launch(arrayOf("image/*")) else openDoc.launch(arrayOf("*/*")) }; "" }
                "pin" -> { val w = AppWidgetManager.getInstance(c); (w.isRequestPinAppWidgetSupported && w.requestPinAppWidget(ComponentName(c, Widgets.kinds[v]!!), null, null)).toString() }
                "log" -> Store.read(c, "log.txt")?.let { JSONObject().put("l", it).toString() } ?: ""
                "setlog" -> { Store.write(c, "log.txt", o!!.getString("l")); "" }
                "names" -> { ui { Engine.names(v as JSONArray) }; "" }
                "tags" -> { io.execute { emit("tags", Tags.read(c, n).put("id", n.toString())) }; "" }
                "edit" -> { ui { edit(o!!) }; "" }
                "share" -> { ui { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, o!!.optString("title")).putExtra(Intent.EXTRA_TEXT, o.getString("text")), null)) }; "" }
                "phone" -> JSONObject().put("model", Build.MANUFACTURER + " " + Build.MODEL).put("android", Build.VERSION.RELEASE).put("web", WebView.getCurrentWebViewPackage()?.versionName ?: "").toString()
                "widgetshots" -> { ui { Widgets.preview(c, filesDir) }; "" }
                "tile" -> { if (Build.VERSION.SDK_INT >= 33) { ui { getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(c, ShuffleTile::class.java), getString(R.string.tile), Icon.createWithResource(c, R.drawable.ic_mono), mainExecutor) {} }; "true" } else "false" }
                "settings" -> { ui { val pkg = Uri.parse("package:$packageName"); val i = when (v) { "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS); "over" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg); "sounds" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg); "spen" -> Intent().setClassName("com.samsung.android.service.aircommand", "com.samsung.android.service.aircommand.remotespen.ui.settings.RemoteSpenMainSettingActivity").takeIf { it.resolveActivity(packageManager) != null } ?: Intent(Settings.ACTION_SETTINGS); "security" -> Intent(Settings.ACTION_SECURITY_SETTINGS); "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS); "notes" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName); else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg) }; runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) } }; "" }
                else -> ""
            } }.getOrElse { android.util.Log.e("Dante", "bridge $m", it); "" }
        }
        private fun ui(f: () -> Unit) { h.post { runCatching(f).onFailure { android.util.Log.e("Dante", "ui", it) } } }
    }

    private fun save(name: String, text: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val t = MediaStore.Files.getContentUri("external"); val old = contentResolver.query(t, arrayOf("_id"), "_display_name=? and relative_path=?", arrayOf(name, "Documents/Dante/"), null)?.use { if (it.moveToFirst()) ContentUris.withAppendedId(t, it.getLong(0)) else null }
            val u = old ?: contentResolver.insert(t, ContentValues().apply { put("_display_name", name); put("mime_type", "application/octet-stream"); put("relative_path", "Documents/Dante/") })!!
            contentResolver.openOutputStream(u, "wt")!!.use { it.write(text.toByteArray()) }
        } else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Dante").apply { mkdirs() }.resolve(name).writeText(text)
        true
    }.getOrDefault(false)

    companion object { const val HOST = "dante.localhost" }
}
