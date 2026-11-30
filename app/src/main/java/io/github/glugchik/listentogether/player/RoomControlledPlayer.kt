package io.github.glugchik.listentogether.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import io.github.glugchik.listentogether.AppSession

/**
 * Обёртка над плеером для уведомления, экрана блокировки и наушников.
 *
 * Если бы кнопка «пауза» в шторке ставила на паузу только этот телефон, он бы разошёлся с комнатой.
 * Поэтому все такие команды идут через AppSession: в комнате — выполняются у всех, одному — в своей очереди.
 */
class RoomControlledPlayer(player: Player, private val session: AppSession) : ForwardingPlayer(player) {
    override fun play() = session.play()
    override fun pause() = session.pause()
    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) session.play() else session.pause()
    override fun stop() = session.pause()

    override fun seekTo(positionMs: Long) = session.seekTo(positionMs)
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = session.seekTo(positionMs)
    override fun seekForward() = session.seekBy(SEEK_STEP_MS)
    override fun seekBack() = session.seekBy(-SEEK_STEP_MS)
    override fun seekToNext() = session.next()
    override fun seekToNextMediaItem() = session.next()
    override fun seekToPrevious() = session.previous()
    override fun seekToPreviousMediaItem() = session.previous()
    override fun getSeekForwardIncrement() = SEEK_STEP_MS
    override fun getSeekBackIncrement() = SEEK_STEP_MS

    /** «Следующий» и «Назад» доступны всегда: очередь живёт в комнате или в AppSession, а не в плеере. */
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .addAll(
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            .build()

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    private companion object {
        const val SEEK_STEP_MS = 10_000L
    }
}
