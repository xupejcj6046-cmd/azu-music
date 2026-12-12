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

package org.akanework.gramophone.ui.fragments

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.SingletonImageLoader
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.clone
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.needsManualSnackBarInset
import org.akanework.gramophone.logic.updateMargin
import org.akanework.gramophone.logic.utils.SdScanner
import org.akanework.gramophone.logic.setMediaItemsWithTitle
import org.akanework.gramophone.ui.MainActivity
import org.akanework.gramophone.ui.adapters.ViewPager2Adapter
import org.akanework.gramophone.ui.components.PlayerBottomSheet
import org.akanework.gramophone.ui.fragments.settings.MainSettingsActivity
import org.nift4.mediastorecompat.MediaStoreCompat

/**
 * ViewPagerFragment:
 *   A fragment that's in charge of displaying tabs
 * and is connected to the drawer.
 *
 * @author AkaneTan
 */
class ViewPagerFragment : BaseFragment(true) {
    lateinit var appBarLayout: AppBarLayout
        private set
    val recycledViewPool = RecyclerView.RecycledViewPool()
    private lateinit var viewPager2: ViewPager2
    private lateinit var adapter: ViewPager2Adapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val rootView = inflater.inflate(R.layout.fragment_viewpager, container, false)
        val tabLayout = rootView.findViewById<TabLayout>(R.id.tab_layout)
        val topAppBar = rootView.findViewById<MaterialToolbar>(R.id.topAppBar)
        viewPager2 = rootView.findViewById(R.id.fragment_viewpager)

        appBarLayout = rootView.findViewById(R.id.appbarlayout)
        appBarLayout.enableEdgeToEdgePaddingListener()
        topAppBar.overflowIcon =
            AppCompatResources.getDrawable(requireContext(), R.drawable.ic_more_vert_alt_topappbar)

