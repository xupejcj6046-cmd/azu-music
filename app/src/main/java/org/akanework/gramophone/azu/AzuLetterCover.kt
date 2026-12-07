/*
 *     阿梓音樂：沒有封面時，用名稱第一個字＋底色當封面（取代一整排一樣的圓點圖示）。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable

class AzuLetterCover(name: String?) : Drawable() {

    companion object {
        // 低彩度、不刺眼的底色（避開亮青綠、霓虹色），白字都看得清楚
        private val COLORS = intArrayOf(
            0xFF8D6E63.toInt(), // 可可
            0xFF7E8A97.toInt(), // 灰藍
            0xFF9C7A8B.toInt(), // 乾燥玫瑰
            0xFF6F8A6E.toInt(), // 鼠尾草綠
            0xFFA0845C.toInt(), // 沙色
            0xFF7A7396.toInt(), // 灰紫
            0xFFB0715F.toInt(), // 磚紅
            0xFF5F7F8C.toInt(), // 石板藍
        )

        /** 第一個「字」：跳過空白、括號、數字編號這類符號；英文轉大寫；表情符號等兩個 char 的字整個拿。 */
        fun firstLetter(name: String?): String {
            if (name.isNullOrBlank()) return "♪"
            var i = 0
            while (i < name.length) {
                val cp = name.codePointAt(i)
                if (Character.isLetter(cp)) return String(Character.toChars(cp)).uppercase()
                i += Character.charCount(cp)
            }
            // 全部都是數字或符號（例如「1984」）就拿第一個非空白字
            val cp = name.trim().codePointAt(0)
            return String(Character.toChars(cp))
        }

        fun colorOf(name: String?): Int =
            COLORS[Math.floorMod((name ?: "").hashCode(), COLORS.size)]
    }

    private val letter = firstLetter(name)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colorOf(name) }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawRect(b, bg) // 圓角交給外面的卡片，這裡畫直角
        fg.textSize = b.height() * 0.46f
        val y = b.exactCenterY() - (fg.descent() + fg.ascent()) / 2
        canvas.drawText(letter, b.exactCenterX(), y, fg)
    }

    override fun setAlpha(alpha: Int) {
        bg.alpha = alpha
        fg.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bg.colorFilter = colorFilter
        fg.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
