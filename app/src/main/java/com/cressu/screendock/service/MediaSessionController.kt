package com.cressu.screendock.service

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.cressu.screendock.R
import com.cressu.screendock.remote.RemoteCommand

/**
 * Platform MediaSession so the lock screen / media notification show now-playing for audio casts.
 * Transport buttons (play/pause/next/previous) are advertised only while [updatePlayback] says the
 * sender can be controlled (DACP endpoint resolved); presses go to [onCommand].
 * Thread-safe (synchronized); safe to call from native threads.
 */
class MediaSessionController(
    context: Context,
    private val onCommand: (RemoteCommand) -> Unit,
) {
    private val session = MediaSession(context.applicationContext, context.getString(R.string.mediasession_name))
    private var released = false
    private var lastNowPlaying: NowPlaying? = null
    private var controls = false

    init {
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = onCommand(RemoteCommand.PLAY)
            override fun onPause() = onCommand(RemoteCommand.PAUSE)
            override fun onSkipToNext() = onCommand(RemoteCommand.NEXT)
            override fun onSkipToPrevious() = onCommand(RemoteCommand.PREVIOUS)
        }, Handler(Looper.getMainLooper())) // created on a worker thread: callbacks need a Looper
    }

    val token: MediaSession.Token get() = session.sessionToken

    @Synchronized
    fun updateMetadata(np: NowPlaying) {
        if (released) return
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, np.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, np.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, np.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, if (np.durationSec > 0f) (np.durationSec * 1000).toLong() else -1L)
        if (np.cover != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, np.cover)
        session.setMetadata(md.build())
        updatePlayback(np, controls)
    }

    /** Position, play/pause state and which transport buttons the system shows. */
    @Synchronized
    fun updatePlayback(np: NowPlaying, remoteControls: Boolean) {
        if (released) return
        if (np == lastNowPlaying && remoteControls == controls) return
        lastNowPlaying = np
        controls = remoteControls
        val now = SystemClock.elapsedRealtime()
        val actions = if (remoteControls) {
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        } else {
            0L
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (np.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    (np.positionAt(now) * 1000).toLong(),
                    if (np.playing) 1f else 0f,
                    now,
                )
                .build()
        )
    }

    @Synchronized
    fun setActive(active: Boolean) {
        if (released) return
        if (session.isActive != active) session.isActive = active
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        runCatching { session.isActive = false; session.release() }
    }
}
