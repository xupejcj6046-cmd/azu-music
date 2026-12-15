package org.akanework.gramophone.logic.utils

/** 序列化可在背景同時進行，只有最新一輪可以提交播放佇列與位置。 */
internal class LatestPlaylistSave {
    private var revision = 0L

    @Synchronized
    fun begin(): Long = ++revision

    @Synchronized
    fun writeIfCurrent(token: Long, write: () -> Unit) {
        if (token == revision) write()
    }
}
