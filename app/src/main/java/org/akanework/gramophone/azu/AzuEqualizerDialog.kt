/*
 *     阿梓音樂 azu11：內建等化器的畫面（對話框）。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import org.akanework.gramophone.R
import java.util.Locale

object AzuEqualizerDialog {

    fun presetName(context: Context, id: String): String = context.getString(
        when (id) {
            "flat" -> R.string.azu_eq_preset_flat
            "bass" -> R.string.azu_eq_preset_bass
            "treble" -> R.string.azu_eq_preset_treble
            "vocal" -> R.string.azu_eq_preset_vocal
            "pop" -> R.string.azu_eq_preset_pop
            "rock" -> R.string.azu_eq_preset_rock
            "classical" -> R.string.azu_eq_preset_classical
            "jazz" -> R.string.azu_eq_preset_jazz
            else -> R.string.azu_eq_custom
        }
    )

    /** 設定頁那一行的說明：關閉，或目前用哪個組合。 */
    fun summary(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(AzuEq.PREF_ENABLED, false)) return context.getString(R.string.azu_eq_off)
        return presetName(context, AzuEq.presetIdOf(AzuEq.parseGains(prefs.getString(AzuEq.PREF_GAINS, null))))
    }

    fun bandLabel(hz: Int): String =
        if (hz >= 1000) {
            val k = hz / 1000.0
            (if (k == Math.floor(k)) k.toInt().toString() else String.format(Locale.ROOT, "%.1f", k)) + " kHz"
        } else "$hz Hz"

    private fun valueText(context: Context, db: Int) =
        if (db == 0) "0 dB" else context.getString(R.string.azu_eq_band_value, db)

    /** 手機（或裝的 App）有沒有系統等化器畫面。 */
    fun systemEqIntent(context: Context, audioSessionId: Int?): Intent =
        Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            if (audioSessionId != null) putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        }

    fun hasSystemEq(context: Context): Boolean =
        systemEqIntent(context, null).resolveActivity(context.packageManager) != null

    /**
     * 打開等化器。[openSystemEq] 不是 null 時多一顆「手機內建的等化器」。
     * 開關、組合、滑桿一動就存檔，播放服務收到設定變更會即時套用。
     */
    fun show(activity: Activity, openSystemEq: (() -> Unit)?, onClosed: (() -> Unit)? = null): AlertDialog {
        val ctx = activity
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val gains = AzuEq.parseGains(prefs.getString(AzuEq.PREF_GAINS, null))
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val enable = MaterialSwitch(ctx).apply {
            text = ctx.getString(R.string.azu_eq_enable)
            isChecked = prefs.getBoolean(AzuEq.PREF_ENABLED, false)
            textSize = 16f
        }
        root.addView(enable, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.azu_eq_enable_summary)
            alpha = 0.75f
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        })

        val chips = ChipGroup(ctx).apply {
            isSingleSelection = true
            isSelectionRequired = true
            isSingleLine = true
        }
        val chipScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        root.addView(chipScroll)
        val chipById = LinkedHashMap<String, Chip>()
        for (id in AzuEq.PRESETS.map { it.id } + AzuEq.CUSTOM) {
            val chip = Chip(ctx).apply {
                text = presetName(ctx, id)
                isCheckable = true
                // 「自訂」只是顯示目前狀態，自己按不會改東西
                isClickable = id != AzuEq.CUSTOM
            }
            chipById[id] = chip
            chips.addView(chip)
        }

        val sliders = ArrayList<Slider>()
        val values = ArrayList<TextView>()
        val bands = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        for ((i, hz) in AzuEq.BANDS_HZ.withIndex()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(ctx).apply {
                text = bandLabel(hz)
                textSize = 13f
            }, LinearLayout.LayoutParams(dp(60), WRAP_CONTENT))
            val slider = Slider(ctx).apply {
                valueFrom = AzuEq.MIN_DB.toFloat()
                valueTo = AzuEq.MAX_DB.toFloat()
                stepSize = 1f
                // 從中間（0 dB）往兩邊長，一看就知道是加還是減。
                // 一定要在設 value 之前：setCentered 會把值重設回正中間
                isCentered = true
                value = gains[i].toFloat()
                @Suppress("DEPRECATION")
                isTickVisible = false
                setLabelFormatter { valueText(ctx, it.toInt()) }
                contentDescription = bandLabel(hz)
            }
            row.addView(slider, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val v = TextView(ctx).apply {
                text = valueText(ctx, gains[i])
                textSize = 13f
                gravity = Gravity.END
            }
            row.addView(v, LinearLayout.LayoutParams(dp(56), WRAP_CONTENT))
            sliders += slider
            values += v
            bands.addView(row)
        }
        root.addView(bands)
        // 手機本身的等化器放在內容最下面（放按鈕列會擠成三排）
        var dialogRef: AlertDialog? = null
        if (openSystemEq != null) {
            root.addView(com.google.android.material.button.MaterialButton(
                ctx, null, androidx.appcompat.R.attr.borderlessButtonStyle
            ).apply {
                text = ctx.getString(R.string.azu_eq_system)
                setOnClickListener {
                    dialogRef?.dismiss()
                    openSystemEq()
                }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.START })
        }

        fun syncChips() {
            val chip = chipById[AzuEq.presetIdOf(gains)] ?: return
            chip.isChecked = true
            // 選到的那顆捲進畫面（「自訂」在最右邊，不捲看不到）
            chip.post {
                val left = chip.left - dp(8)
                val right = chip.right + dp(8) - chipScroll.width
                if (chipScroll.scrollX > left) chipScroll.smoothScrollTo(left, 0)
                else if (chipScroll.scrollX < right) chipScroll.smoothScrollTo(right, 0)
            }
        }
        fun syncEnabledLook() {
            bands.alpha = if (enable.isChecked) 1f else 0.5f
        }
        fun save() = prefs.edit { putString(AzuEq.PREF_GAINS, AzuEq.formatGains(gains)) }
        // 動了滑桿或選了組合，就當作要用：自動打開開關
        fun turnOn() {
            if (!enable.isChecked) enable.isChecked = true
        }
        fun setAll(g: IntArray) {
            for (i in gains.indices) {
                gains[i] = g[i]
                sliders[i].value = g[i].toFloat()
                values[i].text = valueText(ctx, g[i])
            }
            save()
            syncChips()
        }

        enable.setOnCheckedChangeListener { _, checked ->
            prefs.edit { putBoolean(AzuEq.PREF_ENABLED, checked) }
            syncEnabledLook()
        }
        for ((i, slider) in sliders.withIndex()) {
            slider.addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                gains[i] = value.toInt()
                values[i].text = valueText(ctx, gains[i])
                save()
                syncChips()
                turnOn()
            }
        }
        for (preset in AzuEq.PRESETS) {
            chipById[preset.id]!!.setOnClickListener {
                setAll(preset.gains)
                turnOn()
            }
        }
        syncChips()
        syncEnabledLook()

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.azu_eq_title)
            .setView(ScrollView(ctx).apply { addView(root) })
            .setPositiveButton(R.string.azu_eq_done, null)
            .setNeutralButton(R.string.azu_eq_reset, null)
            .setOnDismissListener { onClosed?.invoke() }
            .show()
        dialogRef = dialog
        // 「全部歸零」按了不要關掉對話框
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            setAll(IntArray(gains.size))
        }
        return dialog
    }
}
