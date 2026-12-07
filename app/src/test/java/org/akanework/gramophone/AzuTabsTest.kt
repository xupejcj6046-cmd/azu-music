package org.akanework.gramophone

import org.akanework.gramophone.ui.adapters.ViewPager2Adapter
import org.akanework.gramophone.ui.adapters.ViewPager2Adapter.Companion.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阿梓音樂 azu6：首頁分頁（純 JVM；Robolectric 在 JDK 21 這台機器起不來） */
class AzuTabsTest {
    @Test
    fun defaultTabsStartWithHome() {
        val tabs = ViewPager2Adapter.mapSettingToTabList("")
        assertEquals(Tab.Home, tabs.first())
        assertEquals(Tab.Songs, tabs[1])
    }

    @Test
    fun customizedUsersGetHomeAppendedAfterSeparator() {
        // 舊版（azu5）存的自訂順序沒有 Home：不打亂原本看得到的分頁，Home 補在分隔線後（隱藏）
        val old = "Songs,Works,Albums,Artists,Playlist,Server,,Genres,Dates,Folders,FileSystem"
        val tabs = ViewPager2Adapter.mapSettingToTabList(old)
        val visible = tabs.takeWhile { it != null }
        assertEquals(listOf(Tab.Songs, Tab.Works, Tab.Albums, Tab.Artists, Tab.Playlist, Tab.Server), visible)
        assertTrue(tabs.indexOf(Tab.Home) > tabs.indexOf(null))
        assertEquals(Tab.Home, tabs.last())
    }

    @Test
    fun homeNameRoundTrips() {
        val list = listOf(Tab.Home, Tab.Songs, null)
        val s = ViewPager2Adapter.mapTabListToSetting(list)
        assertEquals("Home,Songs,", s)
        assertEquals(Tab.Home, ViewPager2Adapter.mapSettingToTabList(s).first())
    }
}
