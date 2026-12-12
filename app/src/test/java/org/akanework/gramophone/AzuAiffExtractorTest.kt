package org.akanework.gramophone

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.akanework.gramophone.azu.AzuAiffExtractor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** 阿梓音樂 azu12：AIFF／AIFF-C 解析器（純 JVM，自己做檔案、自己餵資料） */
class AzuAiffExtractorTest {

    // ---------- 做測試檔 ----------

    /** 80 位元延伸精度浮點數（只處理正整數取樣率） */
    private fun ext80(rate: Int): ByteArray {
        val out = ByteArray(10)
        var exp = 16383 + 31
        var mant = rate.toLong() shl 32
        while (mant and (1L shl 63) == 0L) { mant = mant shl 1; exp-- }
        out[0] = (exp shr 8).toByte(); out[1] = exp.toByte()
        for (i in 0 until 8) out[2 + i] = (mant ushr (56 - 8 * i)).toByte()
        return out
    }

    private fun chunk(id: String, body: ByteArray): ByteArray {
        val bo = ByteArrayOutputStream()
        val d = DataOutputStream(bo)
        d.writeBytes(id); d.writeInt(body.size); d.write(body)
        if (body.size % 2 == 1) d.write(0)
        return bo.toByteArray()
    }

    private fun comm(ch: Int, frames: Int, bits: Int, rate: Int, comp: String?): ByteArray {
        val bo = ByteArrayOutputStream()
        val d = DataOutputStream(bo)
        d.writeShort(ch); d.writeInt(frames); d.writeShort(bits); d.write(ext80(rate))
        if (comp != null) { d.writeBytes(comp); d.write(0); d.write(0) } // 空的 pstring
        return chunk("COMM", bo.toByteArray())
    }

    private fun ssnd(data: ByteArray): ByteArray = chunk("SSND", ByteArray(8) + data)

    private fun form(aifc: Boolean, vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        body.write((if (aifc) "AIFC" else "AIFF").toByteArray())
        chunks.forEach { body.write(it) }
        val b = body.toByteArray()
        val bo = ByteArrayOutputStream()
        val d = DataOutputStream(bo)
        d.writeBytes("FORM"); d.writeInt(b.size); d.write(b)
        return bo.toByteArray()
    }

    /** 大端序 16 位元立體聲：左聲道 = i，右聲道 = -i */
    private fun pcm16be(frames: Int): ByteArray {
        val bo = ByteArrayOutputStream()
        val d = DataOutputStream(bo)
        for (i in 0 until frames) { d.writeShort(i); d.writeShort(-i) }
        return bo.toByteArray()
    }

    private fun pcm16le(frames: Int): ByteArray {
        val be = pcm16be(frames)
        for (i in be.indices step 2) { val t = be[i]; be[i] = be[i + 1]; be[i + 1] = t }
        return be
    }

    // ---------- 假的 Media3 輸入輸出 ----------

