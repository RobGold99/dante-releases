package studio.gezat.dante

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * The only part of Dante that goes online, and only while "Use the internet" is on in Settings. It sends a title and artist, or a sound
 * fingerprint, and brings back names, covers and lyrics from MusicBrainz, the Cover Art Archive, LRCLIB, Deezer, iTunes and AcoustID.
 * The screens themselves can never load anything from the internet.
 */
object Online {
    private val pool = Executors.newSingleThreadExecutor { Thread({ android.os.Process.setThreadPriority(6); it.run() }, "online") }
    /* what someone is waiting for never queues behind the library */
    private val hand = Executors.newSingleThreadExecutor { Thread({ android.os.Process.setThreadPriority(1); it.run() }, "find") }
    @Volatile private var run = 0
    private var last = 0L
    @Volatile private var rest = 0L
    private class Off(val why: String) : Exception(why)
    fun stop() { run++ }

    /** "" when a lookup may go ahead */
    private fun gate(c: Context, auto: Boolean): String {
        val how = Engine.opt("Use the internet", "Off").toString(); if (how == "Off" || (auto && !Engine.yes("Complete my songs", 0))) return "off"
        val m = c.getSystemService(ConnectivityManager::class.java); val n = m.getNetworkCapabilities(m.activeNetwork ?: return "offline") ?: return "offline"; if (!n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "offline"
        return if (how == "Wi-Fi" && !n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) "wifi" else ""
    }

    /* one dropped connection is not the end of it */
    private fun get(url: String, body: String? = null): ByteArray? = try { once(url, body) } catch (e: java.io.IOException) { android.util.Log.i("Dante", "online again: $e"); Thread.sleep(900); once(url, body) }
    private fun once(url: String, body: String?): ByteArray? {
        var u = url
        for (hop in 0 until 6) {
            val k = URL(u.replaceFirst("http://", "https://")).openConnection() as HttpURLConnection; k.instanceFollowRedirects = false; k.connectTimeout = 15000; k.readTimeout = 20000; k.setRequestProperty("User-Agent", "Dante/${BuildConfig.VERSION_NAME} ( https://gezat.studio )"); k.setRequestProperty("Accept", if (u.contains("/ws/2/") || u.contains("acoustid")) "application/json" else "*/*")
            try {
                if (body != null) { k.doOutput = true; k.setRequestProperty("Content-Type", "application/x-www-form-urlencoded"); k.outputStream.use { it.write(body.toByteArray()) } }
                val s = k.responseCode; android.util.Log.i("Dante", "online $s ${URL(u).host}${URL(u).path.take(90)} ${k.contentType} ${k.contentLength}")
                when (s) {
                    in 200..299 -> return k.inputStream.use { i -> val o = ByteArrayOutputStream(); val b = ByteArray(16384); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); if (o.size() > 12_000_000) return null }; o.toByteArray() }
                    301, 302, 303, 307, 308 -> { u = URL(URL(u), k.getHeaderField("Location") ?: return null).toString(); continue }
                    404, 400 -> return if (s == 400 && body != null) k.errorStream?.use { it.readBytes() } else null
                    429, 503 -> throw Off("busy"); else -> throw Off("server $s")
                }
            } finally { k.disconnect() }
        }
        return null
    }
    /* MusicBrainz asks for no more than one question a second */
    @Synchronized private fun mb(path: String): JSONObject? { if (System.currentTimeMillis() < rest) throw Off("busy"); val w = last + 1100 - System.currentTimeMillis(); if (w > 0) Thread.sleep(w); val u = "https://musicbrainz.org/ws/2/$path"
        try { return (try { get(u) } catch (e: Off) { Thread.sleep(2500); try { get(u) } catch (e: Off) { rest = System.currentTimeMillis() + 60_000; throw e } })?.let { JSONObject(String(it)) } } finally { last = System.currentTimeMillis() } }
    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun JSONArray?.each(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun credit(o: JSONObject): Pair<String, List<String>> { val l = o.optJSONArray("artist-credit").each(); return l.joinToString("") { it.optString("name") + it.optString("joinphrase") } to l.flatMap { listOf(it.optString("name"), it.optJSONObject("artist")?.optString("name") ?: "") }.filter { it.isNotEmpty() } + l.flatMap { x -> x.optJSONObject("artist")?.optJSONArray("aliases").each().map { it.optString("name") } } + l.joinToString("") { it.optString("name") + it.optString("joinphrase") } }

    /** by name: the recording that is surely this one */
    private fun byName(t: String, a: String, d: Long): Pair<JSONObject, Double>? {
        fun esc(s: String) = Match.plain(s).ifEmpty { s.replace(Regex("[^\\p{L}\\p{N} ]"), " ") }
        val r = mb("recording?fmt=json&limit=25&query=" + q("recording:(${esc(t)}) AND artist:(${esc(a)})")) ?: return null
        return r.optJSONArray("recordings").each().map { it to Match.sure(t, a, d, it.optString("title") + it.optString("disambiguation").let { x -> if (x.isEmpty()) "" else " ($x)" }, credit(it).second, it.optLong("length", 0)) + if ((it.optJSONArray("releases")?.length() ?: 0) > 0) .01 else -.1 }.filter { it.second > .8 }.maxByOrNull { it.second }
    }
    /** Deezer and iTunes know many songs MusicBrainz does not: {t, a, al, y, g, tr, d, pic, near, sure} */
    private fun shops(t: String, a: String, d: Long): List<JSONObject> { var r = emptyList<JSONObject>(); for ((x, y) in ways(t, a)) { r = (r + shop1(t, a, d, x, y)).distinctBy { it.optString("t") + it.optString("a") + it.optString("al") }.sortedByDescending { it.optDouble("sure") * 2 + it.optDouble("near") }; if ((r.firstOrNull()?.optDouble("sure") ?: .0) > .8) break }; return r }
    /** the same question in Amharic letters first, then in the English spellings people use */
    private fun ways(t: String, a: String): List<Pair<String, String>> { val x = Ge.ways(t); val y = Ge.ways(a); return listOf(t to a) + (0 until maxOf(x.size, y.size)).map { (x.getOrNull(it) ?: x.lastOrNull() ?: t) to (y.getOrNull(it) ?: y.lastOrNull() ?: a) }.distinct() }
    private fun shop1(t: String, a: String, d: Long, askT: String, askA: String): List<JSONObject> {
        val o = ArrayList<JSONObject>(); fun add(t2: String, a2: String, al: String, d2: Long, pic: String, y: String, g: String, tr: String, many: Boolean) { if (t2.isEmpty() || a2.isEmpty()) return; val who = listOf(a2); o += JSONObject().put("t", t2).put("a", a2).put("al", al).put("d", d2).put("pic", pic).put("y", y).put("g", g).put("tr", tr).put("near", if (a.isEmpty()) Match.like(t, t2) * .7 else Match.near(t, a, t2, who)).put("sure", if (a.isEmpty()) 0.0 else Match.sure(t, a, d, t2, who, d2) - (if (many || Match.many(al)) .02 else .0) - (if (Match.kind(t2) != Match.kind(t)) .2 else .0)) }
        val say = (Match.plain(askA) + " " + Match.plain(askT)).trim()
        runCatching { get("https://api.deezer.com/search?limit=15&q=" + q(say)) }.getOrNull()?.let { b -> JSONObject(String(b)).optJSONArray("data").each().forEach { x -> val al = x.optJSONObject("album"); add(x.optString("title"), x.optJSONObject("artist")?.optString("name") ?: "", al?.optString("title") ?: "", x.optLong("duration") * 1000, al?.optString("cover_xl") ?: "", "", "", "", false); o.lastOrNull()?.put("dz", x.optLong("id")) } }
        runCatching { get("https://itunes.apple.com/search?media=music&entity=song&limit=15&term=" + q(say)) }.getOrNull()?.let { b -> JSONObject(String(b)).optJSONArray("results").each().forEach { x -> add(x.optString("trackName"), x.optString("artistName"), x.optString("collectionName").removeSuffix(" - Single").removeSuffix(" - EP"), x.optLong("trackTimeMillis"), x.optString("artworkUrl100").replace("100x100bb", "1000x1000bb"), x.optString("releaseDate").take(4), x.optString("primaryGenreName"), x.optInt("trackNumber").let { if (it > 0) "$it" else "" }, x.optString("collectionArtistName").contains("Various", true)) } }
        val r = o.sortedByDescending { it.optDouble("sure") * 2 + it.optDouble("near") }; android.util.Log.i("Dante", "online shops ${o.size}, best ${r.firstOrNull()?.let { "${it.optString("t")} by ${it.optString("a")} near ${it.optDouble("near")} sure ${it.optDouble("sure")}" }}"); return r
    }

    /** LRCLIB, an open library of lyrics, many with the time of every line. Times are only used when the recording has the same length */
    private fun words(t: String, a: String, d: Long): List<JSONObject> {
        var r = emptyList<JSONObject>(); val key = { x: JSONObject -> x.optString("text").filter { c -> c.isLetter() }.take(400) }; val rank = { x: JSONObject -> x.optDouble("sure") * 2 + x.optDouble("near") + if (x.optBoolean("timed")) .5 else .0 }
        fun more(l: List<JSONObject>): Boolean { r = (r + l).sortedByDescending(rank).distinctBy(key).take(12); return (r.firstOrNull()?.optDouble("sure") ?: .0) > .8 }
        for ((x, y) in ways(t, a)) if (more(words1(t, a, d, x, y))) return r
        /* a song kept under a spelling nobody would guess: everything there is by this artist, compared by sound */
        if (a.isNotEmpty() && r.isEmpty()) for (y in (listOf(a) + Ge.ways(a)).distinct().take(3)) if (more(words1(t, a, d, "", y))) return r
        return r
    }
    private fun words1(t: String, a: String, d: Long, askT: String, askA: String): List<JSONObject> {
        fun ask(u: String) = get("https://lrclib.net/api/$u")?.let { JSONArray(String(it)) }.each()
        val say = Match.plain(askT).ifEmpty { askT }; val who1 = Match.plain(askA).ifEmpty { askA }
        var l = if (askA.isNotEmpty() && say.isNotEmpty()) ask("search?track_name=${q(say)}&artist_name=${q(who1)}") else emptyList(); if (l.isEmpty()) l = ask("search?q=" + q("$who1 $say".trim()))
        return l.mapNotNull { x -> val s = x.optString("syncedLyrics").let { if (it == "null") "" else it }; val p = x.optString("plainLyrics").let { if (it == "null") "" else it }; val d2 = (x.optDouble("duration", 0.0) * 1000).toLong(); if (x.optBoolean("instrumental") || (s.isEmpty() && p.isEmpty())) return@mapNotNull null
            val who = listOf(x.optString("artistName")); val same = d > 0 && d2 > 0 && kotlin.math.abs(d - d2) < 2500; val text = if (s.isNotEmpty() && (same || p.isEmpty())) s else p; val timed = text === s && same
            JSONObject().put("t", x.optString("trackName")).put("a", who[0]).put("d", d2).put("text", text).put("timed", timed).put("near", if (a.isEmpty()) Match.like(t, x.optString("trackName")) * .7 else Match.near(t, a, x.optString("trackName"), who)).put("sure", if (a.isEmpty()) 0.0 else Match.sure(t, a, d, x.optString("trackName"), who, d2)) }
            .filter { it.optDouble("near") > .45 }.sortedByDescending { it.optDouble("sure") * 2 + it.optDouble("near") + if (it.optBoolean("timed")) .5 else .0 }.distinctBy { it.optString("text").filter { c -> c.isLetter() }.take(400) }.take(12)
    }

    /** by sound */
    private fun byEar(c: Context, id: Long, d: Long, key: String, gone: () -> Boolean): Pair<JSONObject, Double>? {
        val p = Print(); var enough = false; Heat.Reader(c, id).use { r -> r.every({ gone() || enough }) { l, x, n, rate, at -> if (at < 120_000_000L) p.feed(l, x, n, rate) else enough = true } }; val f = p.text(); if (f.isEmpty() || gone()) return null
        val b = get("https://api.acoustid.org/v2/lookup", "client=${q(key)}&duration=${(d + 500) / 1000}&fingerprint=$f&meta=recordings+sources") ?: return null; val o = JSONObject(String(b)); if (o.optString("status") != "ok") { val e = o.optJSONObject("error"); throw Off(if (e?.optInt("code") == 4) "key" else "server") }
        val best = o.optJSONArray("results").each().filter { it.optDouble("score") > .85 }.maxByOrNull { it.optDouble("score") } ?: return null
        val rec = best.optJSONArray("recordings").each().filter { it.has("title") && (it.optLong("duration") == 0L || kotlin.math.abs(it.optLong("duration") * 1000 - d) < 9000) }.maxByOrNull { it.optInt("sources") } ?: return null
        val full = mb("recording/${rec.getString("id")}?fmt=json&inc=artists+artist-credits+releases+release-groups+media") ?: return null; return full to best.optDouble("score")
    }

    private fun square(raw: ByteArray): ByteArray? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, o); if (o.outWidth < 200 || o.outHeight < 200) return null
        var s = 1; while (minOf(o.outWidth, o.outHeight) / (s * 2) >= 1000) s *= 2; var b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val q = minOf(b.width, b.height); b = Bitmap.createBitmap(b, (b.width - q) / 2, (b.height - q) / 2, q, q); if (q > 1000) b = Bitmap.createScaledBitmap(b, 1000, 1000, true); ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }.getOrNull()

    private fun dir(c: Context) = File(c.cacheDir, "web").apply { mkdirs() }
    fun picture(c: Context, name: String): File? = if (Regex("[0-9]+_[0-9a-z]+\\.jpg").matches(name)) File(dir(c), name).takeIf { it.exists() } else null

    /** album, year, track and genre of one and the same release, pieced together from both shops */
    private fun fromShop(h: JSONObject, x: JSONObject, all: List<JSONObject>) {
        val al = x.optString("al"); for (k in listOf("al", "aa", "y", "tr")) h.remove(k); h.put("al", al); val same = listOf(x) + all.filter { it.optDouble("sure") > .8 && Match.like(al, it.optString("al")) > .85 }
        /* Deezer keeps the year and the place on the album one question away */
        if (same.none { it.optString("y").isNotEmpty() }) x.optLong("dz").takeIf { it > 0 }?.let { id -> runCatching { get("https://api.deezer.com/track/$id")?.let { b -> val t = JSONObject(String(b)); x.put("y", t.optString("release_date").take(4).filter { it.isDigit() }.let { if (it.length == 4 && it != "0000") it else "" }).put("tr", t.optInt("track_position").let { if (it > 0) "$it" else "" }) } } }
        for (k in listOf("y", "tr", "g")) same.map { it.optString(k) }.firstOrNull { it.isNotEmpty() }?.let { h.put(k, it) }
    }

    /** names and pictures for one song. many: gather several covers to choose from */
    private fun song(c: Context, o: JSONObject, now: JSONObject, wantPic: Boolean, many: Boolean, gone: () -> Boolean): JSONObject? {
        val id = o.getLong("id"); val t = o.optString("t"); val a = o.optString("a"); val d = o.optLong("d"); val details = o.optBoolean("details", true); val key = o.optString("key")
        /* for songs without an album Android answers with the folder's name */
        val al = if (now.has("al") && now.optString("al").isEmpty() && !o.optBoolean("mine")) "" else o.optString("al")
        fun lack(k: String) = o.optString(k).isEmpty() && now.optString(k).let { it.isEmpty() || it == "0" }
        var how = "name"; var busy = false; var hit = if (t.isNotEmpty() && a.isNotEmpty()) try { byName(t, a, d) ?: Ge.ways(t).firstOrNull()?.let { x -> byName(x, Ge.ways(a).firstOrNull() ?: a, d) } } catch (e: Off) { busy = true; null } else null; var shop: List<JSONObject>? = null
        if (hit == null && !gone()) { shop = shops(t, a, d) }
        if (hit == null && (shop?.firstOrNull()?.optDouble("sure") ?: .0) < .8 && key.isNotEmpty() && !gone()) { how = "sound"; hit = byEar(c, id, d, key, gone) }
        if (gone()) return null
        val h = JSONObject(); val at = ArrayList<Pair<String, String>>(); var sure = 0.0
        if (hit != null) {
            val rec = hit.first; sure = hit.second; val (name, _) = credit(rec)
            fun rank(x: JSONObject): Double { val g = x.optJSONObject("release-group"); val s = g?.optJSONArray("secondary-types"); return Match.release(al, x.optString("title"), g?.optString("primary-type"), if (s == null) emptyList() else (0 until s.length()).map { s.optString(it) }, x.optString("status"), x.optString("date")) }
            val rels = rec.optJSONArray("releases").each().sortedByDescending { rank(it) }; val rel = rels.firstOrNull(); val g = rel?.optJSONObject("release-group"); h.put("t", rec.optString("title")).put("a", name)
            if (rel != null && (al.isEmpty() || Match.like(al, rel.optString("title")) > .85)) {
                h.put("al", rel.optString("title")); (rel.optJSONArray("artist-credit") ?: rec.optJSONArray("artist-credit"))?.let { h.put("aa", credit(JSONObject().put("artist-credit", it)).first) }; rel.optString("date").take(4).takeIf { it.length == 4 }?.let { h.put("y", it) }
                rel.optJSONArray("media").each().flatMap { m -> (m.optJSONArray("track") ?: m.optJSONArray("tracks")).each() }.firstOrNull()?.let { x -> x.optString("number").toIntOrNull()?.let { h.put("tr", it.toString()) } }
            }
            if (details && lack("g") && g != null) runCatching { mb("release-group/${g.optString("id")}?fmt=json&inc=genres+artists") }.getOrNull()?.let { x -> x.optJSONArray("genres").each().maxByOrNull { it.optInt("count") }?.optString("name")?.takeIf { it.isNotEmpty() }?.let { n -> h.put("g", n.split(' ').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }) } }
            val same = if (al.isEmpty()) rels else rels.filter { Match.like(al, it.optString("title")) > .85 }
            same.distinctBy { it.optJSONObject("release-group")?.optString("id") }.take(3).forEach { at += "https://coverartarchive.org/release-group/${it.optJSONObject("release-group")?.optString("id")}/front-1200" to it.optString("title") }
            /* only a collection, or a release without a year: the shops usually know the album it first came out on */
            if (al.isEmpty() && (rel == null || Match.many(rel.optString("title")) || rel.optString("date").length < 4)) { shop = shop ?: shops(t, a, d); shop?.firstOrNull { it.optDouble("sure") > .8 && it.optString("al").isNotEmpty() && !Match.many(it.optString("al")) }?.let { x -> fromShop(h, x, shop!!); at.clear(); how = "shop" } }
        } else shop?.firstOrNull()?.takeIf { it.optDouble("sure") > .8 }?.let { x -> sure = x.optDouble("sure"); how = "shop"; h.put("t", x.optString("t")).put("a", x.optString("a")); if (al.isEmpty() || Match.like(al, x.optString("al")) > .85) fromShop(h, x, shop!!) else x.optString("g").let { if (it.isNotEmpty()) h.put("g", it) } }
        if (h.has("t")) h.put("t", Match.title(t, h.optString("t")))
        val r = JSONObject().put("how", how).put("sure", sure); if (h.length() > 0) r.put("hit", h); val pics = JSONArray()
        if (wantPic && !gone()) {
            fun save(u: String, title: String, safe: Boolean): Boolean { if (u.isEmpty()) return false; val b = runCatching { get(u) }.getOrNull()?.let { square(it) } ?: return false; val n = "${id}_${pics.length()}${System.currentTimeMillis().toString(36)}.jpg"; File(dir(c), n).writeBytes(b); pics.put(JSONObject().put("n", n).put("t", title).put("safe", safe)); return true }
            for ((u, n) in at) { if (gone() || (!many && pics.length() > 0)) break; save(u, n, true) }
            if (many || pics.length() == 0) { val s = shop ?: shops(t, a, d); val seen = HashSet<String>(); (0 until pics.length()).forEach { seen += Match.plain(pics.getJSONObject(it).optString("t")) }
                for (x in s) { if (gone() || pics.length() >= 8) break; val safe = x.optDouble("sure") > .8 && (al.isEmpty() || Match.like(al, x.optString("al")) > .85); if (!many && !safe) continue; if (x.optDouble("near") < .55 || !seen.add(Match.plain(x.optString("al")))) continue; if (save(x.optString("pic"), x.optString("al"), safe) && !many) break } }
        }
        /* the first service was busy and the others knew nothing: worth asking again tomorrow */
        if (busy && h.length() == 0) r.put("again", true)
        android.util.Log.i("Dante", "online song $id by $how, sure $sure, pictures ${pics.length()} of $wantPic, ${h.optString("al")}"); return r.put("pics", pics)
    }

    /** the library, one song at a time. why: off, offline, wifi, busy, key (stop for now), or none (not found) */
    fun look(c: Context, o: JSONObject, tell: (JSONObject) -> Unit) {
        val me = ++run; val id = o.getLong("id"); val gone = { run != me }
        pool.execute {
            if (gone()) return@execute; val r = JSONObject().put("id", id.toString())
            try {
                val now = Tags.read(c, id); val wantPic = o.optBoolean("covers", true) && !now.optBoolean("cover") && Library.bitmap(c, id, 64) == null; fun lack(k: String) = o.optString(k).isEmpty() && now.optString(k).let { it.isEmpty() || it == "0" }
                val lacks = o.optBoolean("details", true) && (o.optString("a").isEmpty() || (now.optString("al").isEmpty() && !o.optBoolean("mine")) || lack("y") || lack("tr") || lack("g")); val wantLy = o.optBoolean("lyrics", true) && o.optString("a").isNotEmpty() && (Words.own(c, o.optString("k"))?.optString("t") ?: Library.lyrics(c, id).first).isEmpty()
                r.put("now", now); if (!wantPic && !lacks && !wantLy) { tell(r.put("full", true)); return@execute }
                val no = gate(c, !o.optBoolean("hand")); if (no.isNotEmpty()) throw Off(no); if (o.optLong("d") > 5_000_000) { tell(r.put("why", "none")); return@execute }
                dir(c).listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3600_000 }?.forEach { it.delete() }
                val x = if (wantPic || lacks) song(c, o, now, wantPic, false, gone) else JSONObject(); if (gone() || x == null) return@execute; x.keys().forEach { r.put(it, x.get(it)) }
                if (wantLy) { val h = x.optJSONObject("hit"); (try { words(h?.optString("t") ?: o.optString("t"), h?.optString("a") ?: o.optString("a"), o.optLong("d")) } catch (e: Off) { r.put("again", true); emptyList() }).firstOrNull()?.takeIf { it.optDouble("sure") > .8 }?.let { r.put("ly", it) } }
                if (gone()) return@execute; if (!r.has("hit") && !r.has("ly") && (r.optJSONArray("pics")?.length() ?: 0) == 0) r.put("why", "none"); tell(r)
            } catch (e: Off) { if (!gone()) tell(r.put("why", e.why)) }
            catch (e: java.io.IOException) { android.util.Log.w("Dante", "online $id $e"); if (!gone()) tell(r.put("why", "offline")) }
            catch (e: Throwable) { android.util.Log.w("Dante", "online $id", e); if (!gone()) tell(r.put("why", "none")) }
        }
    }

    /** one song, because someone asked. Runs to the end even when they leave the page. kind: lyrics or song */
    fun find(c: Context, o: JSONObject, tell: (JSONObject) -> Unit) = hand.execute {
        val id = o.getLong("id"); val r = JSONObject().put("id", id.toString()).put("kind", o.optString("kind"))
        try {
            val no = gate(c, false); if (no.isNotEmpty()) throw Off(no)
            if (o.optString("kind") == "lyrics") { val l = words(o.optString("t"), o.optString("a"), o.optLong("d")); val best = l.firstOrNull()?.takeIf { it.optDouble("sure") > .8 }; if (best != null) r.put("best", best); r.put("list", JSONArray(l)); if (l.isEmpty()) r.put("why", "none") }
            else { val now = Tags.read(c, id); r.put("now", now); song(c, o, now, true, true) { false }?.let { x -> x.keys().forEach { r.put(it, x.get(it)) } }; if (!r.has("hit") && (r.optJSONArray("pics")?.length() ?: 0) == 0) r.put("why", "none") }
        } catch (e: Off) { r.put("why", e.why) } catch (e: java.io.IOException) { android.util.Log.w("Dante", "find $id $e"); r.put("why", "offline") } catch (e: Throwable) { android.util.Log.w("Dante", "find $id", e); r.put("why", "none") }
        tell(r)
    }

    /** a photo of an artist, from Deezer, kept on the phone. Only a name that surely matches */
    private fun faces(c: Context) = File(c.filesDir, "faces").apply { mkdirs() }
    fun face(c: Context, name: String): File? = if (Regex("[0-9a-f]+\\.jpg").matches(name)) File(faces(c), name).takeIf { it.exists() && it.length() > 0 } else null
    fun faceList(c: Context) = JSONArray(faces(c).list()?.filter { it.endsWith(".jpg") } ?: emptyList<String>())
    fun forgetFaces(c: Context) { faces(c).deleteRecursively() }
    fun face(c: Context, o: JSONObject, tell: (JSONObject) -> Unit) = pool.execute {
        val n = o.optString("n"); val r = JSONObject().put("id", o.optString("id")).put("n", n)
        try {
            val no = gate(c, false); if (no.isNotEmpty()) throw Off(no); var pic = ""
            for (w in (listOf(n) + Ge.ways(n)).distinct()) { val hit = get("https://api.deezer.com/search/artist?limit=8&q=" + q(w))?.let { JSONObject(String(it)).optJSONArray("data") }.each().filter { Match.like(n, it.optString("name")) > .92 }.maxByOrNull { it.optInt("nb_fan") }; val u = hit?.optString("picture_xl") ?: ""; if (u.isNotEmpty() && !u.contains("/artist//")) { pic = u; break } }
            val b = if (pic.isEmpty()) null else get(pic)?.let { square(it) }; if (b != null) { File(faces(c), o.optString("id") + ".jpg").writeBytes(b); r.put("ok", true) } else r.put("why", "none")
        } catch (e: Off) { r.put("why", e.why) } catch (e: java.io.IOException) { r.put("why", "offline") } catch (e: Throwable) { android.util.Log.w("Dante", "face $n", e); r.put("why", "none") }
        tell(r)
    }

    /** writes what was found into the original file in one go. Where the phone does not allow that quietly, Dante keeps it */
    fun put(c: Context, o: JSONObject, tell: (JSONObject) -> Unit) = pool.execute {
        val id = o.getLong("id"); val pic = picture(c, o.optString("pic"))?.readBytes(); val set = o.optJSONObject("set") ?: JSONObject(); val ly = set.optString("ly"); var ok = false; var why: String? = null
        if (o.optBoolean("file")) { why = Tags.write(c, id, set, pic, false); ok = why == null }
        if (!ok && pic != null) Tags.own(c, id).writeBytes(pic); if (ly.isNotEmpty() && (!ok || Library.lyrics(c, id).first.replace("\r", "").trim() != ly.replace("\r", "").trim())) Words.keep(c, o.optString("k"), ly, "web")
        if (pic != null) Tags.forget(c, id); tell(JSONObject().put("id", id.toString()).put("ok", ok).put("why", why ?: ""))
    }
}
