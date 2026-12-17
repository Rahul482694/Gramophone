/*
 *     Copyright (C) 2026 nift4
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

package io.github.rahul482694.gramophone.ui

import android.content.ContentUris
import android.content.Intent
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.media3.common.MediaItem
import io.github.rahul482694.gramophone.R
import io.github.rahul482694.gramophone.logic.requireMediaStoreId
import io.github.rahul482694.gramophone.ui.adapters.PlaylistAdapter
import io.github.rahul482694.gramophone.ui.adapters.SongAdapter
import io.github.rahul482694.gramophone.ui.adapters.Sorter
import org.nift4.mediastorecompat.MediaStoreCompat
import uk.akane.libphonograph.items.Playlist

class PlaylistPickerActivity : PickerActivity<Playlist>() {
    override fun makeAdapter() =
        PlaylistAdapter(
            null,
            isSubFragment = R.id.songs,
            fallbackContext = this
        )

    override fun getTitleStr() = getString(R.string.playlist_picker_activity)

    fun onSelected(item: Playlist) {
        setResult(RESULT_OK, Intent().apply {
            setDataAndType(if (action == Intent.ACTION_PICK) ContentUris.withAppendedId(
                @Suppress("deprecation") MediaStore.Audio.Playlists
                    .EXTERNAL_CONTENT_URI, item.id!!) else ContentUris.withAppendedId(
                MediaStoreCompat.FILES_EXTERNAL_CONTENT_URI,
                item.id!!), MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(item.path!!.extension))
            setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        finish()
    }
}