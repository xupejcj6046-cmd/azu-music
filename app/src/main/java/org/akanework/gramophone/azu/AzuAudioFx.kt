package org.akanework.gramophone.azu

import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * 阿梓音樂 azu9：左右聲道平衡、單聲道；azu11：內建等化器（先等化，再做單聲道和平衡）。
 *
 * 做法：在播放器的音訊處理鏈（AudioProcessor）裡直接改 PCM 樣本。
 * 處理器對「立體聲＋支援的格式」永遠是開著的（不改格式），設定只是換掉一組數字，
 * 所以播放中拉滑桿會即時生效，不用重新準備播放器。
 */
object AzuAudioFx {
    /** 平衡：0～200，100＝置中；0＝只剩左邊、200＝只剩右邊（存正數，避開滑桿負數的問題） */
    const val PREF_BALANCE = "azu_balance"
    const val PREF_MONO = "azu_mono"
    const val BALANCE_CENTER = 100
    const val BALANCE_MAX = 200

    /** 一組處理參數（不可變，換設定就整組換掉，處理執行緒讀到的永遠是完整的一組） */
    class Params(
        val mono: Boolean, val gainLeft: Float, val gainRight: Float,
        /** 等化器五段增益（dB）；關掉或全部 0 時是 null */
        val eqGains: IntArray? = null,
    ) {
        val neutral: Boolean get() = !mono && gainLeft == 1f && gainRight == 1f && eqGains == null

        companion object {
            val NEUTRAL = Params(false, 1f, 1f)
        }
    }

    /**
     * 平衡值 → 左右音量倍數。往右拉時左邊漸小、右邊維持原音量（反之亦然），
     * 拉到底就只剩一邊。置中時兩邊都是 1，聲音跟沒開一樣。
     */
    fun gains(balance: Int): FloatArray {
        val b = (balance.coerceIn(0, BALANCE_MAX) - BALANCE_CENTER) / BALANCE_CENTER.toFloat()
        val left = if (b > 0f) 1f - b else 1f
        val right = if (b < 0f) 1f + b else 1f
        return floatArrayOf(left, right)
    }

    fun params(balance: Int, mono: Boolean, eqGains: IntArray? = null): Params {
        val g = gains(balance)
        val eq = eqGains?.takeUnless { AzuEq.isFlat(it) }?.copyOf()
        return Params(mono, g[0], g[1], eq)
    }

    fun readParams(prefs: SharedPreferences): Params = params(
        prefs.getInt(PREF_BALANCE, BALANCE_CENTER),
        prefs.getBoolean(PREF_MONO, false),
        AzuEq.readGains(prefs),
    )

    /** 滑桿旁邊顯示的字：-100～100 的偏移量（負＝偏左），0＝置中 */
    fun offset(balance: Int): Int = balance.coerceIn(0, BALANCE_MAX) - BALANCE_CENTER

