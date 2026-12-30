package app.iduanju.music

import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.iduanju.IdjApp
import com.google.common.collect.ImmutableList

/**
 * Dedicated background Media3 service for serverless music playback.
 * Keeps playback alive with lock-screen / Bluetooth / headset controls and media notification.
 */
@OptIn(UnstableApi::class)
class MusicPlaybackService : MediaSessionService() {
    /** 正在解析/切歌（无音频输出）—— 不能在这里丢掉前台身份。 */
    private val changingNow: Boolean
        get() = runCatching { IdjApp.instance.musicPlayer.changing }.getOrDefault(false)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        // 默认通知实现会等封面图异步加载完，再回调 MediaNotificationManager.onNotificationUpdated()；
        // 那里用 shouldRunInForeground(session, false)（playWhenReady && READY/BUFFERING）重算前台状态，
        // 会把 onUpdateNotification 里为「切歌解析窗口」强制拉起的前台又 stopForeground(DETACH) 掉；
        // Android 12+ 一旦在后台被降级就再也 startForeground 不回去（ForegroundServiceStartNotAllowedException，
        // media3 只 catch 记日志），于是解析窗口里没有前台服务 → 系统限流后台网络/冻结进程 → 解析卡住、一直转圈。
        // 包一层 Provider：解析窗口内先扣住异步回调，等真正开始播放时再放行（那时重算结果是 true，不会降级）。
        val inner = DefaultMediaNotificationProvider.Builder(applicationContext).build()
        setMediaNotificationProvider(object : MediaNotification.Provider {
            override fun createNotification(
                mediaSession: MediaSession,
                mediaButtonPreferences: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback,
            ): MediaNotification {
                return inner.createNotification(mediaSession, mediaButtonPreferences, actionFactory) { changed ->
                    // 解析窗口内扣住（否则 media3 会按播放中的状态重算并 stopForeground）；窗口结束后照常转发
                    if (!changingNow) onNotificationChangedCallback.onNotificationChanged(changed)
                }
            }

            override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle?): Boolean =
                inner.handleCustomCommand(session, action, extras ?: Bundle.EMPTY)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = runCatching { IdjApp.instance.musicPlayer }.getOrNull()
        val session = controller?.mediaSession ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session !in sessions) addSession(session)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        runCatching { IdjApp.instance.musicPlayer.mediaSession }.getOrNull()

    // Keep service foreground across brief track-resolve gaps so Android never kills screen-off next-track changes.
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val changing = changingNow
        super.onUpdateNotification(session, startInForegroundRequired || changing)
    }
}
