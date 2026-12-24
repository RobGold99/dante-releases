package studio.gezat.dante

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.sqrt

/** The player itself. Lives as long as the app process, whether or not the screen is open. Main thread only. */
@SuppressLint("StaticFieldLeak")
@OptIn(UnstableApi::class)
object Engine {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var c: Context
    lateinit var player: ExoPlayer; private set
    /** what the notification, headset and widgets control: adds fades and Dante's own "previous" rule */
    lateinit var front: Player; private set
    private lateinit var tail: ExoPlayer
    private val dsp = Dsp(); private val dspTail = Dsp(); private val blend = Blend()
    var sink: ((String, String) -> Unit)? = null
    var cfg = JSONObject(); private set
    @Volatile var last = "{}"; private set
    private var ready = false; private var stopping = false
    private var ctl: ListenableFuture<MediaController>? = null
    private var shuf = false; private var qDirty = true
    private var gain = 1f; private var fade = 1f; private var xf = 1f; private var night = 1f
    private var xAt = 0L; private var xLen = 0L; private var tailSet = false
    private var timerEnd = 0L; private var noisyAt = 0L; var party = false; private set; private var taste: ExoPlayer? = null; private var tasteEnd: Runnable? = null; private var tasting = false; private var before = false; private var heard = 0L; private var counted = false; private var tickAt = 0L; private var saveAt = 0L
    private var route = "speaker"; private var routeName = "Phone speaker"; private var speech = false

    fun opt(n: String, d: Any): Any { val v = cfg.opt(n); return if (v == null || v == JSONObject.NULL) d else v }
    fun yes(n: String, d: Int) = opt(n, d).toString().let { it == "1" || it == "true" }
    fun num(n: String, d: Int) = opt(n, d).toString().toDoubleOrNull()?.toInt() ?: d

