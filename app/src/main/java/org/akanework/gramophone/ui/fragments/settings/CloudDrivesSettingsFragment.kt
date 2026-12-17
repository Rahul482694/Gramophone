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

package org.akanework.gramophone.ui.fragments.settings

import android.content.SharedPreferences
import android.os.Bundle
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.utils.cloud.CloudDriveFormat
import org.akanework.gramophone.logic.utils.cloud.PixeldrainClient
import org.akanework.gramophone.ui.fragments.BasePreferenceFragment
import org.akanework.gramophone.ui.fragments.BaseSettingsActivity

class CloudDrivesSettingsActivity : BaseSettingsActivity(
    R.string.settings_cloud_drives,
    { CloudDrivesSettingsFragment() }
)

/**
 * The drives he asked for, each one talking to the provider's own API. Pixeldrain first: enter the
 * key from his account and the row underneath says what Pixeldrain answers, so he can see the key
 * works before any of his music is involved.
 */
class CloudDrivesSettingsFragment : BasePreferenceFragment() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_cloud, rootKey)
        findPreference<EditTextPreference>("pixeldrain_api_key")?.apply {
            setOnBindEditTextListener { editText ->
                editText.hint = getString(R.string.settings_pixeldrain_key_hint)
            }
            summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        }
        findPreference<Preference>("pixeldrain_browse")?.setOnPreferenceClickListener {
            startActivity(CloudFilesActivity::class.java)
            true
        }
        findPreference<Preference>("pixeldrain_account")?.setOnPreferenceClickListener {
            checkAccount()
            true
        }
        checkAccount()
    }

    /** Asks Pixeldrain who the key belongs to, off the main thread, and says so in the summary. */
    private fun checkAccount() {
        val preference = findPreference<Preference>("pixeldrain_account") ?: return
        val key = preferenceScreen.sharedPreferences?.getString("pixeldrain_api_key", "").orEmpty()
        if (key.isBlank()) {
            preference.summary = getString(R.string.settings_pixeldrain_no_key)
            return
        }
        preference.summary = getString(R.string.settings_pixeldrain_checking)
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    val account = PixeldrainClient(key).account()
                    if (account == null) {
                        getString(R.string.settings_pixeldrain_bad_key)
                    } else {
                        getString(
                            R.string.settings_pixeldrain_account_summary,
                            account.username,
                            account.plan,
                            account.fileCount,
                            CloudDriveFormat.readable(account.storageUsed)
                        )
                    }
                } catch (e: Exception) {
                    getString(
                        R.string.settings_pixeldrain_unreachable,
                        e.message ?: e.javaClass.simpleName
                    )
                }
            }
            preference.summary = text
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == "pixeldrain_api_key") checkAccount()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
