package org.akanework.gramophone.azu

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.Util
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import kotlin.math.max
import kotlin.math.min

/**
 * 阿梓音樂 azu12：AIFF／AIFF-C 解析器（Media3 沒有）。
 *
 * AIFF 的內容就是 PCM，只是位元組順序是大端序。這裡在送出前直接轉成小端序，
 * 讓後面的重播增益、等化器、左右平衡（都只認小端序）照常作用，24 bit／96k 以上也照原樣輸出。
 * 支援：AIFF 8／16／24／32 位元整數；AIFF-C 的 NONE、twos、sowt（本來就是小端序）、
 * in24、in32、fl32／FL32（32 位元浮點）、raw （無號 8 位元）。其他壓縮格式在「認檔」時就說不是我的。
 */
class AzuAiffExtractor : Extractor {

    /** COMM 區塊讀出來的格式 */
    data class Comm(
        val channels: Int,
        val frames: Long,
        val bits: Int,
        val sampleRate: Int,
        val compression: String, // AIFF 一律當 "NONE"
    ) {
        val bytesPerSample get() = (bits + 7) / 8
        val blockAlign get() = channels * bytesPerSample
        val isFloat get() = compression.equals("fl32", ignoreCase = true)
        val littleEndian get() = compression == "sowt"
        val unsigned8 get() = compression == "raw "

        /** 轉好以後送給 Media3 的 PCM 格式（不支援回 null） */
        val pcmEncoding: Int?
            get() = when {
                channels <= 0 || sampleRate <= 0 -> null
                isFloat -> if (bits == 32) C.ENCODING_PCM_FLOAT else null
                compression !in INT_COMPRESSIONS -> null
                unsigned8 && bytesPerSample != 1 -> null // "raw " 只有無號 8 位元
                bytesPerSample == 1 -> C.ENCODING_PCM_8BIT
                bytesPerSample == 2 -> C.ENCODING_PCM_16BIT
                bytesPerSample == 3 -> C.ENCODING_PCM_24BIT
                bytesPerSample == 4 -> C.ENCODING_PCM_32BIT
                else -> null
            }
    }

