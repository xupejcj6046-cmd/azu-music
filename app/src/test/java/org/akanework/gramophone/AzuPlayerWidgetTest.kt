package org.akanework.gramophone

import org.akanework.gramophone.azu.AzuPlayerWidgetLogic
import org.akanework.gramophone.azu.AzuPlayerWidgetLogic.PlayButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AzuPlayerWidgetTest {

    @Test
    fun playButtonPausesWhilePlaying() {
        assertEquals(PlayButton.PAUSE, AzuPlayerWidgetLogic.playButton(serviceRunning = true, playWhenReady = true, hasLastPlayed = true))
        assertEquals(PlayButton.PAUSE, AzuPlayerWidgetLogic.playButton(serviceRunning = true, playWhenReady = true, hasLastPlayed = false))
    }

    @Test
    fun playButtonResumesWhenPausedOrStopped() {
        // 服務還在、暫停中
        assertEquals(PlayButton.RESUME, AzuPlayerWidgetLogic.playButton(serviceRunning = true, playWhenReady = false, hasLastPlayed = false))
        // 服務已經關了，但有上次播到哪的紀錄：前景啟動服務接著播
        assertEquals(PlayButton.RESUME, AzuPlayerWidgetLogic.playButton(serviceRunning = false, playWhenReady = false, hasLastPlayed = true))
    }

    @Test
    fun playButtonOpensAppWhenThereIsNothingToResume() {
        // 沒在跑、也沒有任何播放紀錄：前景啟動服務會因為沒東西播而被系統判定逾時，改成打開 App
        assertEquals(PlayButton.OPEN_APP, AzuPlayerWidgetLogic.playButton(serviceRunning = false, playWhenReady = false, hasLastPlayed = false))
        // 服務關了時 playWhenReady 沒有意義，不能當成「正在播」
        assertEquals(PlayButton.OPEN_APP, AzuPlayerWidgetLogic.playButton(serviceRunning = false, playWhenReady = true, hasLastPlayed = false))
        assertEquals(PlayButton.RESUME, AzuPlayerWidgetLogic.playButton(serviceRunning = false, playWhenReady = true, hasLastPlayed = true))
    }

    @Test
    fun skipButtonsOnlyWorkWhileServiceRuns() {
        assertTrue(AzuPlayerWidgetLogic.skipEnabled(serviceRunning = true, hasItem = true))
        assertFalse(AzuPlayerWidgetLogic.skipEnabled(serviceRunning = true, hasItem = false))
        assertFalse(AzuPlayerWidgetLogic.skipEnabled(serviceRunning = false, hasItem = true))
    }

    @Test
    fun textsFallBackWhenNothingIsLoaded() {
        val t = AzuPlayerWidgetLogic.texts(title = null, artist = null, appName = "阿梓音樂", idleHint = "點播放鍵繼續聽")
        assertEquals("阿梓音樂", t.first)
        assertEquals("點播放鍵繼續聽", t.second)
    }

    @Test
    fun textsTrimAndSkipBlankArtist() {
        val t = AzuPlayerWidgetLogic.texts(title = "  unravel \n", artist = "  ", appName = "阿梓音樂", idleHint = "x")
        assertEquals("unravel", t.first)
        assertEquals("", t.second)
        val t2 = AzuPlayerWidgetLogic.texts(title = "ウタ", artist = "YOASOBI\nfeat. Ayase", appName = "a", idleHint = "x")
        assertEquals("YOASOBI feat. Ayase", t2.second)
    }

    @Test
    fun squareCropCentersTheLongSide() {
        assertEquals(listOf(100, 0, 300), AzuPlayerWidgetLogic.squareCrop(500, 300))
        assertEquals(listOf(0, 50, 200), AzuPlayerWidgetLogic.squareCrop(200, 300))
        assertEquals(listOf(0, 0, 64), AzuPlayerWidgetLogic.squareCrop(64, 64))
    }

    /** 清單上要的東西都有：Manifest 登記、小工具設定檔、版面、兩種語言的名稱。 */
    @Test
    fun widgetIsRegistered() {
        val root = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val manifest = File(root, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".azu.AzuPlayerWidgetProvider"))
        assertTrue(manifest.contains("@xml/azu_player_widget_info"))
        val info = File(root, "res/xml/azu_player_widget_info.xml").readText()
        assertTrue(info.contains("@layout/azu_player_widget"))
        val layout = File(root, "res/layout/azu_player_widget.xml").readText()
        for (id in listOf("azu_widget_cover", "azu_widget_title", "azu_widget_artist",
            "azu_widget_prev", "azu_widget_play", "azu_widget_next")) {
            assertTrue("layout lacks $id", layout.contains("@+id/$id"))
        }
        for (dir in listOf("values", "values-zh-rTW")) {
            val s = File(root, "res/$dir/azu_strings.xml").readText()
            for (key in listOf("azu_widget_name", "azu_widget_description", "azu_widget_idle")) {
                assertTrue("$dir lacks $key", s.contains("name=\"$key\""))
            }
        }
    }
}
