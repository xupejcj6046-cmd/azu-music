package org.akanework.gramophone

import androidx.media3.common.C
import org.akanework.gramophone.azu.AzuAudioFx
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 阿梓音樂 azu9：左右平衡、單聲道（純 JVM，不用 Robolectric） */
class AzuAudioFxTest {

    private fun buf(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())

    private fun run16(samples: ShortArray, p: AzuAudioFx.Params, channels: Int = 2): ShortArray {
        val inp = buf(samples.size * 2)
        samples.forEach { inp.putShort(it) }
        inp.flip()
        val out = buf(samples.size * 2)
        AzuAudioFx.process(inp, out, C.ENCODING_PCM_16BIT, channels, p)
        assertFalse("input 要讀完", inp.hasRemaining())
        out.flip()
        return ShortArray(samples.size) { out.getShort() }
    }

    @Test
    fun centerIsNeutral() {
        val p = AzuAudioFx.params(AzuAudioFx.BALANCE_CENTER, false)
        assertTrue(p.neutral)
        val s = shortArrayOf(1000, -2000, 32767, -32768)
        assertArrayEquals(s, run16(s, p))
    }

    @Test
    fun balanceFadesOtherSide() {
        // 往右 50：左邊剩一半、右邊不變
        assertArrayEquals(floatArrayOf(0.5f, 1f), AzuAudioFx.gains(150), 1e-6f)
        // 往左 30：右邊剩 0.7
        assertArrayEquals(floatArrayOf(1f, 0.7f), AzuAudioFx.gains(70), 1e-6f)
        // 拉到底只剩一邊；超出範圍會被夾住
        assertArrayEquals(floatArrayOf(1f, 0f), AzuAudioFx.gains(-5), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 1f), AzuAudioFx.gains(999), 1e-6f)
        val out = run16(shortArrayOf(1000, 1000, -1000, -1000), AzuAudioFx.params(150, false))
        assertArrayEquals(shortArrayOf(500, 1000, -500, -1000), out)
    }

    @Test
    fun monoMixesBothChannels() {
        val out = run16(shortArrayOf(1000, 0, 32767, 32767, -32768, -32768),
            AzuAudioFx.params(AzuAudioFx.BALANCE_CENTER, true))
        // 滿刻度相加也不會溢位翻成負數
        assertArrayEquals(shortArrayOf(500, 500, 32767, 32767, -32768, -32768), out)
    }

    @Test
    fun monoThenBalance() {
        // 單聲道＋只聽右邊（例如單耳戴耳機）：右邊拿到左右混合
        val out = run16(shortArrayOf(2000, 0), AzuAudioFx.params(200, true))
        assertArrayEquals(shortArrayOf(0, 1000), out)
    }

    @Test
    fun monoSourceIsSplitToStereoThenBalanced() {
        // 單聲道的檔案也要能調左右：一個樣本變成左右兩個，再套平衡
        assertEquals(2, AzuAudioFx.outputChannels(1))
        assertEquals(2, AzuAudioFx.outputChannels(2))
        assertEquals(-1, AzuAudioFx.outputChannels(6)) // 5.1 等多聲道不處理
        val inp = buf(4).putShort(1000).putShort(-2000).also { it.flip() }
        val out = buf(8)
        AzuAudioFx.process(inp, out, C.ENCODING_PCM_16BIT, 1, AzuAudioFx.params(150, false))
        out.flip()
        assertArrayEquals(shortArrayOf(500, 1000, -1000, -2000), ShortArray(4) { out.getShort() })
        // 中性設定也一樣要拆成兩聲道（格式在開始播時就定了，播放中才能即時調）
        val inp2 = buf(2).putShort(123).also { it.flip() }
        val out2 = buf(4)
        AzuAudioFx.process(inp2, out2, C.ENCODING_PCM_16BIT, 1, AzuAudioFx.Params.NEUTRAL)
        out2.flip()
        assertArrayEquals(shortArrayOf(123, 123), ShortArray(2) { out2.getShort() })
    }

    @Test
    fun floatAnd24And32Bit() {
        val p = AzuAudioFx.params(150, true)
        // float
        val fin = buf(8).putFloat(0.8f).putFloat(0.2f).also { it.flip() }
        val fout = buf(8)
        AzuAudioFx.process(fin, fout, C.ENCODING_PCM_FLOAT, 2, p)
        fout.flip()
        assertEquals(0.25f, fout.getFloat(), 1e-6f)
        assertEquals(0.5f, fout.getFloat(), 1e-6f)

        // 24 bit 小端序：左 -4000000、右 0 → 單聲道 -2000000，左邊再 ×0.5
        val i24 = buf(6)
        fun put24(v: Int) { i24.put((v and 0xFF).toByte()); i24.put((v shr 8 and 0xFF).toByte()); i24.put((v shr 16 and 0xFF).toByte()) }
        put24(-4000000); put24(0); i24.flip()
        val o24 = buf(6)
        AzuAudioFx.process(i24, o24, C.ENCODING_PCM_24BIT, 2, p)
        o24.flip()
        fun get24(): Int { val b0 = o24.get().toInt() and 0xFF; val b1 = o24.get().toInt() and 0xFF; val b2 = o24.get().toInt(); return (b2 shl 16) or (b1 shl 8) or b0 }
        assertEquals(-1000000, get24())
        assertEquals(-2000000, get24())

        // 32 bit 滿刻度不會翻號（單聲道混音後還是滿刻度）
        val i32 = buf(8).putInt(Int.MAX_VALUE).putInt(Int.MAX_VALUE).also { it.flip() }
        val o32 = buf(8)
        AzuAudioFx.process(i32, o32, C.ENCODING_PCM_32BIT, 2, AzuAudioFx.params(100, true))
        o32.flip()
        assertEquals(Int.MAX_VALUE, o32.getInt())
        assertEquals(Int.MAX_VALUE, o32.getInt())
    }

    @Test
    fun thirtyTwoBitKeepsLowBits() {
        // 超過 2^24 的整數用 Float 會失真；單聲道檔拆成兩聲道時要一模一樣
        val v = (1 shl 24) + 1
        val inp = buf(8).putInt(v).putInt(-v - 2).also { it.flip() }
        val out = buf(16)
        AzuAudioFx.process(inp, out, C.ENCODING_PCM_32BIT, 1, AzuAudioFx.Params.NEUTRAL)
        out.flip()
        assertArrayEquals(intArrayOf(v, v, -v - 2, -v - 2), IntArray(4) { out.getInt() })
        // 立體聲混成單聲道：(a+b)/2 精確
        val a = 1_000_000_001; val b = 999_999_999
        val inp2 = buf(8).putInt(a).putInt(b).also { it.flip() }
        val out2 = buf(8)
        AzuAudioFx.process(inp2, out2, C.ENCODING_PCM_32BIT, 2, AzuAudioFx.params(100, true))
        out2.flip()
        assertEquals(1_000_000_000, out2.getInt())
        assertEquals(1_000_000_000, out2.getInt())
    }

    @Test
    fun supportedEncodings() {
        assertTrue(AzuAudioFx.isSupportedEncoding(C.ENCODING_PCM_16BIT))
        assertTrue(AzuAudioFx.isSupportedEncoding(C.ENCODING_PCM_FLOAT))
        assertFalse(AzuAudioFx.isSupportedEncoding(C.ENCODING_PCM_8BIT))
        assertFalse(AzuAudioFx.isSupportedEncoding(C.ENCODING_PCM_16BIT_BIG_ENDIAN))
        assertEquals(-100, AzuAudioFx.offset(0))
        assertEquals(0, AzuAudioFx.offset(100))
    }
}
