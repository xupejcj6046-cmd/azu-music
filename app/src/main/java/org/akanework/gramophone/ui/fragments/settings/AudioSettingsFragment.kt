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

package org.akanework.gramophone.ui.fragments.settings

import android.os.Bundle
import androidx.preference.Preference
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.utils.PostAmpAudioOutputProvider
import org.akanework.gramophone.ui.fragments.BasePreferenceFragment
import org.akanework.gramophone.ui.fragments.BaseSettingsActivity

class AudioSettingsActivity : BaseSettingsActivity(
    R.string.settings_player_options,
    { AudioSettingsFragment() })

class AudioSettingsFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_audio, rootKey)
        findPreference<Preference>("rg_boost_gain_category")!!.isVisible =
            PostAmpAudioOutputProvider.isVolumeAvailable || PostAmpAudioOutputProvider.isDpeAvailable
    }

    // 阿梓音樂 azu11：等化器那一行顯示「關閉」或目前的組合
    override fun onResume() {
        super.onResume()
        refreshEqSummary()
    }

    private fun refreshEqSummary() {
        findPreference<Preference>("azu_eq")?.summary =
            org.akanework.gramophone.azu.AzuEqualizerDialog.summary(requireContext())
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            "replaygain" -> {
                startActivity(ReplayGainSettingsActivity::class.java)
            }
            "azu_eq" -> {
                val act = requireActivity()
                val openSystem = if (!org.akanework.gramophone.azu.AzuEqualizerDialog.hasSystemEq(act)) null else {
                    {
                        val session = org.akanework.gramophone.logic.GramophonePlaybackService
                            .instanceForWidgetAndLyricsOnly?.endedWorkaroundPlayer?.exoPlayer?.audioSessionId
                        try {
                            @Suppress("DEPRECATION")
                            act.startActivityForResult(
                                org.akanework.gramophone.azu.AzuEqualizerDialog.systemEqIntent(act, session), 0
                            )
                        } catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(act, R.string.equalizer_not_found,
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
                org.akanework.gramophone.azu.AzuEqualizerDialog.show(act, openSystem) { refreshEqSummary() }
            }
        }
        return super.onPreferenceTreeClick(preference)
    }
}
