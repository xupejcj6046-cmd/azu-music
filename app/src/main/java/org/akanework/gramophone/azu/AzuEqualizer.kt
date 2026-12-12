/*
 *     阿梓音樂 azu11：內建等化器（手機沒有系統等化器也能用）。GPL-3.0-or-later。
 */

package org.akanework.gramophone.azu

import android.content.SharedPreferences
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** 頻段、預設組合、存檔格式。不碰 Android，方便用 JVM 測試。 */
object AzuEq {
    /** 五段，跟 Android 系統等化器常見的五段一樣，使用者比較熟 */
    val BANDS_HZ = intArrayOf(60, 230, 910, 3600, 14000)
    const val MIN_DB = -12
    const val MAX_DB = 12

    const val PREF_ENABLED = "azu_eq_enabled"
    const val PREF_GAINS = "azu_eq_gains"
    const val CUSTOM = "custom"

    class Preset(val id: String, val gains: IntArray)

    /** 第一個一定是「平直」（全部 0）。名稱在 azu_strings 的 azu_eq_preset_<id>。 */
    val PRESETS = listOf(
        Preset("flat", intArrayOf(0, 0, 0, 0, 0)),
        Preset("bass", intArrayOf(6, 4, 0, 0, 0)),
        Preset("treble", intArrayOf(0, 0, 0, 3, 6)),
        Preset("vocal", intArrayOf(-2, -1, 3, 3, 0)),
        Preset("pop", intArrayOf(-1, 2, 4, 2, -1)),
        Preset("rock", intArrayOf(4, 2, -2, 2, 4)),
        Preset("classical", intArrayOf(3, 1, -1, 1, 3)),
        Preset("jazz", intArrayOf(3, 2, -1, 1, 2)),
    )

    /** 存成「6,-3,0,2,-12」；壞掉的整筆當平直，單格壞掉當 0，超出範圍夾回 ±12。 */
    fun parseGains(s: String?): IntArray {
        val flat = IntArray(BANDS_HZ.size)
        if (s.isNullOrBlank()) return flat
        val parts = s.split(',')
        if (parts.size != BANDS_HZ.size) return flat
        return IntArray(BANDS_HZ.size) { i ->
            (parts[i].trim().toIntOrNull() ?: 0).coerceIn(MIN_DB, MAX_DB)
        }
    }

    fun formatGains(g: IntArray): String = g.joinToString(",") { it.coerceIn(MIN_DB, MAX_DB).toString() }

    fun presetIdOf(g: IntArray): String = PRESETS.firstOrNull { it.gains.contentEquals(g) }?.id ?: CUSTOM

    fun isFlat(g: IntArray) = g.all { it == 0 }

    /** 開著而且不是全部 0 才回傳；關掉或平直回 null（處理器整段不碰，聲音位元不變）。 */
    fun readGains(prefs: SharedPreferences): IntArray? {
        if (!prefs.getBoolean(PREF_ENABLED, false)) return null
        val g = parseGains(prefs.getString(PREF_GAINS, null))
        return if (isFlat(g)) null else g
    }
}

/**
 * 五段雙二階峰值濾波器（RBJ 公式，Q 0.9，大約涵蓋到隔壁頻段的一半）。
 * 每個聲道各自保留狀態；[update] 換增益時只換係數、不清狀態，拉滑桿不會喀一聲。
 */