        topAppBar.setOnMenuItemClickListener { it ->
            val activity = requireActivity() as MainActivity
            when (it.itemId) {
                R.id.search -> {
                    activity.startFragment(SearchFragment())
                }

                R.id.equalizer -> {
                    // 阿梓音樂 azu11：先開內建等化器（手機沒有等化器也能用），
                    // 手機有系統等化器時，裡面多一顆「手機內建的等化器」走原本的做法。
                    val context = requireContext()
                    val openSystem = if (!org.akanework.gramophone.azu.AzuEqualizerDialog.hasSystemEq(context)) null else {
                        {
                            val intent = org.akanework.gramophone.azu.AzuEqualizerDialog.systemEqIntent(
                                context, activity.getPlayer()?.audioSessionId
                            )
                            try {
                                if (Settings.System.getString(
                                        context.contentResolver,
                                        "firebase.test.lab"
                                    ) != "true"
                                ) {
                                    activity.startingActivity.launch(intent)
                                }
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(
                                    context,
                                    R.string.equalizer_not_found,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    org.akanework.gramophone.azu.AzuEqualizerDialog.show(activity, openSystem)
                }

                R.id.azu_rescan -> {
                    // 阿梓音樂 azu9：合併上游的「快速重新整理」和「重新整理」。
                    // 先馬上重讀一次曲庫（快），再請系統把整支手機重新找一遍（慢），找完再讀一次。
                    // 第一次按先說明什麼時候需要按，按「開始掃描」才開始。
                    val context = requireContext()
                    val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                    if (!prefs.getBoolean("azu_rescan_explained", false)) {
                        MaterialAlertDialogBuilder(context)
                            .setIcon(R.drawable.ic_refresh)
                            .setTitle(R.string.azu_rescan)
                            .setMessage(R.string.azu_rescan_explain)
                            .setPositiveButton(R.string.azu_rescan_start) { _, _ ->
                                prefs.edit().putBoolean("azu_rescan_explained", true).apply()
                                azuRescan()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    } else {
                        azuRescan()
                    }
                }

                R.id.settings -> {
                    activity.startActivity(Intent(activity, MainSettingsActivity::class.java))
                }

                R.id.shuffle -> {
                    ShortcutManagerCompat.reportShortcutUsed(requireContext(), "shuffle_all")
                    val controller = activity.getPlayer()
                    runBlocking { activity.reader.songListFlow.first() }.takeIf { it.isNotEmpty() }
                        ?.also {
                            controller?.setMediaItemsWithTitle(
                                it,
                                title = requireContext().getString(R.string.category_songs),
                                shuffleEnabled = true,
                            )
                            controller?.prepare()
                            controller?.play()
                        } ?: controller?.setMediaItems(listOf())
                }

                else -> throw IllegalStateException()
            }
            true
        }

        // Connect ViewPager2.

        viewPager2.offscreenPageLimit = 99999 // TODO is 99999 a good value?
        adapter =
            ViewPager2Adapter(
                childFragmentManager,
                viewLifecycleOwner.lifecycle,
                requireContext(),
                viewPager2
            )
        viewPager2.adapter = adapter

        TabLayoutMediator(tabLayout, viewPager2) { tab, position ->
            tab.text = getString(adapter.getLabelResId(position))
            tab.view.post {
                try {
                    /*
                     * Add margin to last and first tab.
                     * There's no attribute to let you set margin
                     * to the last tab.
                     */
                    val lp = tab.view.layoutParams as ViewGroup.MarginLayoutParams
                    lp.marginStart = if (position == 0)
                        resources.getDimension(R.dimen.tab_layout_content_padding).toInt() else 0
                    lp.marginEnd = if (position == tabLayout.tabCount - 1)
                        resources.getDimension(R.dimen.tab_layout_content_padding).toInt() else 0
                    tab.view.layoutParams = lp
                } catch (_: IllegalStateException) {
                }
            }
        }.attach()
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(p0: TabLayout.Tab?) {
                // do nothing
            }

            override fun onTabUnselected(p0: TabLayout.Tab?) {
                // do nothing
            }

            override fun onTabReselected(p0: TabLayout.Tab?) {
                if (p0 != null)
                    (childFragmentManager.findFragmentByTag("f${adapter.getItemId(p0.position)}")
                            as AdapterFragment?)?.onTabReselected()
            }
        })

        if (adapter.itemCount < 2) {
            tabLayout.visibility = View.GONE
            viewPager2.isUserInputEnabled = false
        } else {
            tabLayout.visibility = View.VISIBLE
            viewPager2.isUserInputEnabled = true
        }

        return rootView
    }

    fun maybeReportFullyDrawn(itemId: Int) {
        if (view != null && adapter.getItemId(viewPager2.currentItem).toInt() == itemId)
            mainActivity.maybeReportFullyDrawn()
    }

    /** 阿梓音樂 azu9：重新掃描歌曲（上游「重新整理」的流程，少了每次都跳的說明框） */
    private fun azuRescan() {
        val context = requireContext().applicationContext
        val activity = mainActivity
        SingletonImageLoader.get(context).memoryCache?.clear()
        val playerLayout = activity.playerBottomSheet
        Toast.makeText(context, R.string.refreshing_wait, Toast.LENGTH_SHORT).show()
        // 先重讀一次（跟上游「快速重新整理」一樣），不用等系統掃描就看得到結果
        activity.updateLibrary {}
        // 阿梓音樂 azu12：CUE 分軌資料夾也重找一次（有變才會讓曲庫再讀一次）
        org.akanework.gramophone.azu.AzuCueIndex.rescan(context, force = true)
        CoroutineScope(Dispatchers.Default).launch {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                SdScanner.scanEverything(context, 5000) { progress ->
                    if (progress.step != SdScanner.SimpleProgress.Step.DONE) {
                        val str = if (progress.percentage == null)
                            context.getString(R.string.refreshing_wait)
                        else context.getString(
                            R.string.still_refreshing,
                            progress.step.ordinal,
                            SdScanner.SimpleProgress.Step.DONE.ordinal - 1,
                            "${progress.percentage}%"
                        )
                        CoroutineScope(Dispatchers.Main).launch {
                            Toast.makeText(context, str, Toast.LENGTH_SHORT).show()
                        }
                        return@scanEverything
                    }
                    activity.updateLibrary(false) {
                        showRefreshDoneSnackBar(
                            playerLayout,
                            runBlocking { activity.reader.songListFlow.first().size })
                    }
                }
            } else {
                val job = launch(Dispatchers.IO) {
                    MediaStoreCompat.scanEverything(context)
                }
                while (!job.isCompleted) {
                    delay(5000)
                    if (job.isCompleted) break
                    CoroutineScope(Dispatchers.Main).launch {
                        Toast.makeText(context, context.getString(
                            R.string.refreshing_wait),
                            Toast.LENGTH_SHORT).show()
                    }
                }
                withContext(Dispatchers.Main) {
                    activity.updateLibrary(false) {
                        showRefreshDoneSnackBar(
                            playerLayout,
                            runBlocking { activity.reader.songListFlow.first().size })
                    }
                }
            }
        }
    }

    private fun showRefreshDoneSnackBar(playerLayout: PlayerBottomSheet, count: Int) {
        val view = view
        if (view == null) return
        val snackBar =
            Snackbar.make(
                view,
                getString(
                    R.string.azu_rescan_done,
                    count,
                ),
                Snackbar.LENGTH_LONG,
            )
        snackBar.setAction(R.string.dismiss) {
            snackBar.dismiss()
        }

        /*
		 * Let's override snack bar's color here so it would
		 * adapt dark mode.
		 */
        snackBar.setBackgroundTint(
            MaterialColors.getColor(
                snackBar.view,
                com.google.android.material.R.attr.colorSurface,
            ),
        )
        snackBar.setActionTextColor(
            MaterialColors.getColor(
                snackBar.view,
                androidx.appcompat.R.attr.colorPrimary,
            ),
        )
        snackBar.setTextColor(
            MaterialColors.getColor(
                snackBar.view,
                com.google.android.material.R.attr.colorOnSurface,
            ),
        )

        // Set an anchor for snack bar.
        if (playerLayout.visible && playerLayout.actuallyVisible)
            snackBar.anchorView = playerLayout
        else if (needsManualSnackBarInset()) {
            val activity = requireActivity() as MainActivity
            // snack bar only implements proper insets handling for Q+
            snackBar.view.updateMargin {
                val i = ViewCompat.getRootWindowInsets(activity.window.decorView)
                if (i != null) {
                    bottom += i.clone()
                        .getInsets(WindowInsetsCompat.Type.systemBars()).bottom
                }
            }
        }
        snackBar.show()
    }
}
