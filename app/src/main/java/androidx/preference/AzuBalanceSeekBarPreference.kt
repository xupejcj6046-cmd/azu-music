package androidx.preference

import android.content.Context
import android.util.AttributeSet
import org.akanework.gramophone.R
import org.akanework.gramophone.azu.AzuAudioFx

/** 阿梓音樂 azu9：左右平衡滑桿，旁邊顯示「置中／偏左 30／偏右 30」而不是 0～200 */
class AzuBalanceSeekBarPreference(
    context: Context, attrs: AttributeSet?
) : DecibelSeekBarPreference(context, attrs) {
    override fun getText(value: Int): String {
        val off = AzuAudioFx.offset(value)
        return when {
            off < 0 -> context.getString(R.string.azu_balance_left, -off)
            off > 0 -> context.getString(R.string.azu_balance_right, off)
            else -> context.getString(R.string.azu_balance_center)
        }
    }
}
