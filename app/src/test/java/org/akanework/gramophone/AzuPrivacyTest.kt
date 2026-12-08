package org.akanework.gramophone

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.preference.PreferenceManager
import org.robolectric.RuntimeEnvironment
import org.akanework.gramophone.azu.AzuLyricsFetcher
import org.akanework.gramophone.azu.AzuSubsonic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** 阿梓音樂 azu7：公開前的隱私調整（歌詞預設關＋第一次問、登入代碼不進備份） */
@RunWith(RobolectricTestRunner::class)
class AzuPrivacyTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().clear().commit()
        ctx.getSharedPreferences(AzuSubsonic.AUTH_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun song() = MediaItem.Builder().setMediaId("1").setMediaMetadata(
        MediaMetadata.Builder().setTitle("テストの歌").setArtist("歌手").setDurationMs(200_000).build()
    ).build()

    @Test
    fun lyricsFetchIsOffByDefaultAndAsksOnce() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        assertFalse(prefs.getBoolean(AzuLyricsFetcher.PREF_ENABLED, false))
        assertTrue(AzuLyricsFetcher.shouldAsk(ctx))
        assertEquals(AzuLyricsFetcher.Reason.DISABLED, AzuLyricsFetcher.reason(ctx, song()))
        // 沒開就不上網：不是「上網找一次」時直接回 null（不會走到連線）
        assertNull(AzuLyricsFetcher.fetch(ctx, song()))

        AzuLyricsFetcher.answerAsk(ctx, enable = false)
        assertFalse(AzuLyricsFetcher.shouldAsk(ctx))
        assertFalse(prefs.getBoolean(AzuLyricsFetcher.PREF_ENABLED, false))
    }

    @Test
    fun answeringYesTurnsOnFetch() {
        AzuLyricsFetcher.answerAsk(ctx, enable = true)
        assertFalse(AzuLyricsFetcher.shouldAsk(ctx))
        assertTrue(PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(AzuLyricsFetcher.PREF_ENABLED, false))
    }

    @Test
    fun alreadyEnabledUserIsNotAsked() {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
            .putBoolean(AzuLyricsFetcher.PREF_ENABLED, true).commit()
        assertFalse(AzuLyricsFetcher.shouldAsk(ctx))
    }

    @Test
    fun serverLoginMovesOutOfDefaultPrefs() {
        // azu6 以前存在一般設定檔
        PreferenceManager.getDefaultSharedPreferences(ctx).edit()
            .putString(AzuSubsonic.PREF_URL, "http://192.168.1.10:4533")
            .putString(AzuSubsonic.PREF_USER, "me")
            .putString(AzuSubsonic.PREF_SALT, "abc")
            .putString(AzuSubsonic.PREF_TOKEN, "tok")
            .putInt(AzuSubsonic.PREF_MAX_BITRATE, 320)
            .commit()
        val c = AzuSubsonic.config(ctx)
        assertNotNull(c)
        assertEquals("tok", c!!.token)
        assertEquals(320, c.maxBitrate)
        val def = PreferenceManager.getDefaultSharedPreferences(ctx)
        assertFalse(def.contains(AzuSubsonic.PREF_TOKEN))
        assertFalse(def.contains(AzuSubsonic.PREF_SALT))
        val auth = ctx.getSharedPreferences(AzuSubsonic.AUTH_PREFS, Context.MODE_PRIVATE)
        assertEquals("tok", auth.getString(AzuSubsonic.PREF_TOKEN, null))

        // 新存的也只進獨立檔
        AzuSubsonic.save(ctx, AzuSubsonic.makeConfig("https://music.example", "u", "pw", 0))
        assertFalse(def.contains(AzuSubsonic.PREF_TOKEN))
        assertEquals("https://music.example", AzuSubsonic.config(ctx)!!.baseUrl)
    }

    @Test
    fun backupRulesExcludeServerLogin() {
        val file = "${AzuSubsonic.AUTH_PREFS}.xml"
        val rule = "<exclude domain=\"sharedpref\" path=\"$file\" />"
        val backup = File("src/main/res/xml/backup_rules.xml").readText()
        val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertEquals(1, backup.split(rule).size - 1)
        assertEquals(2, extraction.split(rule).size - 1) // cloud-backup＋device-transfer 各一
    }
}