class AzuEqFilter(
    val sampleRate: Int,
    private val channels: Int,
    gainsDb: IntArray,
    private val autoPreamp: Boolean = true,
) {
    private val n = AzuEq.BANDS_HZ.size
    private companion object { const val Q = 0.9 }
    // 係數：b0 b1 b2 a1 a2（已除以 a0）
    private val coef = Array(n) { DoubleArray(5) }
    private val active = BooleanArray(n)
    // 狀態：每聲道每段 x1 x2 y1 y2
    private val state = Array(channels) { Array(n) { DoubleArray(4) } }
    // 整體音量倍率：preamp 是目前值，每個取樣往 preampTarget 走一小步（20 毫秒走完），換組合不會「啪」一聲
    private var preamp = 1.0
    private var preampTarget = 1.0
    private var preampStep = 0.0
    private val rampFrames = maxOf(1, sampleRate / 50)
    private var firstUpdate = true
    var gains: IntArray = gainsDb.copyOf()
        private set
    /** 五段疊起來後，整條曲線最高的地方加了幾 dB（相鄰頻段一起調高會疊得比單段高） */
    var peakDb = 0.0
        private set
    /** 自動降低的整體音量（dB，0 或負數） */
    var preampDb = 0.0
        private set

    init {
        update(gainsDb)
    }

    fun update(gainsDb: IntArray) {
        gains = gainsDb.copyOf()
        for (i in 0 until n) {
            val f0 = AzuEq.BANDS_HZ[i].toDouble()
            val g = gainsDb.getOrElse(i) { 0 }
            // 0 dB 不用算；頻率太接近取樣率一半時公式會壞，跳過那一段
            active[i] = g != 0 && f0 < sampleRate * 0.45
            if (!active[i]) continue
            design(coef[i], f0, g.toDouble())
        }
        // 照實際曲線找最高點，整體降那麼多（多留 0.1 dB），任何頻率都不會比原本大聲
        peakDb = measurePeakDb()
        preampDb = if (autoPreamp && peakDb > 0) -(peakDb + 0.1) else 0.0
        preampTarget = 10.0.pow(preampDb / 20.0)
        if (firstUpdate) {
            // 剛建立時直接到位（這時還沒有聲音在播）
            preamp = preampTarget
            firstUpdate = false
        }
        preampStep = (preampTarget - preamp) / rampFrames
    }

    /** 在 20 Hz 到取樣率一半之間取 240 個點（對數間隔）算整條曲線，回傳最高點的 dB。 */
    private fun measurePeakDb(): Double {
        if (active.none { it }) return 0.0
        val lo = log10(20.0)
        val hi = log10(minOf(20000.0, sampleRate * 0.49))
        var peak = 0.0
        val steps = 240
        for (k in 0..steps) {
            val f = 10.0.pow(lo + (hi - lo) * k / steps)
            val w = 2 * PI * f / sampleRate
            val c1 = cos(w); val s1 = sin(w)
            val c2 = cos(2 * w); val s2 = sin(2 * w)
            var db = 0.0
            for (i in 0 until n) {
                if (!active[i]) continue
                val c = coef[i]
                // H(e^jw) = (b0 + b1 e^-jw + b2 e^-2jw) / (1 + a1 e^-jw + a2 e^-2jw)
                val nr = c[0] + c[1] * c1 + c[2] * c2
                val ni = -(c[1] * s1 + c[2] * s2)
                val dr = 1 + c[3] * c1 + c[4] * c2
                val di = -(c[3] * s1 + c[4] * s2)
                db += 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
            }
            if (db > peak) peak = db
        }
        return peak
    }

    private fun design(c: DoubleArray, f0: Double, db: Double) {
        // 五段都用峰值濾波器：滑桿標 60 Hz 就是在 60 Hz 加滿（架型濾波器在標示頻率只有一半）
        val a = 10.0.pow(db / 40.0)
        val w0 = 2 * PI * f0 / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2 * Q)
        val a0 = 1 + alpha / a
        c[0] = (1 + alpha * a) / a0
        c[1] = (-2 * cw) / a0
        c[2] = (1 - alpha * a) / a0
        c[3] = (-2 * cw) / a0
        c[4] = (1 - alpha / a) / a0
    }

    /** 處理一個樣本（ch 是第幾聲道）。 */
    fun process(ch: Int, input: Double): Double {
        // 每一格（frame）只在第 0 聲道走一步，立體聲兩邊用同一個倍率
        if (ch == 0 && preamp != preampTarget) {
            preamp += preampStep
            if ((preampStep > 0 && preamp >= preampTarget) || (preampStep < 0 && preamp <= preampTarget)) {
                preamp = preampTarget
            }
        }
        var x = input * preamp
        val st = state[ch]
        for (i in 0 until n) {
            if (!active[i]) continue
            val c = coef[i]
            val s = st[i]
            var y = c[0] * x + c[1] * s[0] + c[2] * s[1] - c[3] * s[2] - c[4] * s[3]
            // 安靜時尾巴會衰減到極小的數，有些手機算這種數很慢，直接歸零
            if (y > -1e-20 && y < 1e-20) y = 0.0
            s[1] = s[0]; s[0] = x
            s[3] = s[2]; s[2] = y
            x = y
        }
        return x
    }

    /** 換歌、拖進度時清掉殘留，免得上一段的尾巴帶進來。 */
    fun reset() {
        for (ch in state) for (s in ch) s.fill(0.0)
    }
}