    fun isSupportedEncoding(encoding: Int): Boolean = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT,
        C.ENCODING_PCM_FLOAT -> true
        else -> false
    }

    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> throw IllegalArgumentException("unsupported encoding $encoding")
    }

    // 樣本一律用 Double 算：32 bit 整數超過 2^24 時 Float 會失真，Double 可以完整表示
    private fun readSample(buf: ByteBuffer, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> buf.getShort().toDouble()
        C.ENCODING_PCM_24BIT -> {
            // 小端序 3 bytes，帶正負號
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt()
            ((b2 shl 16) or (b1 shl 8) or b0).toDouble()
        }
        C.ENCODING_PCM_32BIT -> buf.getInt().toDouble()
        C.ENCODING_PCM_FLOAT -> buf.getFloat().toDouble()
        else -> throw IllegalArgumentException("unsupported encoding $encoding")
    }

    private fun writeSample(buf: ByteBuffer, encoding: Int, v: Double) {
        when (encoding) {
            C.ENCODING_PCM_16BIT ->
                buf.putShort(Math.round(v).coerceIn(-32768L, 32767L).toInt().toShort())
            C.ENCODING_PCM_24BIT -> {
                val i = Math.round(v).coerceIn(-8388608L, 8388607L).toInt()
                buf.put((i and 0xFF).toByte())
                buf.put(((i shr 8) and 0xFF).toByte())
                buf.put(((i shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT ->
                buf.putInt(Math.round(v).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
            C.ENCODING_PCM_FLOAT -> buf.putFloat(v.toFloat())
            else -> throw IllegalArgumentException("unsupported encoding $encoding")
        }
    }

    /** 輸入幾聲道 → 輸出幾聲道；單聲道拆成左右兩邊（才能調平衡），多聲道不處理回 -1 */
    fun outputChannels(inputChannels: Int): Int = when (inputChannels) {
        1, 2 -> 2
        else -> -1
    }

    /**
     * 把 input 裡完整的樣本處理後寫進 output（同格式）。
     * 立體聲：同長度；單聲道：每個樣本複製成左右兩個（output 要兩倍大）再處理。
     * 中性設定的立體聲直接整塊複製。input 讀完 position 會到 limit。
     */
    fun process(
        input: ByteBuffer, output: ByteBuffer, encoding: Int, channels: Int, p: Params,
        eq: AzuEqFilter? = null,
    ) {
        if (channels == 2 && p.neutral) {
            output.put(input)
            return
        }
        if (channels != 1 && channels != 2) {
            output.put(input)
            return
        }
        val sampleBytes = bytesPerSample(encoding)
        val frameBytes = sampleBytes * channels
        while (input.remaining() >= frameBytes) {
            var l = readSample(input, encoding)
            var r = if (channels == 2) readSample(input, encoding) else l
            if (eq != null && p.eqGains != null) {
                if (channels == 2) {
                    l = eq.process(0, l)
                    r = eq.process(1, r)
                } else {
                    // 單聲道只算一次，兩邊一樣
                    l = eq.process(0, l)
                    r = l
                }
            }
            var outL = l
            var outR = r
            if (p.mono && channels == 2) {
                val m = (l + r) * 0.5
                outL = m
                outR = m
            }
            // 倍數是 1 就不乘，保證原樣（單聲道檔拆成兩聲道時位元完全不變）
            writeSample(output, encoding, if (p.gainLeft == 1f) outL else outL * p.gainLeft)
            writeSample(output, encoding, if (p.gainRight == 1f) outR else outR * p.gainRight)
        }
        // 不完整的尾巴（正常不會有）丟掉：聲道數變了不能原樣帶過
        input.position(input.limit())
    }
}

/**
 * 放進播放器音訊處理鏈的處理器：單聲道、立體聲的 PCM 一律開著（單聲道會變成立體聲輸出），
 * 設定換 [params] 即時生效。
 */
class AzuAudioFxProcessor : BaseAudioProcessor() {
    @Volatile
    var params: AzuAudioFx.Params = AzuAudioFx.Params.NEUTRAL

    // 只在音訊執行緒用：等化器濾波器（跟著取樣率建立，換增益只換係數）
    private var eq: AzuEqFilter? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val outChannels = AzuAudioFx.outputChannels(inputAudioFormat.channelCount)
        if (outChannels < 0 || !AzuAudioFx.isSupportedEncoding(inputAudioFormat.encoding)) {
            android.util.Log.i(TAG, "inactive for $inputAudioFormat")
            return AudioProcessor.AudioFormat.NOT_SET
        }
        android.util.Log.i(TAG, "active for $inputAudioFormat")
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, outChannels, inputAudioFormat.encoding)
    }

    companion object {
        private const val TAG = "AzuAudioFx"
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size / inputAudioFormat.channelCount * outputAudioFormat.channelCount)
        val p = params
        val gains = p.eqGains
        // 關掉時把濾波器丟掉，下次打開從乾淨的狀態開始
        val filter = if (gains == null) { eq = null; null } else {
            val cur = eq
            if (cur == null) {
                AzuEqFilter(inputAudioFormat.sampleRate, 2, gains).also { eq = it }
            } else {
                if (!cur.gains.contentEquals(gains)) cur.update(gains)
                cur
            }
        }
        AzuAudioFx.process(
            inputBuffer, out, inputAudioFormat.encoding,
            inputAudioFormat.channelCount, p, filter
        )
        out.flip()
    }

    // 換取樣率或格式時重建；拖進度／換歌時清掉濾波器殘留
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val cur = eq
        if (cur != null && cur.sampleRate != inputAudioFormat.sampleRate) eq = null else cur?.reset()
    }

    override fun onReset() {
        eq = null
    }
}
