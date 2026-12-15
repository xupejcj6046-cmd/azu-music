package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuPlaylistIO
import org.akanework.gramophone.logic.utils.LatestPlaylistSave
import org.junit.Assert.*
import org.junit.Test

class AzuSaveGuardTest {
    @Test fun lateSaveCannotUndoNewerPosition() {
        val guard = LatestPlaylistSave()
        val first = guard.begin()
        val second = guard.begin()
        var position = 0L
        guard.writeIfCurrent(second) { position = 900L }
        guard.writeIfCurrent(first) { position = 100L }
        assertEquals(900L, position)
        guard.writeIfCurrent(guard.begin()) { position = 0L }
        assertEquals(0L, position)
    }

    @Test fun windowsUnicodeLists() {
        val text = "#EXTM3U\r\n資料夾/測試.flac\r\n"
        for (cs in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            assertEquals(text, AzuPlaylistIO.decode(("\uFEFF" + text).toByteArray(cs), emptyList()))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedUtf16() {
        AzuPlaylistIO.decode(byteArrayOf(-1, -2, 65), emptyList())
    }

    @Test fun parentSegmentsAndDuplicatePaths() {
        val a = "/Music/A/test.flac"
        val b = "/Music/B/test.flac"
        assertEquals(listOf(a, a, null), AzuPlaylistIO.match(
            listOf("../../A/B/../test.flac", "A/test.flac", "test.flac"), listOf(a, b, a)))
    }
}
