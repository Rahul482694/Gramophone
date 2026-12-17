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

package io.github.rahul482694.gramophone.ui.fragments.settings

import android.content.ComponentName
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaBrowser
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.rahul482694.gramophone.R
import io.github.rahul482694.gramophone.logic.GramophonePlaybackService
import io.github.rahul482694.gramophone.logic.ui.BaseActivity
import io.github.rahul482694.gramophone.logic.utils.cloud.CloudFile
import io.github.rahul482694.gramophone.logic.utils.cloud.GoFileClient
import io.github.rahul482694.gramophone.logic.utils.cloud.PixeldrainClient

/**
 * His Pixeldrain files, listed the way the library lists songs: the same row, the same fonts, the
 * same cover placeholder. Tapping one plays it straight from the drive; nothing is downloaded to
 * the phone first, the player streams it.
 */
class CloudFilesActivity : BaseActivity() {

    companion object {
        /** Which drive this screen is showing: Pixeldrain unless it is told otherwise. */
        const val EXTRA_PROVIDER = "provider"
        const val PROVIDER_PIXELDRAIN = "pixeldrain"
        const val PROVIDER_GOFILE = "gofile"
    }

    private var browserFuture: ListenableFuture<MediaBrowser>? = null
    private var files: List<CloudFile> = emptyList()
    private var provider: String = PROVIDER_PIXELDRAIN
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cloud_files)
        provider = intent.getStringExtra(EXTRA_PROVIDER) ?: PROVIDER_PIXELDRAIN
        findViewById<MaterialToolbar>(R.id.topAppBar).apply {
            setNavigationOnClickListener { finish() }
            title = getString(
                if (provider == PROVIDER_GOFILE) R.string.settings_category_gofile
                else R.string.settings_cloud_files_title
            )
        }
        val list = findViewById<RecyclerView>(R.id.cloudfiles)
        val status = findViewById<TextView>(R.id.cloudfiles_status)
        list.layoutManager = LinearLayoutManager(this)
        val adapter = CloudFilesAdapter { file -> play(file) }
        list.adapter = adapter

        status.visibility = View.VISIBLE
        status.text = getString(R.string.settings_cloud_files_loading)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val prefs = PreferenceManager.getDefaultSharedPreferences(this@CloudFilesActivity)
                    if (provider == PROVIDER_GOFILE) {
                        val id = prefs.getString("gofile_account_id", "").orEmpty()
                        val token = prefs.getString("gofile_token", "").orEmpty()
                        if (id.isBlank() || token.isBlank()) return@withContext emptyList<CloudFile>()
                        GoFileClient(id, token).audioFiles()
                    } else {
                        val key = prefs.getString("pixeldrain_api_key", "").orEmpty()
                        if (key.isBlank()) return@withContext emptyList<CloudFile>()
                        PixeldrainClient(key).audioFiles()
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (loaded == null) {
                status.text = getString(R.string.settings_cloud_files_error)
                return@launch
            }
            files = loaded
            adapter.submit(loaded)
            status.visibility = if (loaded.isEmpty()) View.VISIBLE else View.GONE
            if (loaded.isEmpty()) status.text = getString(R.string.settings_cloud_files_empty)
        }

    }

    /**
     * The player is connected on the first tap, not when the screen opens: binding starts the
     * playback service in this process, and doing that while the list is still loading is how this
     * screen managed to hang on the emulator.
     */
    private fun browser(): ListenableFuture<MediaBrowser> {
        browserFuture?.let { return it }
        val token = SessionToken(this, ComponentName(this, GramophonePlaybackService::class.java))
        return MediaBrowser.Builder(this, token).buildAsync().also { browserFuture = it }
    }

    /** Hands the drive's stream URL to the app's own player, so nothing about playback differs. */
    private fun play(file: CloudFile) {
        val future = browser()
        if (!future.isDone) {
            // The first tap usually arrives before the service has finished connecting. Dropping
            // that tap is how this screen managed to list the drive and then play nothing, so the
            // play is queued on the connection instead of being lost.
            future.addListener({ startOn(future, file) }, ContextCompat.getMainExecutor(this))
            return
        }
        startOn(future, file)
    }

    private fun startOn(future: ListenableFuture<MediaBrowser>, file: CloudFile) {
        val browser: MediaController = try {
            future.get()
        } catch (e: Exception) {
            // A silent return here is how a tap can do nothing at all with no trace; say so where
            // the tour's logcat can find it.
            Log.w("CloudPlay", "the player did not connect", e)
            return
        }
        Log.i("CloudPlay", "playing ${file.name} from the drive")
        val item = MediaItem.Builder()
            .setUri(file.directUrl ?: PixeldrainClient.streamUrl(file))
            .setMediaId("pixeldrain:${file.id}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(file.name)
                    .setArtist(getString(R.string.settings_category_pixeldrain))
                    .build()
            )
            .build()
        if (!listening) {
            listening = true
            browser.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    // If the drive refuses the stream the screen used to sit there doing nothing.
                    // A free Pixeldrain account rate-limits a file that has been downloaded many
                    // times, so say what happened instead of looking broken.
                    Log.w("CloudPlay", "playback error", error)
                    Snackbar.make(
                        findViewById(R.id.cloudfiles),
                        R.string.settings_cloud_files_refused,
                        Snackbar.LENGTH_LONG
                    ).show()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    Log.i("CloudPlay", "playback state $state")
                }
            })
        }
        browser.setMediaItem(item)
        browser.prepare()
        browser.play()
    }

    override fun onDestroy() {
        browserFuture?.let { if (it.isDone) it.get().release() }
        browserFuture = null
        super.onDestroy()
    }
}

/** The library's own row layout, filled with a cloud file instead of a song. */
class CloudFilesAdapter(
    private val onClick: (CloudFile) -> Unit
) : RecyclerView.Adapter<CloudFilesAdapter.Holder>() {

    private val items = ArrayList<CloudFile>()

    fun submit(files: List<CloudFile>) {
        items.clear()
        items.addAll(files)
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.title)
        val artist: TextView = view.findViewById(R.id.artist)
        val cover: ImageView = view.findViewById(R.id.cover)
    }

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): Holder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.adapter_list_card, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val file = items[position]
        holder.title.text = file.name
        holder.artist.text = file.readableSize
        holder.cover.setImageResource(R.drawable.ic_default_cover)
        holder.itemView.findViewById<View>(R.id.more)?.visibility = View.GONE
        holder.itemView.setOnClickListener { onClick(file) }
    }

    override fun getItemCount(): Int = items.size
}
