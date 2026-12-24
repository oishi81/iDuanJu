package app.iduanju.ui.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.iduanju.IdjApp
import app.iduanju.ui.theme.IdjTheme
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val AUTO_SYNC_START_DELAY_MS = 2_200L

/**
 * 电视端入口（Android TV 桌面的 Leanback 入口）：横屏全屏、常亮，固定深色主题。
 * 自动多端同步：启动时与切到后台时各触发一次（需在 WebDAV 页开启）。
 */
class TvActivity : ComponentActivity() {
    internal var onBackKey: ((androidx.compose.ui.input.key.KeyEvent) -> Unit)? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handleBackKey = onBackKey
        if (handleBackKey == null) return super.dispatchKeyEvent(event)
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE) {
            return super.dispatchKeyEvent(event)
        }
        // 完整消费返回按键序列，避免松键后又触发系统返回。
        handleBackKey(androidx.compose.ui.input.key.KeyEvent(event))
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        TvDebugBridge.install()
        setContent {
            IdjTheme(dark = true) {
                Surface(Modifier.fillMaxSize(), color = IdjThemeColors.bg) { TvRoot() }
            }
        }
    }
}

@Composable
private fun TvRoot() {
    val activity = LocalContext.current as? TvActivity ?: return
    TvAutoSync()
    TvApp(activity)
}

/** 原版自动多端同步：启动（延迟 2.2 秒）与切到后台（ON_STOP）时双向合并。 */
@Composable
private fun TvAutoSync() {
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val webdav = IdjApp.instance.webdav
    val plugins = IdjApp.instance.plugins
    LaunchedEffect(webdav, plugins) {
        delay(AUTO_SYNC_START_DELAY_MS)
        webdav.autoSyncIfNeeded()
        plugins.autoRefreshSubscriptionsIfNeeded()
    }
    DisposableEffect(owner, webdav, plugins) {
        var sawFirstStart = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                if (sawFirstStart) plugins.autoRefreshSubscriptionsIfNeeded()
                sawFirstStart = true
            } else if (event == Lifecycle.Event.ON_STOP) {
                scope.launch {
                    runCatching { IdjApp.instance.musicPlayer.persistSession(force = true) }
                    webdav.autoSyncIfNeeded(app.iduanju.data.WebDAVSync.EXIT_SYNC_THROTTLE_MS)
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}