    private class Out : ExtractorOutput, TrackOutput {
        var format: Format? = null
        var seekMap: SeekMap? = null
        val data = ByteArrayOutputStream()
        val times = mutableListOf<Long>()
        override fun track(id: Int, type: Int): TrackOutput = this
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
            throw UnsupportedOperationException()
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            // readBytes 在純 JVM 會碰到 Android 的檢查，直接拿底層陣列
            this.data.write(data.data, data.position, length)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            times.add(timeUs)
        }
    }

    private fun input(file: ByteArray, pos: Long, knownLength: Boolean = true): DefaultExtractorInput {
        var p = pos.toInt()
        val reader = DataReader { buf, off, len ->
            if (p >= file.size) C.RESULT_END_OF_INPUT
            else { val n = minOf(len, file.size - p); System.arraycopy(file, p, buf, off, n); p += n; n }
        }
        return DefaultExtractorInput(reader, pos, if (knownLength) file.size.toLong() else C.LENGTH_UNSET.toLong())
    }

    private fun sniff(file: ByteArray) = AzuAiffExtractor().sniff(input(file, 0))

    /** 從頭讀到尾，照 Media3 的方式處理 RESULT_SEEK */
    private fun extract(file: ByteArray, knownLength: Boolean = true): Out {
        val ex = AzuAiffExtractor()
        val out = Out()
        ex.init(out)
        var inp = input(file, 0, knownLength)
        val ph = PositionHolder()
        var guard = 0
        while (guard++ < 100_000) {
            when (ex.read(inp, ph)) {
                Extractor.RESULT_END_OF_INPUT -> return out
                Extractor.RESULT_SEEK -> inp = input(file, ph.position, knownLength)
            }
        }
        throw AssertionError("extractor never ended")
    }

    // ---------- 測試 ----------

    @Test
    fun extendedSampleRates() {
        for (r in listOf(8000, 22050, 44100, 48000, 96000, 192000))
            assertEquals(r, AzuAiffExtractor.extendedToInt(ext80(r), 0))
        assertEquals(0, AzuAiffExtractor.extendedToInt(ByteArray(10), 0))
    }

    @Test
    fun aiff16StereoBecomesLittleEndian() {
        val file = form(false, comm(2, 3000, 16, 44100, null), ssnd(pcm16be(3000)))
        assertTrue(sniff(file))
        val out = extract(file)
        val f = out.format!!
        assertEquals(C.ENCODING_PCM_16BIT, f.pcmEncoding)
        assertEquals(2, f.channelCount)
        assertEquals(44100, f.sampleRate)
        assertArrayEquals(pcm16le(3000), out.data.toByteArray())
        assertEquals(0L, out.times.first())
        // 3000 frame ÷ 44100 ≈ 68027 µs
        assertEquals(68_027L, out.seekMap!!.durationUs)
    }

    @Test
    fun aifcSowtIsPassedThrough() {
        val file = form(true, chunk("FVER", ByteArray(4)), comm(2, 500, 16, 48000, "sowt"), ssnd(pcm16le(500)))
        assertTrue(sniff(file))
        assertArrayEquals(pcm16le(500), extract(file).data.toByteArray())
    }

    @Test
    fun formats8And24AndFloat() {
        // 8 位元有號 → 無號
        val f8 = form(false, comm(1, 4, 8, 22050, null), ssnd(byteArrayOf(0, 1, -1, -128)))
        val o8 = extract(f8)
        assertEquals(C.ENCODING_PCM_8BIT, o8.format!!.pcmEncoding)
        assertArrayEquals(byteArrayOf(-128, -127, 127, 0), o8.data.toByteArray())
        // 24 位元：每 3 個位元組反轉
        val f24 = form(false, comm(1, 2, 24, 96000, null), ssnd(byteArrayOf(1, 2, 3, 4, 5, 6)))
        val o24 = extract(f24)
        assertEquals(C.ENCODING_PCM_24BIT, o24.format!!.pcmEncoding)
        assertEquals(96000, o24.format!!.sampleRate)
        assertArrayEquals(byteArrayOf(3, 2, 1, 6, 5, 4), o24.data.toByteArray())
        // 32 位元浮點（fl32）→ PCM_FLOAT 小端序
        val f32 = form(true, comm(1, 1, 32, 44100, "fl32"), ssnd(byteArrayOf(0x3F, 0x80.toByte(), 0, 0)))
        val o32 = extract(f32)
        assertEquals(C.ENCODING_PCM_FLOAT, o32.format!!.pcmEncoding)
        assertArrayEquals(byteArrayOf(0, 0, 0x80.toByte(), 0x3F), o32.data.toByteArray())
    }

    @Test
    fun sniffRejectsOtherFiles() {
        assertFalse(sniff("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray()))
        assertFalse(sniff(ByteArray(64)))
        assertFalse(sniff("FORM".toByteArray())) // 太短
        // 不支援的壓縮（ima4）→ 認檔就說不是我的
        assertFalse(sniff(form(true, comm(2, 10, 16, 44100, "ima4"), ssnd(ByteArray(40)))))
        // "raw " 只有無號 8 位元，16 位元不收
        assertFalse(sniff(form(true, comm(2, 10, 16, 44100, "raw "), ssnd(ByteArray(40)))))
    }

    @Test
    fun bigChunkBeforeCommIsStillPlayable() {
        // COMM 前面有 1.5 MB 的 ID3 區塊（大封面）：認檔要收，讀的時候照常跳過
        val file = form(false, chunk("ID3 ", ByteArray(1_500_000)), comm(2, 100, 16, 44100, null), ssnd(pcm16be(100)))
        assertTrue(sniff(file))
        assertArrayEquals(pcm16le(100), extract(file).data.toByteArray())
    }

    @Test
    fun commAfterSoundDataAndOddChunks() {
        // 聲音資料在 COMM 前面，中間還夾一個奇數長度的註解區塊
        val file = form(false, chunk("NAME", "odd".toByteArray()), ssnd(pcm16be(100)), comm(2, 100, 16, 44100, null))
        assertTrue(sniff(file))
        assertArrayEquals(pcm16le(100), extract(file).data.toByteArray())
    }

    @Test
    fun truncatedFileStopsAtLastWholeFrame() {
        val full = form(false, comm(2, 1000, 16, 44100, null), ssnd(pcm16be(1000)))
        val cut = full.copyOf(full.size - 2) // 最後一個 frame 只剩一半
        val out = extract(cut)
        val bytes = out.data.toByteArray()
        assertEquals(999 * 4, bytes.size)
        assertArrayEquals(pcm16le(1000).copyOf(bytes.size), bytes)
        // 長度不知道（串流）也能讀完
        assertEquals(bytes.size, extract(cut, knownLength = false).data.size())
    }

    @Test
    fun seekPointIsFrameAligned() {
        val file = form(false, comm(2, 44100, 16, 44100, null), ssnd(pcm16be(44100)))
        val map = extract(file).seekMap!!
        assertTrue(map.isSeekable)
        val p = map.getSeekPoints(500_000).first
        assertEquals(500_000L, p.timeUs)
        val dataStart = file.size - 44100 * 4L
        assertEquals(dataStart + 22050 * 4L, p.position)
        assertNotNull(map.getSeekPoints(10_000_000)) // 超過長度也不會出錯
    }
}