    private fun build(d: Dsp, focus: Boolean): ExoPlayer {
        val rf = object : DefaultRenderersFactory(c) { override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink = if (focus) blend.Sink(DefaultAudioSink.Builder(context).setAudioProcessorChain(blend.Chain(d)).build()) else DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(d)).build() }
        return ExoPlayer.Builder(c, rf).setAudioAttributes(attrs(false), focus).setHandleAudioBecomingNoisy(focus).setWakeMode(C.WAKE_MODE_LOCAL).setMaxSeekToPreviousPositionMs(3000).setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).build()
    }
    private fun attrs(speech: Boolean) = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (speech) C.AUDIO_CONTENT_TYPE_SPEECH else C.AUDIO_CONTENT_TYPE_MUSIC).build()

    fun ensure(ctx: Context) {
        if (ready) return; ready = true; c = ctx.applicationContext
        cfg = Store.obj(c, "cfg.json"); player = build(dsp, true); tail = build(dspTail, false); player.repeatMode = Player.REPEAT_MODE_ALL
        front = object : ForwardingPlayer(player) {
            override fun play() = this@Engine.play()
            override fun pause() = this@Engine.pause()
            override fun setPlayWhenReady(p: Boolean) = if (p) play() else pause()
            override fun seekToPrevious() { if (opt("Previous button", "") == "Always goes to the previous song") seekToPreviousMediaItem() else super.seekToPrevious() }
        }
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(a: Player.PositionInfo, b: Player.PositionInfo, why: Int) { if (why == Player.DISCONTINUITY_REASON_SEEK || why == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) drop1() }
            override fun onEvents(p: Player, e: Player.Events) { if (e.containsAny(Player.EVENT_TIMELINE_CHANGED)) qDirty = true; push() }
            override fun onMediaItemTransition(m: MediaItem?, reason: Int) { note(); if (loopA >= 0 && m?.mediaId != loopId) loop(-1, -1, 100); heardId = m?.mediaId; heard = 0; counted = false; gain = 1f; vol(); levels(); resume(m); Widgets.update(c); h.post { if (!pushing) push(); settle() } }
            override fun onTracksChanged(t: Tracks) { replayGain(t) }
            override fun onIsPlayingChanged(on: Boolean) { h.removeCallbacks(tick); tickAt = now(); if (on) { heardId = player.currentMediaItem?.mediaId; h.post(tick) } else { note(); save() }; Widgets.update(c); shake() }
            override fun onPlayWhenReadyChanged(p: Boolean, reason: Int) {
                if (!p && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) noisyAt = now()
                if (!p && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) { player.pauseAtEndOfMediaItems = false; timerEnd = 0; night = 1f; vol(); if (player.hasNextMediaItem()) player.seekToNextMediaItem() }
                if (p) night = 1f
            }
            override fun onPlaybackSuppressionReasonChanged(r: Int) { if (r == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS && !yes("Resume after calls", 1)) player.pause() }
            override fun onPlayerError(e: PlaybackException) { say("Can’t play this file"); Store.trouble(c, "player ${e.errorCodeName} ${e.cause?.javaClass?.simpleName ?: ""}"); if (player.hasNextMediaItem() && player.mediaItemCount > 1 && errs++ < 5) { player.seekToNextMediaItem(); player.prepare() } }
            override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_READY) errs = 0 }
        })
        (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(a: Array<out AudioDeviceInfo>) { val o = route; findRoute(); if (o == "speaker" && route != "speaker" && noisyAt > 0 && now() - noisyAt < 600_000 && yes("Resume when they reconnect", 0)) play(); if (route != "speaker") noisyAt = 0 }
            override fun onAudioDevicesRemoved(a: Array<out AudioDeviceInfo>) = findRoute()
        }, h)
        ContextCompat.registerReceiver(c, dark, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply { addAction(android.content.Intent.ACTION_SCREEN_ON) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        findRoute(); apply(); if (yes("Remember the queue", 1)) restore(); push()
    }
    private var errs = 0
    private fun now() = System.currentTimeMillis()
    private fun say(t: String) { sink?.invoke("say", JSONObject().put("t", t).toString()) }

    /** binds the media service so Android keeps music alive and shows the notification */
    fun wake() { if (ctl == null) ctl = MediaController.Builder(c, SessionToken(c, ComponentName(c, PlaybackService::class.java))).buildAsync().also { f -> f.addListener({ if (runCatching { f.get() }.isFailure) ctl = null }, ContextCompat.getMainExecutor(c)) } }

    private fun clip(a: JSONArray): MediaItem.ClippingConfiguration { val s = a.optLong(7); val e = a.optLong(8); return if (s <= 0 && e <= 0) MediaItem.ClippingConfiguration.UNSET else MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.coerceAtLeast(0)).setEndPositionMs(if (e > s) e else C.TIME_END_OF_SOURCE).setAllowUnseekableMedia(true).build() }
    fun item(a: JSONArray, as1: MediaItem.ClippingConfiguration = clip(a)): MediaItem { val id = a.getLong(0); return MediaItem.Builder().setMediaId(id.toString()).setUri(Library.uri(id)).setTag(a).setClippingConfiguration(as1).setMediaMetadata(MediaMetadata.Builder().setTitle(a.optString(1)).setArtist(a.optString(2)).setAlbumTitle(a.optString(3)).setArtworkUri(Uri.parse("dante://art/$id?v=" + a.optInt(6))).setIsPlayable(true).build()).build() }
    private fun tag(m: MediaItem?) = m?.localConfiguration?.tag as? JSONArray
    /* a song may start later than its file does. Everything outside the player counts from the start of the file */
    private fun off(m: MediaItem? = player.currentMediaItem) = m?.clippingConfiguration?.startPositionMs ?: 0L
    private fun full() = tag(player.currentMediaItem)?.optLong(5)?.takeIf { it > 0 } ?: (player.duration.coerceAtLeast(0) + off())
    private fun spot(ms: Long) = (ms - off()).coerceIn(0, (player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
    /* a new start or end waits until the song is not the one playing, so the music never breaks for it */
    private fun settle() { val at = player.currentMediaItemIndex; for (i in 0 until player.mediaItemCount) if (i != at) { val m = player.getMediaItemAt(i); val a = tag(m) ?: continue; val c1 = clip(a); if (c1 != m.clippingConfiguration) player.replaceMediaItem(i, item(a, c1)) } }
    /* louder or quieter for one song: the sound of this one and of the next is handed over before it is needed */
    private fun louder(m: MediaItem?) = if (blend.dj) 1f else 10f.pow((tag(m)?.optInt(9) ?: 0) / 200f)
    private fun levels() { val i = player.nextMediaItemIndex; val a = louder(player.currentMediaItem); val b = if (i == C.INDEX_UNSET || player.repeatMode == Player.REPEAT_MODE_ONE) a else louder(player.getMediaItemAt(i)); dsp.levels(a, b) }
    private fun items(q: JSONArray) = (0 until q.length()).map { item(q.getJSONArray(it)) }

    fun start(q: JSONArray, i: Int, s: Boolean, set: Boolean = false, from: Long = -1) { untaste(false); party = set; dj(); wake(); stopping = false; rampId++; calmTail(); shuf = s; player.pauseAtEndOfMediaItems = false; val l = items(q); player.setMediaItems(l, i, if (from >= 0) (from - off(l.getOrNull(i))).coerceAtLeast(0) else C.TIME_UNSET); levels(); player.prepare(); fade = 1f; vol(); player.play(); qDirty = true; push() }
    fun order(q: JSONArray, i: Int, s: Boolean) {
        shuf = s; val l = items(q); val at = player.currentMediaItemIndex
        if (l.isEmpty()) return player.clearMediaItems()
        if (i in l.indices && player.currentMediaItem?.mediaId == l[i].mediaId) { if (at + 1 < player.mediaItemCount) player.removeMediaItems(at + 1, player.mediaItemCount); if (at > 0) player.removeMediaItems(0, at); if (i > 0) player.addMediaItems(0, l.subList(0, i)); if (i + 1 < l.size) player.addMediaItems(l.subList(i + 1, l.size)) }
        else { player.setMediaItems(l, i.coerceIn(l.indices), 0); player.prepare() }
        levels(); qDirty = true; push()
    }
    fun jump(i: Int) { if (i !in 0 until player.mediaItemCount) return; untaste(false); wake(); stopping = false; rampId++; calmTail(); player.seekTo(i, C.TIME_UNSET); if (player.playbackState == Player.STATE_IDLE) player.prepare(); fade = 1f; vol(); player.play() }
    fun seek(ms: Long) { calmTail(); player.seekTo(spot(ms)) }
    private fun drop1() { blend.deck.plan = null; Dj.ready?.set = false }
    fun repeat(r: Int) { player.repeatMode = intArrayOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE)[r]; levels(); save() }
    fun play() { if (player.mediaItemCount == 0) return; untaste(false); Scratch.off(); stopping = false; wake(); if (player.playbackState == Player.STATE_IDLE) player.prepare(); if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0); if (yes("Fade on play and pause", 1) && !player.isPlaying) { fade = 0f; vol(); player.play(); ramp(1f, 220) {} } else { fade = 1f; vol(); player.play() } }
    fun pause() { calmTail(); if (yes("Fade on play and pause", 1) && player.isPlaying) { stopping = true; push(); ramp(0f, 200) { player.pause(); stopping = false; fade = 1f; vol() } } else player.pause() }
    private var rampId = 0
    private fun ramp(to: Float, ms: Long, done: () -> Unit) { val me = ++rampId; val from = fade; val t0 = now(); fun step() { if (me != rampId) return; val k = ((now() - t0) / ms.toFloat()).coerceIn(0f, 1f); fade = from + (to - from) * k; vol(); if (k < 1f) h.postDelayed({ step() }, 16) else done() }; step() }
    private fun vol() { val lim = if (route == "speaker") 1f else (num("Volume limit on headphones", 100) / 100f).pow(2); val v = (gain * fade * night * lim).coerceIn(0f, 1f); player.volume = v * xf; if (xAt > 0) tail.volume = v * sqrt((1f - xf * xf).coerceAtLeast(0f)) }

    /* once a fifth of a second while music plays */
    private val tick = object : Runnable { override fun run() { val t = now(); val dt = t - tickAt; tickAt = t; if (dt < 3000) { heard += dt; seg += dt; if (seg > 300_000) note() }; beat(t); h.postDelayed(this, if (xAt > 0) 40 else 200) } }
    private fun beat(t: Long) {
        val d = player.duration.takeIf { it > 0 } ?: return; val p = player.currentPosition; val m = player.currentMediaItem
        if (!counted && heard > minOf(30_000, d / 2)) { counted = true; segCount = 1; count(m) }
        val stop = tag(m)?.optLong(8) ?: 0L; if (stop > 0 && m?.clippingConfiguration?.endPositionMs == C.TIME_END_OF_SOURCE && p + off() >= stop && p + off() < stop + 1500 && loopA < 0) { if (player.repeatMode == Player.REPEAT_MODE_ONE) player.seekTo(spot(tag(m)?.optLong(7) ?: 0L)) else if (player.hasNextMediaItem()) player.seekToNextMediaItem() else player.pause(); return }
        if (!dj(d, p)) crossfade(d, p)
        if (timerEnd > 0) {
            val f = num("Fade out over", 20) * 1000L
            if (yes("Finish the last song", 1)) { if (t >= timerEnd) { player.pauseAtEndOfMediaItems = true; if (f > 0) { night = ((d - p) / f.toFloat()).coerceIn(0f, 1f); vol() } } }
            else { if (f > 0) { night = ((timerEnd - t) / f.toFloat()).coerceIn(0f, 1f); vol() }; if (t >= timerEnd) { timerEnd = 0; player.pause(); night = 1f; vol(); push() } }
        }
        if (t - saveAt > 10_000) { saveAt = t; save(); if (d > 1_200_000 && m != null) long.put(m.mediaId, if (d - p < 60_000) 0 else p) }
    }
    /* real crossfade: a second player carries on with the old song while the main one starts the next */
    private fun crossfade(d: Long, p: Long) {
        if (xAt > 0) { val k = ((now() - xAt) / xLen.toFloat()).coerceIn(0f, 1f); xf = sqrt(k); vol(); if (k >= 1f) calmTail(); return }
        val x = minOf(num("Crossfade", 0) * 1000L, d / 3); if (x <= 0 || loopA >= 0 || player.repeatMode == Player.REPEAT_MODE_ONE || player.pauseAtEndOfMediaItems || !player.hasNextMediaItem() || player.mediaItemCount < 2) return
        val cur = player.currentMediaItem; val nx = player.getMediaItemAt(player.nextMediaItemIndex)
        if (yes("Keep albums uncrossed", 1) && tag(cur)?.optString(3).orEmpty().isNotEmpty() && tag(cur)?.optLong(4) == tag(nx)?.optLong(4)) return
        val left = d - p
        if (!tailSet && left < x + 2500 && left > x) { tailSet = true; dspTail.sound = dsp.sound; louder(cur).let { dspTail.levels(it, it) }; tail.setMediaItem(cur!!, d - x); tail.volume = 0f; tail.playbackParameters = player.playbackParameters; tail.prepare() }
        else if (tailSet && left > x + 4000) calmTail()
        if (tailSet && left <= x) { xLen = left.coerceAtLeast(300); xAt = now(); xf = 0f; tail.volume = player.volume; tail.play(); player.volume = 0f; player.seekToNextMediaItem(); android.util.Log.i("Dante", "crossfade $xLen ms, old song ready: ${tail.playbackState == Player.STATE_READY}") }
    }
    fun tap(f: java.io.File?, last: Boolean = false) { if (!BuildConfig.DEBUG) return; val w = dsp.tap; dsp.tap = null; runCatching { w?.close() }; if (last) { dsp.tap = f?.outputStream()?.buffered(1 shl 16); return }; val o = blend.tap; blend.tap = f?.outputStream()?.buffered(1 shl 16); runCatching { o?.close() } }
    /* DJ blend: the next song is laid over the end of this one, beat on beat. Answers whether it takes care of this change of songs */
    private fun bars() = when (opt("Blend length", "Normal")) { "Short" -> 4; "Long" -> 16; else -> 8 }
    fun djOn() = yes("DJ blend", 0) || party
    private fun dj() { val y = djOn(); if (blend.dj != y) { blend.dj = y; if (!y) { blend.deck.plan = null; Dj.forget() }; if (::player.isInitialized) replayGain(player.currentTracks) } }
    private var toldDj = ""
    private fun stop(m: MediaItem) = m.clippingConfiguration.endPositionMs.let { if (it == C.TIME_END_OF_SOURCE) 0L else it }
    private fun ends(m: MediaItem) = if (off(m) > 0 || stop(m) > 0) "[${off(m)}-${stop(m)}]" else ""
    private fun dj(d: Long, p: Long): Boolean {
        if (!blend.dj) return false; if (blend.deck.busy) return true
        val i = player.nextMediaItemIndex; val a = player.currentMediaItem; val sleepy = player.pauseAtEndOfMediaItems || (timerEnd > 0 && yes("Finish the last song", 1) && timerEnd - now() < d - p)
        if (a == null || loopA >= 0 || sleepy || i == C.INDEX_UNSET || player.repeatMode == Player.REPEAT_MODE_ONE || player.mediaItemCount < 2 || d > 1_200_000 || blend.rate <= 0) { if (blend.deck.plan != null) { blend.deck.plan = null; Dj.forget() }; return false }
        val b = player.getMediaItemAt(i); if (!party && yes("Keep albums uncrossed", 1) && tag(a)?.optString(3).orEmpty().isNotEmpty() && tag(a)?.optLong(4) == tag(b)?.optLong(4)) { if (blend.deck.plan != null) { blend.deck.plan = null; Dj.forget() }; return false }
        val k = "${a.mediaId}${ends(a)}>${b.mediaId}${ends(b)}@${player.currentMediaItemIndex}/${blend.rate}/${bars()}"
        if (Dj.key != k) { blend.deck.plan = null; if (d - p > 14_000) { if (d - p < 95_000 || blend.frames() > blend.rate * 8L) Dj.prepare(c, k, Dj.Part(a.mediaId.toLong(), off(a), stop(a)), Dj.Part(b.mediaId.toLong(), off(b), stop(b)), blend.rate, bars()) } else return false }
        val r = Dj.ready; if (r != null && r.key == k) { val at = r.shape.at * 1000 / r.rate; if (p < at - 900 && at - p < 30_000 && p > r.tailAt * 1000 / r.rate + 1500 && blend.deck.plan == null) Dj.aim(blend, r, p * 1000) }
        if (Dj.note != toldDj) { toldDj = Dj.note; android.util.Log.i("Dante", "dj: $toldDj") }
        return r != null && r.key == k && (blend.deck.plan != null || d - p > 15_000)
    }
    private fun calmTail() { if (tailSet || xAt > 0) { tail.stop(); tail.clearMediaItems() }; tailSet = false; xAt = 0; xf = 1f; vol() }

    private fun replayGain(t: Tracks) {
        val mode = opt("Volume levelling (ReplayGain)", "Auto").toString(); if (mode == "Off" || blend.dj) { gain = 1f; return vol() }
        val s = StringBuilder(); for (g in t.groups) if (g.type == C.TRACK_TYPE_AUDIO) for (i in 0 until g.length) g.getTrackFormat(i).metadata?.let { md -> for (j in 0 until md.length()) s.append(md.get(j)).append('\n') }
        fun f(k: String) = Regex("(?i)replaygain_${k}_gain[^\\n]*?([-+]?\\d+(?:\\.\\d+)?)\\s*dB").find(s)?.groupValues?.get(1)?.toFloatOrNull()
        val sameAlbum = mode == "Album" || (mode == "Auto" && !shuf); val db = (if (sameAlbum) f("album") ?: f("track") else f("track") ?: f("album")) ?: num("Pre-amp without tags", 0).toFloat()
        gain = 10f.pow(db / 20f).coerceAtMost(1f); vol()
    }

    private val long by lazy { Store.obj(c, "long.json") }
    private fun resume(m: MediaItem?) { if (m == null || !yes("Resume long tracks", 1)) return; val at = long.optLong(m.mediaId); if (at > 10_000 && player.currentPosition < 3000 && (tag(m)?.optLong(5) ?: 0) > 1_200_000) player.seekTo(at) }
    private fun count(m: MediaItem?) { if (m == null || !yes("Keep listening history", 1) || yes("Private session", 0)) return; val o = Store.obj(c, "plays.json"); val a = o.optJSONArray(m.mediaId); o.put(m.mediaId, JSONArray().put((a?.optInt(0) ?: 0) + 1).put(now())); Store.write(c, "plays.json", o.toString()); sink?.invoke("plays", o.toString()) }

    /* what was heard, when and for how long: one short line each time a song stops or changes */
    private var seg = 0L; private var segCount = 0; private var heardId: String? = null
    private fun note() {
        val id = heardId; val s = seg; val n = segCount; seg = 0; segCount = 0; if (id == null || (s < 5000 && n == 0) || !yes("Keep listening history", 1) || yes("Private session", 0)) return
        val line = "$id,${now() / 1000},${s / 1000},$n"; sink?.invoke("log", JSONObject().put("l", line).toString())
        disk.execute { runCatching { val f = Store.file(c, "log.txt"); if (f.length() > 2_000_000) f.writeText(f.readLines().let { it.drop(it.size / 3) }.joinToString("\n") + "\n"); f.appendText(line + "\n") } }
    }

    /* a song's names changed: Android's controls show the new ones without a break in the music */
    fun names(q: JSONArray) {
        val m = HashMap<String, JSONArray>(); for (i in 0 until q.length()) q.getJSONArray(i).let { m[it.getLong(0).toString()] = it }; val at = player.currentMediaItemIndex; var n = 0
        val near = (at - 2..at + 6).filter { it in 0 until player.mediaItemCount }; for (i in near + (0 until player.mediaItemCount).filter { it !in near }) { val o = player.getMediaItemAt(i); val v = m[o.mediaId] ?: continue; if (tag(o).toString() != v.toString()) { player.replaceMediaItem(i, if (i == at) item(v, o.clippingConfiguration) else item(v)); if (++n > 300) break } }
        if (n > 0) { qDirty = true; levels(); Widgets.update(c); push() }
    }
    /* a song is about to be deleted: out of the queue first */
    fun drop(id: Long) { val k = id.toString(); for (i in player.mediaItemCount - 1 downTo 0) if (player.getMediaItemAt(i).mediaId == k) player.removeMediaItem(i); qDirty = true; push() }
    /* a file is about to be replaced: let go of it, then pick up at the same second */
    private var held = false
    fun hold(id: Long) { val at = player.currentMediaItemIndex; val k = id.toString(); if ((at - 1..at + 1).any { it in 0 until player.mediaItemCount && player.getMediaItemAt(it).mediaId == k } || tailSet || xAt > 0) { calmTail(); held = player.playbackState != Player.STATE_IDLE; if (held) player.stop() } }
    fun unhold() { if (held) { player.prepare(); held = false }; push() }

    /* a taste of a song, for games, rankings and ringtones: heard on its own, with the queue waiting where it was. Nothing of it counts as listening */
    fun taste(id: Long, from: Long, ms: Long, soft: Boolean, again: Boolean) {
        val t = taste ?: build(Dsp(), false).also { taste = it }; if (!tasting) { tasting = true; before = player.isPlaying || (player.playWhenReady && !stopping); if (before) { rampId++; player.pause() } }; tasteEnd?.let { h.removeCallbacks(it) }
        t.setMediaItem(MediaItem.Builder().setUri(Library.uri(id)).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(from + ms).build()).build()); t.repeatMode = if (again) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF; val top = if (route == "speaker") 1f else (num("Volume limit on headphones", 100) / 100f).pow(2); t.volume = if (soft) 0f else top; t.prepare(); t.play()
        val r = object : Runnable { override fun run() { if (!tasting) return; val p = t.currentPosition; if (soft) t.volume = top * minOf(p / 250f, (ms - p) / 350f, 1f).coerceIn(0f, 1f); if (t.playbackState == Player.STATE_ENDED || t.playerError != null) { tasteEnd = null; sink?.invoke("tasted", JSONObject().put("id", id.toString()).put("bad", t.playerError != null).toString()); return }; h.postDelayed(this, 30) } }; tasteEnd = r; h.postDelayed(r, 30)
    }
    fun tastePos() = if (tasting) taste?.currentPosition ?: 0L else -1L
    /** quiet: only the taste stops. Otherwise the music goes on if it was playing before */
    fun untaste(back: Boolean) { if (!tasting) return; tasteEnd?.let { h.removeCallbacks(it) }; tasteEnd = null; taste?.let { it.stop(); it.clearMediaItems() }; if (back) { tasting = false; if (before) play() } else { tasting = false }; before = false }
    fun hushTaste() { tasteEnd?.let { h.removeCallbacks(it) }; tasteEnd = null; taste?.pause() }

    /* the record has the needle: the player waits, silent, and later picks up exactly there */
    private var wasOn = false; private var lifted = false
    fun quiet(y: Boolean) { if (y == lifted) return; lifted = y; if (y) { wasOn = player.isPlaying || (player.playWhenReady && !stopping); rampId++; stopping = false; fade = 1f; calmTail(); blend.deck.plan = null; Dj.ready?.set = false; player.playWhenReady = false }; push() }
    fun resumeAt(ms: Long, sounding: () -> Unit) { val to = spot(ms).coerceAtMost((player.duration - 500).coerceAtLeast(0)); player.seekTo(to); vol(); player.play(); val t0 = now(); fun look() { if (player.isPlaying && player.currentPosition > to + 20 || now() - t0 > 1500) sounding() else h.postDelayed({ look() }, 8) }; look() }
    fun landed(ms: Long, go: Boolean) { player.seekTo(spot(ms).coerceAtMost((player.duration - 500).coerceAtLeast(0))); if (go) player.play() else player.pause(); push() }
    fun loud(): Float { val lim = if (route == "speaker") 1f else (num("Volume limit on headphones", 100) / 100f).pow(2); return (gain * lim).coerceIn(0f, 1f) }

    /* practise: one part of a song, round and round, at its own speed */
    private var loopM: androidx.media3.exoplayer.PlayerMessage? = null; private var loopA = -1L; private var loopB = -1L; private var loopS = 100; private var loopId = ""
    fun loop(a0: Long, b0: Long, speed: Int) {
        val a = if (a0 < 0) a0 else spot(a0); val b = if (a0 < 0) b0 else spot(b0)
        loopM?.cancel(); loopM = null; val was = loopA >= 0; val d = player.duration; if (a < 0 || b <= a || player.mediaItemCount == 0) { loopA = -1; if (was) { apply(); push() }; return }
        calmTail(); loopA = a; loopB = if (d > 0) minOf(b, d - 150) else b; loopS = speed; loopId = player.currentMediaItem?.mediaId ?: ""
        loopM = player.createMessage { _, _ -> if (loopA >= 0) player.seekTo(loopA) }.setPosition(player.currentMediaItemIndex, loopB).setDeleteAfterDelivery(false).setLooper(Looper.getMainLooper()).send()
        if (player.currentPosition !in a..loopB) player.seekTo(a); apply(); push()
    }

    /** the ✕ in the notification: music, notification and app all go; the song and its place stay for next time */
    fun quit() {
        rampId++; stopping = false; fade = 1f; night = 1f; timerEnd = 0; loop(-1, -1, 100); calmTail(); player.pause(); note(); save(); vol(); player.stop(); ctl?.let { MediaController.releaseFuture(it) }; ctl = null; PlaybackService.live?.end()
        runCatching { (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).appTasks.forEach { it.finishAndRemoveTask() } }; Widgets.update(c); push()
    }
    fun later(f: () -> Unit) { h.post(f) }
    fun on() = ready && !stopping && player.playWhenReady && player.mediaItemCount > 0
    fun pos() = if (ready) player.currentPosition + off() else 0L
    fun len() = if (!ready) 0L else full()

    /* the screen went dark while music plays: put Dante's own controls on top of the lock screen, ready for when it lights up */
    private val dark = object : android.content.BroadcastReceiver() { override fun onReceive(x: Context, i: android.content.Intent) { if (i.action == android.content.Intent.ACTION_SCREEN_ON && (ShowActivity.locking || !(c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked)) return; if (on() && yes("Lock screen player", 0) && ShowActivity.may(c) && !ShowActivity.standing) runCatching { c.startActivity(android.content.Intent(c, LockActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION or android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION)) }.onFailure { android.util.Log.w("Dante", "lock screen", it) } } }

    fun timer(min: Int) { timerEnd = if (min > 0) now() + min * 60_000L else 0; player.pauseAtEndOfMediaItems = false; night = 1f; vol(); shake(); push() }

    private fun findRoute() {
        val l = (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_OUTPUTS); fun f(vararg t: Int) = l.firstOrNull { it.type in t }
        val b = f(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26, 27, 23); val u = f(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE); val w = f(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        val n = when { b != null -> "bt" to b.productName.toString().ifBlank { "Bluetooth" }; u != null -> "usb" to "USB audio"; w != null -> "wired" to "Wired headphones"; else -> "speaker" to "Phone speaker" }
        if (n.first != route || n.second != routeName) { route = n.first; routeName = n.second; if (::front.isInitialized) { apply(); push() } }
    }

    fun setCfg(o: JSONObject) { cfg = o; Store.write(c, "cfg.json", o.toString()); apply(); Widgets.update(c); PlaybackService.live?.buttons() }
    private fun apply() {
        dj()
        val e = cfg.optJSONObject("eqs")?.optJSONObject(route); val b = e?.optJSONArray("b"); val f = e?.optJSONArray("fx"); fun fx(i: Int) = f?.optDouble(i, 0.0)?.toFloat() ?: 0f
        dsp.sound = Sound(e?.optBoolean("on") ?: false, List(10) { b?.optDouble(it, 0.0)?.toFloat() ?: 0f }, fx(0), fx(1), fx(2), fx(3), yes("Limiter", 1), yes("Mono audio", 0), yes("Dither", 1))
        val hp = if (route == "speaker") null else cfg.optJSONObject("Headphone correction")?.optJSONArray("v")?.takeIf { it.length() == 11 }; if (hp != null) dsp.sound = dsp.sound.copy(phones = List(11) { hp.optDouble(it) / 10 }); val s = (if (loopA >= 0) loopS else num("Playback speed", 100)) / 100f; val pp = PlaybackParameters(s, if (yes("Keep pitch when speed changes", 1)) 1f else s); if (player.playbackParameters != pp) player.playbackParameters = pp
        player.skipSilenceEnabled = yes("Skip silence", 0); player.setHandleAudioBecomingNoisy(yes("Pause when headphones unplug", 1))
        val sp = !yes("Lower volume for notifications", 1); if (sp != speech) { speech = sp; player.setAudioAttributes(attrs(sp), true) }
        replayGain(player.currentTracks); levels(); shake()
    }

    /* shaking the phone: more sleep-timer time, or the next song */
    private var sensing = false; private var hit = 0L; private var done = 0L
    private val ears = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) { val g = sqrt(e.values[0].pow(2) + e.values[1].pow(2) + e.values[2].pow(2)) / 9.81f; if (g < 2.5f) return; val t = now(); if (t - done < 1500) return; if (t - hit in 80..600) { done = t; buzz(40); if (timerEnd > 0 && yes("Shake to add 10 minutes", 1)) { timerEnd += 600_000; push() } else if (yes("Shake to skip", 0) && player.hasNextMediaItem()) player.seekToNextMediaItem() }; hit = t }
    }
    private fun shake() { val sm = c.getSystemService(Context.SENSOR_SERVICE) as SensorManager; val want = player.isPlaying && (yes("Shake to skip", 0) || (timerEnd > 0 && yes("Shake to add 10 minutes", 1))); if (want == sensing) return; sensing = want; if (want) sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(ears, it, SensorManager.SENSOR_DELAY_UI) } else sm.unregisterListener(ears) }
    @Suppress("DEPRECATION") fun buzz(ms: Long) { runCatching { (c.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(ms.coerceIn(4, 60), if (ms < 12) 70 else 130)) } }

    /* tell the screens, once per frame at most */
    private var pushing = false
    fun push() { if (pushing) return; pushing = true; h.post { pushing = false; val q = qDirty; qDirty = false; val o = state(); if (q) save(); last = o.toString(); if (!q) o.remove("q"); sink?.invoke("state", o.toString()) } }
    private fun state(): JSONObject {
        val q = JSONArray(); for (i in 0 until player.mediaItemCount) q.put(player.getMediaItemAt(i).mediaId)
        return JSONObject().put("id", player.currentMediaItem?.mediaId ?: "").put("i", if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex).put("playing", !lifted && !stopping && player.playWhenReady && player.playbackState != Player.STATE_ENDED && (held || player.playbackState != Player.STATE_IDLE)).put("moving", player.isPlaying).put("pos", player.currentPosition + off()).put("dur", full()).put("from", off()).put("till", player.currentMediaItem?.let { stop(it) } ?: 0L)
            .put("shuf", shuf).put("rep", when (player.repeatMode) { Player.REPEAT_MODE_ALL -> 1; Player.REPEAT_MODE_ONE -> 2; else -> 0 }).put("q", q).put("party", party).put("dj", if (!blend.dj) JSONObject.NULL else if (blend.deck.busy) "now" else if (blend.deck.plan != null) "set" else "").put("route", route).put("routeName", routeName).put("timer", timerEnd).put("speed", player.playbackParameters.speed.toDouble()).put("loop", if (loopA >= 0) JSONArray().put(loopA + off()).put(loopB + off()).put(loopS) else JSONObject.NULL)
    }
    private fun save() { if (player.mediaItemCount == 0) return; val q = JSONArray(); for (i in 0 until player.mediaItemCount) tag(player.getMediaItemAt(i))?.let { q.put(it) }; val s = JSONObject().put("q", q).put("i", player.currentMediaItemIndex).put("pos", player.currentPosition + off()).put("shuf", shuf).put("rep", player.repeatMode).toString(); disk.execute { Store.write(c, "queue.json", s) }; val l = long.toString(); disk.execute { Store.write(c, "long.json", l) } }
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun restore() { runCatching { val o = Store.obj(c, "queue.json"); val q = o.optJSONArray("q") ?: return; if (q.length() == 0) return; shuf = o.optBoolean("shuf"); player.repeatMode = o.optInt("rep", Player.REPEAT_MODE_ALL); val l = items(q); val i = o.optInt("i").coerceIn(0, q.length() - 1); player.setMediaItems(l, i, (o.optLong("pos") - off(l[i])).coerceAtLeast(0)); levels(); if (Perm.audio(c)) player.prepare() } }

    /** Quick Settings tile: everything, shuffled */
    fun everything() { Thread { val all = Library.scan(c); val min = num("Ignore clips shorter than", 30) * 1000L; val l = (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optLong("d") >= min }.shuffled().take(1500); h.post { if (l.isNotEmpty()) start(JSONArray().apply { l.forEach { put(JSONArray().put(it.optLong("id")).put(it.optString("t")).put(it.optString("a")).put(it.optString("al")).put(it.optLong("ai")).put(it.optLong("d"))) } }, 0, true) } }.start() }
    fun title() = tag(player.currentMediaItem)
    /* wired buttons and simple headsets: one, two or three presses */
    private var presses = 0; private val act = Runnable { val n = presses; presses = 0; when (opt(arrayOf("One press", "Two presses", "Three presses")[(n - 1).coerceIn(0, 2)], arrayOf("Play or pause", "Next song", "Previous song")[(n - 1).coerceIn(0, 2)]).toString()) {
        "Play or pause" -> if (player.playWhenReady) pause() else play(); "Next song" -> { front.seekToNext(); play() }; "Previous song" -> { front.seekToPrevious(); play() }; "Skip ahead 10 seconds" -> player.seekForward(); "Skip back 10 seconds" -> player.seekBack() } }
    fun press() { h.removeCallbacks(act); presses++; if (presses >= 3) act.run() else h.postDelayed(act, 420) }
    fun swiped() { if (yes("Stop when the app is swiped away", 0)) player.pause(); note(); save() }
}
