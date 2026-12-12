package org.akanework.gramophone

import androidx.media3.common.C
import org.akanework.gramophone.azu.AzuAudioFx
import org.akanework.gramophone.azu.AzuEq
import org.akanework.gramophone.azu.AzuEqFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class AzuEqualizerTest {

    private val fs = 48000

    /** 把一段正弦波丟進濾波器，量穩定後的音量變化（dB）。 */
    private fun responseDb(filter: AzuEqFilter, freq: Double): Double {
        val n = fs // 1 秒
        var inSum = 0.0
        var outSum = 0.0
        for (i in 0 until n) {
            val x = sin(2 * PI * freq * i / fs) * 10000.0
            val y = filter.process(0, x)
            if (i > n / 2) { // 前半秒讓濾波器穩定
                inSum += x * x
                outSum += y * y
            }
        }
        return 10 * log10(outSum / inSum)
    }

    @Test
    fun presetsAreWithinRangeAndFlatIsZero() {
        assertTrue(AzuEq.PRESETS.isNotEmpty())
        assertEquals("flat", AzuEq.PRESETS.first().id)
        assertArrayEquals(IntArray(AzuEq.BANDS_HZ.size), AzuEq.PRESETS.first().gains)
        for (p in AzuEq.PRESETS) {
            assertEquals(p.id, AzuEq.BANDS_HZ.size, p.gains.size)
            assertTrue(p.id, p.gains.all { it in AzuEq.MIN_DB..AzuEq.MAX_DB })
        }
        assertEquals(AzuEq.PRESETS.size, AzuEq.PRESETS.map { it.id }.toSet().size)
    }

    @Test
    fun gainsSurviveSavingAndBadDataBecomesFlat() {
        val g = intArrayOf(6, -3, 0, 2, -12)
        assertArrayEquals(g, AzuEq.parseGains(AzuEq.formatGains(g)))
        val flat = IntArray(AzuEq.BANDS_HZ.size)
        assertArrayEquals(flat, AzuEq.parseGains(null))
        assertArrayEquals(flat, AzuEq.parseGains(""))
        assertArrayEquals(flat, AzuEq.parseGains("abc"))
        assertArrayEquals(flat, AzuEq.parseGains("1,2,3")) // 數量不對
        // 超出範圍的夾回 ±12；單一格壞掉當 0
        assertArrayEquals(intArrayOf(12, -12, 0, 0, 5), AzuEq.parseGains("99,-99,x,,5"))
    }

    @Test
    fun presetIdFollowsGains() {
        val rock = AzuEq.PRESETS.first { it.id == "rock" }
        assertEquals("rock", AzuEq.presetIdOf(rock.gains))
        assertEquals(AzuEq.CUSTOM, AzuEq.presetIdOf(intArrayOf(1, 1, 1, 1, 7)))
    }

    @Test
    fun eachBandBoostsItsOwnFrequency() {
        for ((i, hz) in AzuEq.BANDS_HZ.withIndex()) {
            val gains = IntArray(AzuEq.BANDS_HZ.size).also { it[i] = 9 }
            // 不加自動降音量，單純看頻段本身
            val f = AzuEqFilter(fs, 2, gains, autoPreamp = false)
            val db = responseDb(f, hz.toDouble())
            assertEquals("band $hz Hz", 9.0, db, 1.0)
        }
    }

    @Test
    fun cutIsACutAndFarFrequenciesStayAlmostUntouched() {
        val gains = intArrayOf(0, 0, -9, 0, 0) // 910 Hz 降 9 dB
        assertEquals(-9.0, responseDb(AzuEqFilter(fs, 2, gains, autoPreamp = false), 910.0), 1.0)
        assertEquals(0.0, responseDb(AzuEqFilter(fs, 2, gains, autoPreamp = false), 40.0), 1.0)
        assertEquals(0.0, responseDb(AzuEqFilter(fs, 2, gains, autoPreamp = false), 16000.0), 1.0)
    }

    @Test
    fun autoPreampKeepsTheBoostedBandAtAboutTheOriginalLevel() {
        val gains = intArrayOf(0, 0, 6, 0, 0)
        val f = AzuEqFilter(fs, 2, gains, autoPreamp = true)
        assertEquals(0.0, responseDb(f, 910.0), 1.0)
        assertEquals(-6.0, responseDb(AzuEqFilter(fs, 2, gains, autoPreamp = true), 60.0), 1.0)
    }

    /** 相鄰頻段一起加滿時，中間會疊得比單一頻段還高；自動降音量要照實際曲線算，任何頻率都不能超過原本音量。 */
    @Test
    fun overlappingBoostsStillNeverGoAboveTheOriginalLevel() {
        val all = intArrayOf(12, 12, 12, 12, 12)
        val f = AzuEqFilter(fs, 2, all, autoPreamp = false)
        assertTrue("peak ${f.peakDb}", f.peakDb > 12.5) // 確認真的會疊高
        for (hz in listOf(40.0, 60.0, 120.0, 230.0, 450.0, 910.0, 1800.0, 3600.0, 7000.0, 14000.0)) {
            val db = responseDb(AzuEqFilter(fs, 2, all, autoPreamp = true), hz)
            assertTrue("$hz Hz = $db dB", db <= 0.3)
        }
        val bass = AzuEqFilter(fs, 2, intArrayOf(6, 4, 0, 0, 0), autoPreamp = true)
        for (hz in listOf(40.0, 60.0, 100.0, 150.0, 230.0)) {
            val db = responseDb(AzuEqFilter(fs, 2, bass.gains, autoPreamp = true), hz)
            assertTrue("bass $hz Hz = $db dB", db <= 0.3)
        }
        // 只有調低的時候不用降音量
        assertEquals(0.0, AzuEqFilter(fs, 2, intArrayOf(-6, 0, -3, 0, 0)).preampDb, 0.0)
    }

    /** 換組合時整體音量不要瞬間跳（會聽到「啪」），在 20 毫秒內慢慢降過去。 */
    @Test
    fun preampChangeIsRampedNotInstant() {
        val f = AzuEqFilter(fs, 2, intArrayOf(0, 0, 0, 0, 0))
        // 只有 14k 調高時 1 Hz 的直流幾乎不受濾波影響，輸出就等於整體音量倍率
        f.update(intArrayOf(0, 0, 0, 0, 12))
        val first = f.process(0, 1.0); f.process(1, 1.0)
        assertTrue("jumped at once: $first", first > 0.9)
        var y = first
        repeat(fs / 50) { y = f.process(0, 1.0); f.process(1, 1.0) } // 20 ms 之後
        assertEquals(Math.pow(10.0, f.preampDb / 20.0), y, 0.01)
    }

    @Test
    fun bandsAboveNyquistAreSkippedAtLowSampleRates() {
        // 22050 Hz 取樣時 14 kHz 超過一半，不能做；其他頻段照做、不能出現 NaN
        val f = AzuEqFilter(22050, 2, intArrayOf(0, 0, 0, 0, 12), autoPreamp = false)
        var y = 0.0
        for (i in 0 until 2000) y = f.process(0, sin(i * 0.3) * 1000)
        assertTrue(y.isFinite())
    }

    @Test
    fun flatOrOffIsBitExact() {
        assertNull(AzuAudioFx.params(100, false, null).eqGains)
        // 全部 0 dB 等於沒開
        assertTrue(AzuAudioFx.params(100, false, IntArray(5)).neutral)
        val samples = shortArrayOf(1, -2, 32767, -32768, 1234, -4321)
        val input = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { input.putShort(it) }
        input.flip()
        val out = ByteBuffer.allocate(input.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        AzuAudioFx.process(input, out, C.ENCODING_PCM_16BIT, 2, AzuAudioFx.params(100, false, IntArray(5)), null)
        out.flip()
        val back = ShortArray(samples.size) { out.getShort() }
        assertArrayEquals(samples, back)
    }

    @Test
    fun processAppliesEqThenBalance() {
        // 1 kHz 附近的 16 bit 立體聲，910 Hz 加 6 dB（自動降 6 dB），再偏右（左邊 0）
        val n = 4800
        val input = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val v = (sin(2 * PI * 910 * i / fs) * 8000).toInt().toShort()
            input.putShort(v); input.putShort(v)
        }
        input.flip()
        val out = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        val p = AzuAudioFx.params(200, false, intArrayOf(0, 0, 6, 0, 0))
        val eq = AzuEqFilter(fs, 2, p.eqGains!!, autoPreamp = true)
        AzuAudioFx.process(input, out, C.ENCODING_PCM_16BIT, 2, p, eq)
        out.flip()
        var left = 0.0
        var right = 0.0
        for (i in 0 until n) {
            val l = out.getShort().toDouble(); val r = out.getShort().toDouble()
            if (i > n / 2) { left += l * l; right += r * r }
        }
        assertEquals(0.0, left, 0.0)
        val rms = sqrt(right / (n / 2 - 1))
        assertEquals(8000 / sqrt(2.0), rms, 8000 / sqrt(2.0) * 0.15)
    }

    /** 接近真實的量：3 分鐘 48 kHz 立體聲 float，五段全開，要在合理時間內算完。 */
    @Test
    fun threeMinutesOfStereoIsFastEnough() {
        val frames = fs * 180
        val chunk = 4096
        val input = ByteBuffer.allocate(chunk * 8).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteBuffer.allocate(chunk * 8).order(ByteOrder.LITTLE_ENDIAN)
        val p = AzuAudioFx.params(100, false, intArrayOf(4, 2, -1, 3, 5))
        val eq = AzuEqFilter(fs, 2, p.eqGains!!, autoPreamp = true)
        val start = System.nanoTime()
        var done = 0
        while (done < frames) {
            input.clear()
            for (i in 0 until chunk) { val v = sin((done + i) * 0.05).toFloat() * 0.5f; input.putFloat(v); input.putFloat(v) }
            input.flip(); out.clear()
            AzuAudioFx.process(input, out, C.ENCODING_PCM_FLOAT, 2, p, eq)
            done += chunk
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("EQ 3 min stereo 48k float: $ms ms")
        // 手機比電腦慢很多，電腦上要遠低於即時（180 秒）才放心
        assertTrue("too slow: $ms ms", ms < 20_000)
    }

    @Test
    fun equalizerStringsExistInBothLanguages() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        for (dir in listOf("values", "values-zh-rTW")) {
            val s = File(res, "$dir/azu_strings.xml").readText()
            for (key in listOf("azu_eq_title", "azu_eq_enable", "azu_eq_system", "azu_eq_reset", "azu_eq_custom") +
                AzuEq.PRESETS.map { "azu_eq_preset_" + it.id }) {
                assertTrue("$dir lacks $key", s.contains("name=\"$key\""))
            }
        }
    }
}
