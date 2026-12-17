/*
 *     Copyright (C) 2024 Akane Foundation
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

import android.os.Bundle
import androidx.preference.Preference
import io.github.rahul482694.gramophone.R
import io.github.rahul482694.gramophone.logic.utils.PostAmpAudioOutputProvider
import io.github.rahul482694.gramophone.ui.fragments.BasePreferenceFragment
import io.github.rahul482694.gramophone.ui.fragments.BaseSettingsActivity

class AudioSettingsActivity : BaseSettingsActivity(
    R.string.settings_player_options,
    { AudioSettingsFragment() })

class AudioSettingsFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_audio, rootKey)
        findPreference<Preference>("rg_boost_gain_category")!!.isVisible =
            PostAmpAudioOutputProvider.isVolumeAvailable || PostAmpAudioOutputProvider.isDpeAvailable
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            "replaygain" -> {
                startActivity(ReplayGainSettingsActivity::class.java)
            }
        }
        return super.onPreferenceTreeClick(preference)
    }
}
