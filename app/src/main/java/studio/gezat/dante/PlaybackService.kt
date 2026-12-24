package studio.gezat.dante

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.service.quicksettings.TileService
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors

/** Keeps music playing with the screen off, gives Android its media controls and lets the car look through the library. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    override fun onCreate() {
        super.onCreate(); live = this; Engine.ensure(this)
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_mono) })
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER) // the ✕ takes the notification away too
        session = MediaLibrarySession.Builder(this, Engine.front, Presses).setSessionActivity(PendingIntent.getActivity(this, 0, Intent(this, DanteActivity::class.java).putExtra("open", "player"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setBitmapLoader(CacheBitmapLoader(Covers(this))).build(); buttons()
    }
    /** the small ✕ after "next" */
    fun buttons() { session?.setMediaButtonPreferences(if (Engine.yes("Close button in the notification", 1)) ImmutableList.of(CLOSE) else ImmutableList.of()) }
    override fun onGetSession(info: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) { Engine.swiped(); super.onTaskRemoved(rootIntent) }
    override fun onDestroy() { live = null; session?.release(); session = null; super.onDestroy() }
    fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    companion object {
        var live: PlaybackService? = null
        val END = SessionCommand("dante.close", Bundle.EMPTY)
        private val CLOSE by lazy { CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(R.drawable.i_close).setDisplayName("Close Dante").setSessionCommand(END).setSlots(CommandButton.SLOT_OVERFLOW).build() }
    }
}

/** The notification and lock screen show the cover from inside the song, the same one Dante shows. */
@OptIn(UnstableApi::class)
private class Covers(val c: android.content.Context) : BitmapLoader {
    private val pool = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")
    override fun decodeBitmap(data: ByteArray) = pool.submit<Bitmap> { BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw java.io.IOException("no picture") }
    override fun loadBitmap(uri: Uri) = pool.submit<Bitmap> { uri.lastPathSegment?.toLongOrNull()?.let { Library.bitmap(c, it, 512) } ?: throw java.io.IOException("no cover") }
}

/** Headset presses, the ✕, and everything a car asks for. */
@OptIn(UnstableApi::class)
private object Presses : MediaLibraryService.MediaLibrarySession.Callback {
    override fun onConnect(session: MediaSession, who: MediaSession.ControllerInfo): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(PlaybackService.END).build()).build()
    override fun onCustomCommand(session: MediaSession, who: MediaSession.ControllerInfo, cmd: SessionCommand, args: Bundle): ListenableFuture<SessionResult> { if (cmd.customAction == PlaybackService.END.customAction) Engine.later { Engine.quit() }; return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)) }
    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
        val k = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false; if (k.keyCode != KeyEvent.KEYCODE_HEADSETHOOK && k.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false
        if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) Engine.press(); return true
    }

    override fun onGetLibraryRoot(s: MediaLibraryService.MediaLibrarySession, who: MediaSession.ControllerInfo, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(Shelf.root(), p))
    override fun onGetItem(s: MediaLibraryService.MediaLibrarySession, who: MediaSession.ControllerInfo, id: String): ListenableFuture<LibraryResult<MediaItem>> = Shelf.run { Shelf.item(id)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE) }
    override fun onGetChildren(s: MediaLibraryService.MediaLibrarySession, who: MediaSession.ControllerInfo, parent: String, page: Int, size: Int, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = Shelf.run { LibraryResult.ofItemList(ImmutableList.copyOf(Shelf.kids(parent).drop((page.toLong() * size).coerceAtMost(1_000_000).toInt()).take(size)), p) }
    override fun onSearch(s: MediaLibraryService.MediaLibrarySession, who: MediaSession.ControllerInfo, q: String, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<Void>> = Shelf.run { val n = Shelf.search(q).size; Engine.later { s.notifySearchResultChanged(who, q, n, p) }; LibraryResult.ofVoid() }
    override fun onGetSearchResult(s: MediaLibraryService.MediaLibrarySession, who: MediaSession.ControllerInfo, q: String, page: Int, size: Int, p: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = Shelf.run { LibraryResult.ofItemList(ImmutableList.copyOf(Shelf.search(q).drop((page.toLong() * size).coerceAtMost(1_000_000).toInt()).take(size)), p) }
    /* a tap in the car, or "play Teddy Afro": the whole list goes into the queue, starting at that song */
    override fun onSetMediaItems(s: MediaSession, who: MediaSession.ControllerInfo, items: MutableList<MediaItem>, i: Int, at: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = Shelf.run {
        val m = items.firstOrNull(); val say = m?.requestMetadata?.searchQuery
        val (l, n) = if (items.size == 1 && say != null) Shelf.said(say) else if (items.size == 1) Shelf.queue(m!!.mediaId) else items.mapNotNull { Shelf.song(it.mediaId.substringAfterLast('|')) } to i.coerceAtLeast(0)
        if (l.isEmpty()) MediaSession.MediaItemsWithStartPosition(items, i, at) else MediaSession.MediaItemsWithStartPosition(l, n.coerceIn(l.indices), at)
    }
    override fun onAddMediaItems(s: MediaSession, who: MediaSession.ControllerInfo, items: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = Shelf.run { items.mapNotNull { Shelf.song(it.mediaId.substringAfterLast('|')) }.toMutableList() }
}

class ShuffleTile : TileService() {
    override fun onClick() { if (!Perm.audio(this)) { return }; Engine.ensure(this); Engine.everything() }
}
