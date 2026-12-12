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

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import org.akanework.gramophone.R
import org.akanework.gramophone.azu.AzuCueIndex
import org.akanework.gramophone.logic.hasImagePermission
import org.akanework.gramophone.logic.hasScopedStorageWithMediaTypes
import org.akanework.gramophone.logic.utils.Flags
import org.akanework.gramophone.ui.fragments.BasePreferenceFragment
import org.akanework.gramophone.ui.fragments.BaseSettingsActivity


class BehaviorSettingsActivity : BaseSettingsActivity(
    R.string.settings_category_behavior,
    { BehaviorSettingsFragment() })

class BehaviorSettingsFragment : BasePreferenceFragment() {

    override fun onResume() {
        super.onResume()
        if (hasScopedStorageWithMediaTypes()) {
            val preference = findPreference<SwitchPreferenceCompat>("album_covers")!!
            preference.isPersistent = false
            if (!Flags.REMOVE_IMAGE_PERMISSION)
                preference.isChecked = requireContext().hasImagePermission()
            else
                preference.isVisible = false
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings_behavior, rootKey)
        azuUpdateCueSummary()
    }

    // 阿梓音樂 azu12：CUE 分軌資料夾
    private val azuPickCueTree = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        if (AzuCueIndex.addTree(ctx, uri) { activity?.runOnUiThread { azuUpdateCueSummary() } }) {
            Toast.makeText(ctx, R.string.azu_cue_folder_added, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(ctx, R.string.azu_cue_folder_unsupported, Toast.LENGTH_LONG).show()
        }
        azuUpdateCueSummary()
    }

    private fun azuUpdateCueSummary() {
        val ctx = context ?: return
        val pref = findPreference<Preference>("azu_cue_folders") ?: return
        val trees = AzuCueIndex.trees(ctx)
        pref.summary = if (trees.isEmpty()) getString(R.string.azu_cue_folders_none)
        else {
            val snap = AzuCueIndex.current(ctx)
            val base = getString(R.string.azu_cue_folders_summary,
                trees.joinToString("、") { AzuCueIndex.treeLabel(it) }, snap.cueCount,
                snap.byId.size + snap.byPath.size)
            if (snap.unreadableTrees > 0) base + "\n" + getString(R.string.azu_cue_folders_unreadable,
                snap.unreadableTrees) else base
        }
    }

    private fun azuShowCueDialog() {
        val ctx = requireContext()
        val trees = AzuCueIndex.trees(ctx)
        val builder = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.azu_cue_folders_title)
            .setPositiveButton(R.string.azu_cue_folder_add) { _, _ ->
                try { azuPickCueTree.launch(null) } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(ctx, R.string.azu_cue_folder_unsupported, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (trees.isEmpty()) {
            builder.setMessage(R.string.azu_cue_folders_explain)
        } else {
            // 點一個資料夾 → 問要不要移除（只是不再讀它，不會刪任何檔案）
            builder.setItems(trees.map { AzuCueIndex.treeLabel(it) }.toTypedArray()) { _, which ->
                val tree = trees[which]
                com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                    .setTitle(AzuCueIndex.treeLabel(tree))
                    .setMessage(R.string.azu_cue_folder_remove_explain)
                    .setPositiveButton(R.string.azu_cue_folder_remove) { _, _ ->
                        AzuCueIndex.removeTree(ctx, tree) { activity?.runOnUiThread { azuUpdateCueSummary() } }
                        azuUpdateCueSummary()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            builder.setNeutralButton(R.string.azu_cue_folder_rescan) { _, _ ->
                Toast.makeText(ctx, R.string.azu_cue_rescanning, Toast.LENGTH_SHORT).show()
                AzuCueIndex.rescan(ctx, force = true) { activity?.runOnUiThread { azuUpdateCueSummary() } }
            }
        }
        builder.show()
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        if (preference.key == "blacklist") {
            startActivity(BlacklistSettingsActivity::class.java)
        }
        if (preference.key == "azu_cue_folders") {
            azuShowCueDialog()
            return true
        }
        // Prior to Android 13, this changes a setting which changes MediaStoreUtils behaviour
        // Android 13 and later, this displays state of images permission granted/denied
        if (hasScopedStorageWithMediaTypes() && !Flags.REMOVE_IMAGE_PERMISSION &&
            preference.key == "album_covers") {
            Toast.makeText(
                requireActivity(), if (requireContext().hasImagePermission())
                    R.string.deny_images else R.string.grant_images, Toast.LENGTH_LONG
            ).show()
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.setData("package:${requireContext().packageName}".toUri())
            startActivity(intent)
        }
        return super.onPreferenceTreeClick(preference)
    }
}