    companion object {
        private val INT_COMPRESSIONS = setOf("NONE", "twos", "sowt", "in24", "in32", "raw ")
        private const val TARGET_SAMPLES_PER_SECOND = 10
        /** 認檔時最多往後看多少位元組找 COMM（前面可能有很大的 ID3、註解區塊） */
        private const val MAX_SNIFF_BYTES = 1 shl 20

        /** 80 位元 IEEE 延伸精度浮點數（AIFF 的取樣率）→ 整數 Hz；格式壞掉回 0 */
        fun extendedToInt(b: ByteArray, off: Int): Int {
            val expon = ((b[off].toInt() and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)
            var mant = 0L
            for (i in 0 until 8) mant = (mant shl 8) or (b[off + 2 + i].toLong() and 0xFF)
            if (b[off].toInt() and 0x80 != 0) return 0 // 負的取樣率
            if (expon == 0 && mant == 0L) return 0
            if (expon == 0x7FFF) return 0
            // 值 = mant × 2^(expon − 16383 − 63)；mant 當無號數
            val m = (mant ushr 1).toDouble() * 2.0 + (mant and 1).toDouble()
            val v = m * Math.pow(2.0, (expon - 16383 - 63).toDouble())
            return if (v.isFinite() && v >= 1.0 && v <= 2_000_000.0) Math.round(v).toInt() else 0
        }

        fun parseComm(body: ByteArray, isAifc: Boolean): Comm? {
            if (body.size < 18) return null
            val ch = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
            val frames = ((body[2].toLong() and 0xFF) shl 24) or ((body[3].toLong() and 0xFF) shl 16) or
                    ((body[4].toLong() and 0xFF) shl 8) or (body[5].toLong() and 0xFF)
            val bits = ((body[6].toInt() and 0xFF) shl 8) or (body[7].toInt() and 0xFF)
            val rate = extendedToInt(body, 8)
            val comp = if (isAifc) {
                if (body.size < 22) return null
                String(body, 18, 4, Charsets.ISO_8859_1)
            } else "NONE"
            if (ch == 0 || bits == 0 || bits > 32 || rate == 0) return null
            return Comm(ch, frames, bits, rate, comp)
        }

        /**
         * 把 [len] 個位元組（整數個 frame）就地轉成 Media3 要的小端序 PCM。
         * 有號 8 位元 → 無號（Media3 的 8 位元 PCM 是無號）。
         */
        fun convertInPlace(buf: ByteArray, off: Int, len: Int, c: Comm) {
            val bps = c.bytesPerSample
            if (bps == 1) {
                if (!c.unsigned8) for (i in off until off + len) buf[i] = (buf[i].toInt() xor 0x80).toByte()
                return
            }
            if (c.littleEndian) return
            var i = off
            val end = off + len
            while (i + bps <= end) {
                var a = i
                var z = i + bps - 1
                while (a < z) {
                    val t = buf[a]; buf[a] = buf[z]; buf[z] = t
                    a++; z--
                }
                i += bps
            }
        }
    }

    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput

    private var comm: Comm? = null
    private var isAifc = false
    private var dataStart = -1L
    private var dataEnd = -1L
    private var headerDone = false
    private var formatSent = false
    private var framesOut = 0L
    private var buffer = ByteArray(0)
    private var pending = 0
    private val scratch = ByteArray(32)

    // ---------------- 認檔 ----------------

    override fun sniff(input: ExtractorInput): Boolean = try {
        sniffInner(input)
    } catch (_: java.io.EOFException) {
        false // 檔案太短、區塊被截斷
    }

    private fun sniffInner(input: ExtractorInput): Boolean {
        val h = ByteArray(12)
        if (!input.peekFully(h, 0, 12, true)) return false
        if (String(h, 0, 4, Charsets.ISO_8859_1) != "FORM") return false
        val type = String(h, 8, 4, Charsets.ISO_8859_1)
        if (type != "AIFF" && type != "AIFC") return false
        val aifc = type == "AIFC"
        var peeked = 12L
        val ch = ByteArray(8)
        while (peeked < MAX_SNIFF_BYTES) {
            if (!input.peekFully(ch, 0, 8, true)) return false
            val id = String(ch, 0, 4, Charsets.ISO_8859_1)
            val size = readU32(ch, 4)
            if (id == "COMM") {
                if (size < 18 || size > 4096) return false
                val body = ByteArray(size.toInt())
                if (!input.peekFully(body, 0, body.size, true)) return false
                return parseComm(body, aifc)?.pcmEncoding != null
            }
            // 聲音資料在 COMM 前面（少見）：AIFF 一定是未壓縮，先收；AIFF-C 不知道壓縮格式，不收
            if (id == "SSND") return !aifc
            val skip = size + (size and 1)
            // COMM 前面有很大的區塊（例如含大封面的 ID3）：開頭已經確定是 FORM／AIFF，先收下，
            // 格式能不能播留到 read() 讀到 COMM 再判斷（沒有別的解析器認得 AIFF，不會搶走別人的檔）
            if (skip > MAX_SNIFF_BYTES - peeked) return true
            if (!input.advancePeekPosition(skip.toInt(), true)) return false
            peeked += 8 + skip
        }
        return false
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        track = output.track(0, C.TRACK_TYPE_AUDIO)
        output.endTracks()
    }

    private fun readU32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
                ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    // ---------------- 讀檔 ----------------

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!headerDone) return readHeader(input, seekPosition)
        if (input.position < dataStart) {
            seekPosition.position = dataStart
            return Extractor.RESULT_SEEK
        }
        return readSamples(input)
    }

    /** 一個一個區塊往下讀，找 COMM 和 SSND；兩個都有了再跳到聲音資料開頭 */
    private fun readHeader(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (input.position == 0L) {
            input.readFully(scratch, 0, 12)
            isAifc = String(scratch, 8, 4, Charsets.ISO_8859_1) == "AIFC"
        }
        while (true) {
            if (comm != null && dataStart >= 0) {
                finishHeader(input)
                if (input.position != dataStart) {
                    seekPosition.position = dataStart
                    return Extractor.RESULT_SEEK
                }
                return Extractor.RESULT_CONTINUE
            }
            if (!input.readFully(scratch, 0, 8, true)) {
                throw androidx.media3.common.ParserException.createForMalformedContainer(
                    "AIFF: missing COMM or SSND", null)
            }
            val id = String(scratch, 0, 4, Charsets.ISO_8859_1)
            val size = readU32(scratch, 4)
            val padded = size + (size and 1)
            val chunkDataPos = input.position
            when (id) {
                "COMM" -> {
                    if (size < 18 || size > 4096) throw androidx.media3.common.ParserException
                        .createForMalformedContainer("AIFF: bad COMM size $size", null)
                    val body = ByteArray(size.toInt())
                    input.readFully(body, 0, body.size)
                    if (size and 1 == 1L) input.skipFully(1, true)
                    comm = parseComm(body, isAifc)?.takeIf { it.pcmEncoding != null }
                        ?: throw androidx.media3.common.ParserException
                            .createForMalformedContainer("AIFF: unsupported COMM", null)
                }
                "SSND" -> {
                    input.readFully(scratch, 0, 8) // offset, blockSize
                    val offset = readU32(scratch, 0)
                    dataStart = chunkDataPos + 8 + offset
                    // 有些程式寫檔時沒回填大小（0 或比檔案大），結尾另外用 COMM 的 frame 數和檔案長度算
                    dataEnd = if (size >= 8 + offset) chunkDataPos + size else -1L
                    if (comm == null) {
                        // COMM 在後面：跳過聲音資料去找
                        if (dataEnd < 0) throw androidx.media3.common.ParserException
                            .createForMalformedContainer("AIFF: SSND before COMM without size", null)
                        seekPosition.position = chunkDataPos + padded
                        return Extractor.RESULT_SEEK
                    }
                }
                else -> {
                    if (padded > Int.MAX_VALUE) {
                        seekPosition.position = chunkDataPos + padded
                        return Extractor.RESULT_SEEK
                    }
                    if (!input.skipFully(padded.toInt(), true)) {
                        throw androidx.media3.common.ParserException.createForMalformedContainer(
                            "AIFF: truncated chunk $id", null)
                    }
                }
            }
        }
    }

    private fun finishHeader(input: ExtractorInput) {
        val c = comm!!
        val ba = c.blockAlign.toLong()
        var end = dataEnd
        val byFrames = if (c.frames > 0) dataStart + c.frames * ba else -1L
        if (end < 0 || (byFrames in (dataStart + 1) until end)) end = byFrames
        val len = input.length
        if (len != C.LENGTH_UNSET.toLong() && (end < 0 || end > len)) end = len
        if (end >= 0) end = dataStart + (end - dataStart) / ba * ba
        dataEnd = end
        if (!formatSent) {
            val bytesPerSecond = c.sampleRate.toLong() * ba
            val target = max(ba.toInt(), (bytesPerSecond / TARGET_SAMPLES_PER_SECOND).toInt() / c.blockAlign * c.blockAlign)
            buffer = ByteArray(target)
            val bitrate = (bytesPerSecond * 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            track.format(
                Format.Builder()
                    .setContainerMimeType(MimeTypes.AUDIO_WAV)
                    .setSampleMimeType(MimeTypes.AUDIO_RAW)
                    .setAverageBitrate(bitrate)
                    .setPeakBitrate(bitrate)
                    .setMaxInputSize(target)
                    .setChannelCount(c.channels)
                    .setSampleRate(c.sampleRate)
                    .setPcmEncoding(c.pcmEncoding!!)
                    .build()
            )
            val seekMap = AiffSeekMap(c, dataStart, dataEnd)
            output.seekMap(seekMap)
            track.durationUs(seekMap.durationUs)
            formatSent = true
        }
        headerDone = true
    }

    private fun readSamples(input: ExtractorInput): Int {
        val c = comm!!
        val ba = c.blockAlign
        val left = if (dataEnd >= 0) dataEnd - input.position else Long.MAX_VALUE
        var ended = left <= 0
        if (!ended && pending < buffer.size) {
            val n = input.read(buffer, pending, min((buffer.size - pending).toLong(), left).toInt())
            if (n == C.RESULT_END_OF_INPUT) ended = true else pending += n
        }
        val atEnd = ended || (dataEnd >= 0 && input.position >= dataEnd)
        // 湊滿一包（約 0.1 秒）或讀到結尾才送；只送整數個 frame，截斷檔最後的零頭丟掉
        if (pending == buffer.size || atEnd) {
            val frames = pending / ba
            if (frames > 0) emit(frames * ba, c)
        }
        if (atEnd) {
            pending = 0
            return Extractor.RESULT_END_OF_INPUT
        }
        return Extractor.RESULT_CONTINUE
    }

    private fun emit(size: Int, c: Comm) {
        convertInPlace(buffer, 0, size, c)
        val timeUs = Util.scaleLargeTimestamp(framesOut, C.MICROS_PER_SECOND, c.sampleRate.toLong())
        track.sampleData(ParsableByteArray(buffer.copyOf(size)), size)
        track.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, size, 0, null)
        framesOut += size / c.blockAlign
        val rest = pending - size
        if (rest > 0) System.arraycopy(buffer, size, buffer, 0, rest)
        pending = rest
    }

    override fun seek(position: Long, timeUs: Long) {
        pending = 0
        if (position == 0L) {
            // 從頭重讀檔頭（格式已經送過就不再送）
            headerDone = false
            dataStart = -1L
            dataEnd = -1L
            framesOut = 0
            return
        }
        val c = comm ?: return
        framesOut = if (dataStart >= 0 && position > dataStart) (position - dataStart) / c.blockAlign else 0
    }

    override fun release() {}

    private class AiffSeekMap(private val c: Comm, private val start: Long, private val end: Long) : SeekMap {
        private val totalFrames = if (end > start) (end - start) / c.blockAlign else 0L
        private val duration: Long = if (end > start)
            Util.scaleLargeTimestamp(totalFrames, C.MICROS_PER_SECOND, c.sampleRate.toLong())
        else C.TIME_UNSET

        override fun isSeekable() = end > start
        override fun getDurationUs() = duration
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val frame = Util.constrainValue(
                timeUs * c.sampleRate / C.MICROS_PER_SECOND, 0L, max(0L, totalFrames - 1))
            val t = Util.scaleLargeTimestamp(frame, C.MICROS_PER_SECOND, c.sampleRate.toLong())
            return SeekMap.SeekPoints(SeekPoint(t, start + frame * c.blockAlign))
        }
    }
}
