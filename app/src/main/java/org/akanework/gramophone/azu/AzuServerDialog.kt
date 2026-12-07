/*
 *     阿梓音樂：設定串流伺服器（Navidrome／Subsonic）的對話框。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import android.content.Context
import android.text.InputType
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R

object AzuServerDialog {

    fun show(context: Context, scope: LifecycleCoroutineScope) {
        val old = AzuSubsonic.config(context)
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(hint: Int, type: Int, value: String?): TextInputEditText {
            val layout = TextInputLayout(context)
            val edit = TextInputEditText(layout.context).apply {
                // 先 setSingleLine 再設 inputType：反過來的話密碼遮罩會被蓋掉、密碼變成明碼顯示
                setSingleLine()
                inputType = type
                setText(value ?: "")
            }
            layout.hint = context.getString(hint)
            layout.addView(edit)
            box.addView(layout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val url = field(R.string.azu_server_url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, old?.baseUrl)
        val user = field(R.string.azu_server_user, InputType.TYPE_CLASS_TEXT, old?.user)
        val pass = field(R.string.azu_server_password, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, null)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.azu_server_title)
            .setMessage(R.string.azu_server_explain)
            .setView(box)
            .setPositiveButton(R.string.azu_server_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .apply {
                if (old != null) setNeutralButton(R.string.azu_server_remove) { _, _ ->
                    AzuSubsonic.clear(context)
                    Toast.makeText(context, R.string.azu_server_removed, Toast.LENGTH_SHORT).show()
                }
            }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val u = url.text?.toString().orEmpty()
                val n = user.text?.toString().orEmpty()
                val p = pass.text?.toString().orEmpty()
                if (u.isBlank() || n.isBlank() || p.isEmpty()) {
                    Toast.makeText(context, R.string.azu_server_fill_all, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val cfg = AzuSubsonic.makeConfig(u, n, p, old?.maxBitrate ?: 0)
                it.isEnabled = false
                scope.launch {
                    val err = withContext(Dispatchers.IO) { AzuSubsonic.ping(cfg) }
                    it.isEnabled = true
                    if (err == null) {
                        AzuSubsonic.save(context, cfg)
                        AzuSubsonic.refresh(context)
                        Toast.makeText(context, R.string.azu_server_ok, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    } else {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }
}
