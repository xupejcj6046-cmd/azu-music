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
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import org.akanework.gramophone.R
import org.akanework.gramophone.ui.fragments.BasePreferenceFragment
import org.akanework.gramophone.ui.fragments.BaseSettingsActivity

class MainSettingsActivity : BaseSettingsActivity(
    R.string.home_menu_settings,
    { MainSettingsFragment() })

class MainSettingsFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_top, rootKey)
    }

    override fun onResume() {
        super.onResume()
        // 阿梓音樂 azu9：語言項目下面顯示目前用的語言（從系統設定改回來也會更新）
        findPreference<Preference>("azu_language")?.summary =
            org.akanework.gramophone.azu.AzuLanguage.let { it.label(requireContext(), it.currentIndex()) }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            "appearance" -> {
                startActivity(AppearanceSettingsActivity::class.java)
            }

            "behavior" -> {
                startActivity(BehaviorSettingsActivity::class.java)
            }

            "azu_language" -> {
                org.akanework.gramophone.azu.AzuLanguage.showPicker(requireContext())
            }

            "azu_lyrics" -> {
                startActivity(LyricSettingsActivity::class.java)
            }

            "azu_server" -> {
                org.akanework.gramophone.azu.AzuServerDialog.show(requireContext(), lifecycleScope)
            }

            "azu_report" -> {
                org.akanework.gramophone.azu.AzuReport.showEditor(requireActivity())
            }

            "azu_welcome" -> {
                // 阿梓音樂 azu12：再看一次說明頁（只是看，不會要權限）
                org.akanework.gramophone.azu.AzuWelcome.show(requireActivity(), firstRun = false)
            }

            "about" -> {
                startActivity(AboutSettingsActivity::class.java)
            }

            "player" -> {
                startActivity(PlayerSettingsActivity::class.java)
            }

            "audio" -> {
                startActivity(AudioSettingsActivity::class.java)
            }

            "experimental" -> {
                startActivity(ExperimentalSettingsActivity::class.java)
            }
        }
        return super.onPreferenceTreeClick(preference)
    }

}
