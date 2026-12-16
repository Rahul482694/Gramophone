/*
 *     Copyright (C) 2026 Rahul Bishnoi
 *
 *     Gramophone is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Gramophone is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.akanework.gramophone.logic.utils

import android.content.SharedPreferences
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.exoplayer.ExoPlayer

/**
 * Drives a crossfade between two ExoPlayers.
 *
 * [primary] is the player the MediaSession is attached to and keeps the queue; [createSecondary]
 * builds a second, independent player that plays the tail of the song that is ending.
 *
 * The secondary player is kept loaded with the current song but silent and paused, so when the
 * fade begins it can start the tail immediately instead of waiting for a prepare. At the fade
 * point the primary seeks to the next song and both volumes are ramped by [CrossfadeEngine] over
 * the configured fade length.
 */
class CrossfadeController(
    private val prefs: SharedPreferences,
    private val primary: ExoPlayer,
    private val createSecondary: () -> ExoPlayer
) {
    companion object {
        const val KEY_ENABLED = "crossfade_enabled"
        const val KEY_DURATION = "crossfade_duration"
        const val DEFAULT_DURATION_SECONDS = 6

        private const val TICK_MS = 50L
        private const val TAG = "Crossfade"
    }

    private val engine = CrossfadeEngine()
    private val handler = Handler(Looper.getMainLooper())

    /**
     * The second player is built here, not on the main thread. Building an ExoPlayer and preparing
     * a media item reads from disk, which stalls the UI when a settings toggle starts it (the debug
     * build's StrictMode calls that out, and on a slow device it is a visible freeze). The player
     * takes this thread as its application looper, so calls into it from the main thread are queued
     * instead of blocking.
     */
    private var buildThread: HandlerThread? = null
    private var buildHandler: Handler? = null
    private var buildRequested = false

    /** The thread the second player is built on, restarted if a previous one was stopped. */
    private fun buildHandler(): Handler {
        val thread = buildThread
        if (thread != null && thread.isAlive) return buildHandler!!
        val fresh = HandlerThread("crossfade-build").apply { start() }
        buildThread = fresh
        return Handler(fresh.looper).also { buildHandler = it }
    }

    private var secondary: ExoPlayer? = null
    private var mirroredItem: MediaItem? = null
    private var running = false
    private var enabled = false
    private var fadeMs = DEFAULT_DURATION_SECONDS * 1000L

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                tick()
            } catch (e: RuntimeException) {
                Log.e(TAG, "crossfade tick failed", e)
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                startTicker()
            } else {
                stopTicker()
                if (engine.isFading) cancelFade()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!engine.isFading) mirrorCurrentItem()
        }
    }

    fun start() {
        reloadPrefs()
        primary.addListener(listener)
        if (primary.playWhenReady) startTicker()
        mirrorCurrentItem()
    }

    fun stop() {
        stopTicker()
        primary.removeListener(listener)
        engine.reset()
        secondary?.let {
            it.pause()
            it.setVolume(1f)
        }
        releaseSecondary()
        buildThread?.quitSafely()
        buildThread = null
        buildHandler = null
    }

    fun reloadPrefs() {
        enabled = prefs.getBoolean(KEY_ENABLED, false)
        fadeMs = prefs.getInt(KEY_DURATION, DEFAULT_DURATION_SECONDS)
            .coerceIn(1, 30) * 1000L
        if (!enabled) {
            stopTicker()
            if (engine.isFading) cancelFade()
        } else if (primary.playWhenReady) {
            startTicker()
            mirrorCurrentItem()
        }
    }

    private fun tick() {
        if (!enabled) return
        if (engine.isFading && !primary.playWhenReady) {
            cancelFade()
            return
        }
        if (!engine.isFading && !primary.isPlaying) return
        val action = engine.tick(
            nowMs = SystemClock.elapsedRealtime(),
            positionMs = primary.currentPosition,
            durationMs = primary.duration,
            // With repeat-one the "next" item is the same song, which must not be crossfaded
            // into itself.
            hasNext = primary.hasNextMediaItem() && primary.repeatMode != Player.REPEAT_MODE_ONE,
            isPlaying = primary.isPlaying,
            enabled = enabled,
            configuredFadeMs = fadeMs
        )
        when (action) {
            is CrossfadeEngine.Action.Start -> beginFade(action.fadeMs)
            is CrossfadeEngine.Action.Ramp -> {
                primary.setVolume(action.primaryGain)
                secondary?.setVolume(action.secondaryGain)
            }

            CrossfadeEngine.Action.Finish -> endFade()
            CrossfadeEngine.Action.None -> Unit
        }
    }

    private fun beginFade(fadeLengthMs: Long) {
        val p = secondaryPlayer()
        if (p == null) {
            // The second player is still being built. Let the song change on its own rather than
            // hold the transition; the next handover gets the fade.
            engine.reset()
            return
        }
        if (p.mediaItemCount == 0) {
            engine.reset()
            return
        }
        val position = primary.currentPosition
        p.setVolume(0f)
        p.seekTo(position)
        p.play()
        primary.setVolume(0f)
        if (primary.hasNextMediaItem() && primary.repeatMode != Player.REPEAT_MODE_ONE) {
            primary.seekToNextMediaItem()
        }
        if (!primary.playWhenReady) primary.play()
        Log.i(TAG, "crossfade started at $position ms, ${fadeLengthMs} ms long")
    }

    private fun endFade() {
        secondary?.let {
            it.pause()
            it.setVolume(0f)
        }
        primary.setVolume(1f)
        mirroredItem = null
        mirrorCurrentItem()
        Log.i(TAG, "crossfade finished")
    }

    private fun cancelFade() {
        engine.reset()
        secondary?.let {
            it.pause()
            it.setVolume(0f)
        }
        primary.setVolume(1f)
        mirroredItem = null
        mirrorCurrentItem()
    }

    /** Keeps the silent secondary player ready on the song the primary is playing. */
    private fun mirrorCurrentItem() {
        if (!enabled) return
        val item = primary.currentMediaItem ?: return
        if (mirroredItem == item) return
        val p = secondaryPlayer() ?: return
        p.setMediaItem(item)
        p.setVolume(0f)
        p.prepare()
        mirroredItem = item
    }

    /** The second player, or null while it is still being built off the main thread. */
    private fun secondaryPlayer(): ExoPlayer? {
        secondary?.let { return it }
        if (!buildRequested) {
            buildRequested = true
            buildHandler().post {
                val built = try {
                    createSecondary()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "could not build the fade player", e)
                    null
                }
                handler.post {
                    buildRequested = false
                    if (built != null && secondary == null) {
                        secondary = built
                        mirrorCurrentItem()
                    } else if (built != null) {
                        built.release()
                    }
                }
            }
        }
        return null
    }

    private fun releaseSecondary() {
        secondary?.release()
        secondary = null
        mirroredItem = null
    }

    private fun startTicker() {
        if (running) return
        running = true
        handler.post(ticker)
    }

    private fun stopTicker() {
        running = false
        handler.removeCallbacks(ticker)
    }
}
