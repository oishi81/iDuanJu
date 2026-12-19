package app.iduanju.ui.tv.mine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.BuildConfig
import app.iduanju.IdjApp
import app.iduanju.data.WatchProgress
import app.iduanju.ui.player.DanmakuPrefs
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.player.speedText
import kotlin.math.abs
import kotlin.math.roundToInt
import app.iduanju.ui.theme.IdjThemeColors
import app.iduanju.ui.tv.TvRoutes
import app.iduanju.ui.tv.components.LocalTvOverlayHost
import app.iduanju.ui.tv.components.TvButton
import app.iduanju.ui.tv.components.TvChipRow
import app.iduanju.ui.tv.components.TvContinueCard
import app.iduanju.ui.tv.components.TvGroupHeader
import app.iduanju.ui.tv.components.TvIcon
import app.iduanju.ui.tv.components.TvIconView
import app.iduanju.ui.tv.components.TvListGroup
import app.iduanju.ui.tv.components.TvListRow
import app.iduanju.ui.tv.components.TvMenuOption
import app.iduanju.ui.tv.components.TvPosterCard
import app.iduanju.ui.tv.components.TvShelf
import app.iduanju.ui.tv.components.TvShelfMoreTile
import app.iduanju.ui.tv.components.TvTag
import app.iduanju.ui.tv.components.TvToggleSwitch
import app.iduanju.ui.tv.components.TvTopTab
import app.iduanju.ui.tv.components.openTextEntry
import app.iduanju.ui.tv.focus.LocalTvNavigate
import app.iduanju.ui.tv.focus.LocalTvToast
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.TvPageShell
import app.iduanju.ui.tv.home.HomeShelfTitle
import app.iduanju.ui.tv.source.TvSourceRepo
import app.iduanju.ui.tv.theme.TvDimens
import kotlinx.coroutines.launch

private const val CONTINUE_LIMIT = 10
private const val FAVORITES_LIMIT = 6
private val ObsidianCardBg = Color(0xFF14151B)
private val ObsidianCardBorder = Color.White.copy(alpha = 0.09f)

/**
 * 「我的 / 设置工作台」（对齐 PC 端 PluginsScreen 三段式工作台）：
 * 顶部分段胶囊：片库与账号 | 插件与订阅 | 设置与同步，一屏直达、层次清爽。
 */
@Composable
fun TvMineScreen() {
    val navigate = LocalTvNavigate.current
    val toast = LocalTvToast.current
    val scope = rememberCoroutineScope()
    val backup = rememberMineBackupActions()
    val idj = IdjApp.instance
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0: 片库与账号, 1: 插件与订阅, 2: 设置与同步

    TvPage(routeKey = TvRoutes.MINE, initialFocus = { "mine:subtab:$subTab" }) { memory ->
        val continueScroll = app.iduanju.ui.tv.focus.TvMemory.stateOf(memory, "shelf-scroll:continue") { androidx.compose.foundation.ScrollState(0) }
        val favoritesScroll = app.iduanju.ui.tv.focus.TvMemory.stateOf(memory, "shelf-scroll:favorites") { androidx.compose.foundation.ScrollState(0) }
        val actions = mineActions(navigate, scope, toast)

        TvPageShell {
            // PC 端同款顶部工作台通栏：分段胶囊 + 右侧状态统计胶囊
            MineWorkbenchHeader(
                subTab = subTab,
                pluginCount = idj.plugins.plugins.count { idj.settings.adultUnlocked || !it.adult },
                pluginCount = idj.plugins.plugins.count { idj.cms.adultUnlocked || !it.adult },
                onSelect = { subTab = it },
            )

            Spacer(Modifier.height(TvDimens.spaceLg))

            when (subTab) {
                0 -> LibraryOverviewTab(
                    continueScroll = continueScroll,
                    favoritesScroll = favoritesScroll,
                    actions = actions,
                    onPlay = { navigate(app.iduanju.ui.Routes.resume(it)) },
                )
                1 -> PluginsSummaryTab(actions = actions)
                else -> SettingsSyncTab(actions = actions, backup = backup)
            }
        }
    }
}

@Composable
private fun MineWorkbenchHeader(subTab: Int, pluginCount: Int, onSelect: (Int) -> Unit) {
    val c = IdjThemeColors
    val lib = IdjApp.instance.library
    val plugins = IdjApp.instance.plugins.plugins
    val enabled = plugins.count { it.enabled && app.iduanju.plugin.PluginStore.isPlayableVideoType(it.type) }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd),
    ) {
        // 品牌标识
        Box(
            Modifier
                .size(28.dp)
                .background(Brush.horizontalGradient(listOf(c.accent, Color(0xFFA8DF28))), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("i", color = c.onAccent, fontSize = TvDimens.textBody, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic)
        }

        // PC 端同款顶部分段胶囊 Tab
        TvChipRow(Modifier.weight(1f)) {
            TvTopTab("mine:subtab:0", "片库与账号", isSelected = subTab == 0, onClick = { onSelect(0) }, zone = "mine:tabs")
            TvTopTab("mine:subtab:1", "插件与订阅 ($pluginCount)", isSelected = subTab == 1, onClick = { onSelect(1) }, zone = "mine:tabs")
            TvTopTab("mine:subtab:2", "设置与同步", isSelected = subTab == 2, onClick = { onSelect(2) }, zone = "mine:tabs")
        }

        // 右侧精致概览统计条
        Row(
            Modifier
                .background(ObsidianCardBg, RoundedCornerShape(999.dp))
                .border(1.dp, ObsidianCardBorder, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactStat(lib.history.size.toString(), "历史")
            CompactStat(lib.favorites.size.toString(), "收藏")
            CompactStat("$enabled/${plugins.size}", "片源")
        }
    }
}

@Composable
private fun CompactStat(value: String, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        Text(value, color = IdjThemeColors.text, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = IdjThemeColors.secondary, fontSize = 11.sp)
    }
}

/** Tab 0：片库与账号（继续观看 + 我的收藏 + 快捷资料库入口） */
@Composable
private fun LibraryOverviewTab(
    continueScroll: androidx.compose.foundation.ScrollState,
    favoritesScroll: androidx.compose.foundation.ScrollState,
    actions: MineActions,
    onPlay: (WatchProgress) -> Unit,
) {
    val lib = IdjApp.instance.library
    ContinueShelf(continueScroll, onAll = actions.onHistory, onPlay = onPlay)
    FavoritesShelf(favoritesScroll, onOpen = actions.onFavorites)
    Spacer(Modifier.height(TvDimens.spaceLg))
    TvGroupHeader("资料库管理")
    TvListGroup(Modifier.fillMaxWidth()) {
        TvListRow("mine:row:history", "观看历史", actions.onHistory, icon = TvIcon.History, subtitle = "续看进度支持通过 WebDAV 多端双向同步", trailing = { CountTrailing(lib.history.size) })
        TvListRow("mine:row:favorites", "我的收藏", actions.onFavorites, icon = TvIcon.HeartOutline, subtitle = "集中管理收藏剧集，一键播放或移出", trailing = { CountTrailing(lib.favorites.size) })
    }
}

/** Tab 1：插件与订阅（快捷总览 + 成人片源开关 + 直达完整片源工作台） */
@Composable
private fun PluginsSummaryTab(actions: MineActions) {
    val app = IdjApp.instance
    val store = app.plugins
    val adult = app.settings.adultUnlocked
    val adult = app.cms.adultUnlocked
    val visiblePlugins = store.plugins.filter { adult || !it.adult }
    val enabledCount = visiblePlugins.count { it.enabled }
    val adultPluginCount = store.plugins.count { it.adult }
    val adultSubCount = store.subscriptions.sumOf { sub -> sub.plugins.count { it.adult == true } }
    val host = LocalTvOverlayHost.current
    val toast = LocalTvToast.current

    // 顶部三张 PC 风格状态卡片
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd)) {
        MetricCard("已启用片源", "$enabledCount / ${visiblePlugins.size}", "实时同步首页与搜索", Modifier.weight(1f))
        MetricCard("已添加订阅", "${store.subscriptions.size} 个", "支持一键批量安装更新", Modifier.weight(1f))
        MetricCard("成人片源", if (adult) "已解锁" else "已隐藏", if (adultSubCount > 0) "订阅含 $adultSubCount 个" else "默认隐藏保护隐私", Modifier.weight(1f), highlight = adult)
    }

    Spacer(Modifier.height(TvDimens.spaceXl))

    TvGroupHeader("片源与订阅管理")
    TvListGroup(Modifier.fillMaxWidth()) {
        TvListRow(
            key = "mine:plugins:open",
            title = "进入完整片源与订阅管理",
            onClick = actions.onSources,
            icon = TvIcon.Extension,
            subtitle = "按分类批量开关片源、手机扫码推送订阅网址、一键安装更新",
            trailing = { CountTrailing(visiblePlugins.size, suffix = " 个片源") },
        )
        val detailHint = buildList {
            if (adultPluginCount > 0) add("已装 $adultPluginCount 个")
            if (adultSubCount > 0) add("订阅含 $adultSubCount 个")
        }.joinToString(" · ")
        TvListRow(
            key = "mine:plugins:adult",
            title = "显示成人片源（18+）",
            onClick = {
                if (adult) {
                    app.settings.adultUnlocked = false
                    app.cms.adultUnlocked = false
                    toast.show("已隐藏成人片源")
                } else {
                    host.confirm(
                        title = "显示成人片源？",
                        message = "请确认你已年满 18 周岁。开启后将显示已安装与订阅中的 18+ 片源，随时可在此关闭。",
                        confirmLabel = "确认已满 18 岁",
                    ) {
                        app.settings.adultUnlocked = true
                        app.cms.adultUnlocked = true
                        toast.show("已开启成人片源")
                    }
                }
            },
            icon = TvIcon.Movie,
            subtitle = if (adult) {
                "已开启显示" + (if (detailHint.isNotEmpty()) "（$detailHint）" else "") + " · 按 OK 立即隐藏"
            } else {
                "默认隐藏 · 仅限年满 18 周岁" + (if (detailHint.isNotEmpty()) "（$detailHint）" else "")
            },
            trailing = { TvToggleSwitch(adult) },
        )
    }
}

/** Tab 2：设置与同步（对齐 PC 端「设置与同步」双栏卡片工作台） */
@Composable
private fun SettingsSyncTab(actions: MineActions, backup: MineBackupActions) {
    val ctx = LocalContext.current
    val host = LocalTvOverlayHost.current
    val toast = LocalTvToast.current
    val speed = remember { mutableStateOf(PlayerPrefs.getSpeed(ctx)) }
    val autoNext = remember { mutableStateOf(PlayerPrefs.getAutoNext(ctx)) }
    val danmakuOn = remember { mutableStateOf(PlayerPrefs.getDanmaku(ctx)) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val twoCol = maxWidth >= 680.dp
        if (twoCol) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
                    PlaybackSettingsCard(speed, autoNext, ctx, host, toast)
                    DanmakuSettingsCard(danmakuOn, ctx, host, toast)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
                    SyncBackupCard(actions, backup)
                    UpdateInterfaceCard(actions)
                }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
                PlaybackSettingsCard(speed, autoNext, ctx, host, toast)
                DanmakuSettingsCard(danmakuOn, ctx, host, toast)
                SyncBackupCard(actions, backup)
                UpdateInterfaceCard(actions)
            }
        }
    }
    Text(
        FOOTNOTE + " i短剧 " + BuildConfig.VERSION_NAME,
        color = IdjThemeColors.secondary.copy(alpha = 0.72f),
        fontSize = TvDimens.textSmall,
        modifier = Modifier.padding(top = TvDimens.spaceXl),
    )
}

@Composable
private fun MetricCard(title: String, value: String, subtitle: String, modifier: Modifier, highlight: Boolean = false) {
    val c = IdjThemeColors
    val shape = RoundedCornerShape(TvDimens.cardRadius)
    Column(
        modifier
            .background(ObsidianCardBg, shape)
            .border(1.dp, if (highlight) c.accent.copy(alpha = 0.36f) else ObsidianCardBorder, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = c.secondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(value, color = if (highlight) c.accent else c.text, fontSize = 20.sp, fontWeight = FontWeight.Black, maxLines = 1)
        Text(subtitle, color = c.secondary.copy(alpha = 0.8f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlaybackSettingsCard(
    speed: androidx.compose.runtime.MutableState<Float>,
    autoNext: androidx.compose.runtime.MutableState<Boolean>,
    ctx: android.content.Context,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    Column {
        TvGroupHeader("播放偏好")
        TvListGroup(Modifier.fillMaxWidth()) {
            TvListRow(
                key = "mine:set:speed",
                title = "默认播放倍速",
                onClick = {
                    host.menu("默认倍速", "选 1.0× 即恢复原速", app.iduanju.ui.tv.player.PLAYER_SPEEDS.map { s ->
                        TvMenuOption("speed:$s", speedText(s), isSelected = s == speed.value) {
                            speed.value = s
                            PlayerPrefs.setSpeed(ctx, s)
                        }
                    })
                },
                icon = TvIcon.Speed,
                subtitle = "新开剧集时默认应用此播放倍速",
                trailing = { TextTrailing(speedText(speed.value)) },
            )
            TvListRow(
                key = "mine:set:autonext",
                title = "自动连播下一集",
                onClick = {
                    autoNext.value = !autoNext.value
                    PlayerPrefs.setAutoNext(ctx, autoNext.value)
                    toast.show(if (autoNext.value) "已开启自动连播" else "已关闭自动连播")
                },
                icon = TvIcon.SkipNext,
                subtitle = "当前集播完后自动切入下一集",
                trailing = { TvToggleSwitch(autoNext.value) },
            )
        }
    }
}

@Composable
private fun DanmakuSettingsCard(
    danmakuOn: androidx.compose.runtime.MutableState<Boolean>,
    ctx: android.content.Context,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    Column {
        TvGroupHeader("电视弹幕偏好")
        TvListGroup(Modifier.fillMaxWidth()) {
            TvListRow(
                key = "mine:dm:toggle",
                title = "默认开启弹幕",
                onClick = {
                    danmakuOn.value = !danmakuOn.value
                    PlayerPrefs.setDanmaku(ctx, danmakuOn.value)
                    toast.show(if (danmakuOn.value) "已默认开启弹幕" else "已默认关闭弹幕")
                },
                icon = TvIcon.Bolt,
                subtitle = "支持片源进入播放器时自动显示弹幕",
                trailing = { TvToggleSwitch(danmakuOn.value) },
            )
            TvListRow(
                key = "mine:dm:font",
                title = "弹幕字号大小",
                onClick = {
                    host.menu(
                        title = "弹幕字号大小",
                        subtitle = "客厅大屏推荐 26sp～40sp（165%～250%）",
                        options = DanmakuPrefs.TV_FONT_PRESETS.map { (label, scale) ->
                            TvMenuOption(
                                key = "mine-dm-font:${(scale * 100f).roundToInt()}",
                                label = label,
                                detail = "${(scale * 100f).roundToInt()}%",
                                isSelected = abs(DanmakuPrefs.fontScale - scale) < 0.08f,
                            ) {
                                DanmakuPrefs.fontScale = scale
                            }
                        },
                    )
                },
                icon = TvIcon.Quality,
                subtitle = "最高支持 40sp（250%）巨幕字号",
                trailing = { TextTrailing("${DanmakuPrefs.fontPercent}% · ${DanmakuPrefs.fontSp.roundToInt()}sp") },
            )
            TvListRow(
                key = "mine:dm:speed",
                title = "弹幕滚动速度",
                onClick = {
                    host.menu(
                        title = "弹幕滚动速度",
                        subtitle = "7 档速度，从 16s 超慢到 3.8s 飞速",
                        options = DanmakuPrefs.SPEED_LABELS.indices.map { idx ->
                            TvMenuOption(
                                key = "mine-dm-speed:$idx",
                                label = DanmakuPrefs.SPEED_LABELS[idx],
                                detail = DanmakuPrefs.SPEED_DURATION_LABELS[idx],
                                isSelected = DanmakuPrefs.speedLevel == idx,
                            ) {
                                DanmakuPrefs.speedLevel = idx
                            }
                        },
                    )
                },
                icon = TvIcon.Speed,
                subtitle = "7 档流速可选，大屏观影更舒适",
                trailing = { TextTrailing("${DanmakuPrefs.speedLabel} · ${DanmakuPrefs.speedDurationLabel}") },
            )
            TvListRow(
                key = "mine:dm:area",
                title = "弹幕显示区域",
                onClick = {
                    host.menu(
                        title = "弹幕显示区域",
                        subtitle = "限制弹幕占据画面顶部的最大比例",
                        options = DanmakuPrefs.AREA_LABELS.indices.map { idx ->
                            TvMenuOption(
                                key = "mine-dm-area:$idx",
                                label = DanmakuPrefs.AREA_LABELS[idx],
                                isSelected = DanmakuPrefs.areaLevel == idx,
                            ) {
                                DanmakuPrefs.areaLevel = idx
                            }
                        },
                    )
                },
                icon = TvIcon.Grid,
                trailing = { TextTrailing(DanmakuPrefs.areaLabel) },
            )
        }
    }
}

@Composable
private fun SyncBackupCard(actions: MineActions, backup: MineBackupActions) {
    Column {
        TvGroupHeader("多端同步与数据迁移")
        TvListGroup(Modifier.fillMaxWidth()) {
            TvListRow("mine:row:webdav", "WebDAV 多端同步", actions.onWebdav, icon = TvIcon.CloudUpload, subtitle = "iOS / Android / PC 双向合并进度、收藏与已装插件", trailing = { TextTrailing(IdjApp.instance.webdav.statusBadge ?: "未配置") })
            TvListRow("mine:row:export", "导出完整备份（.idjbackup）", backup.export, icon = TvIcon.File, subtitle = "打包观看进度、收藏与删除记录")
            TvListRow("mine:row:restore", "从备份文件恢复", backup.restore, icon = TvIcon.Restore, subtitle = "智能合并导入，不覆盖本机更新的观看进度")
        }
    }
}

@Composable
private fun UpdateInterfaceCard(actions: MineActions) {
    Column {
        TvGroupHeader("更新与界面")
        TvListGroup(Modifier.fillMaxWidth()) {
            TvListRow("mine:row:update", "检查更新", actions.onUpdate, icon = TvIcon.Refresh, subtitle = "当前版本", trailing = { TextTrailing(BuildConfig.VERSION_NAME) })
            TvListRow("mine:row:auto-update", "自动检测更新", actions.onToggleAutoUpdate, icon = TvIcon.Refresh, subtitle = "启动时自动检查 GitHub 新版本", trailing = { TvToggleSwitch(IdjApp.instance.updater.autoCheckEnabled) })
            TvListRow("mine:row:update-mirror", "更新加速镜像", actions.onUpdateMirror, icon = TvIcon.CloudUpload, subtitle = "国内更新可填 https://gh-proxy.com/", trailing = { TextTrailing(IdjApp.instance.updater.mirrorLabel) })
            TvListRow("mine:row:mobile-ui", "切换为触屏手机/平板界面", actions.onSwitchMobile, icon = TvIcon.Grid, subtitle = "返回常规触控模式")
        }
    }
}

@Composable
private fun ContinueShelf(scroll: androidx.compose.foundation.ScrollState, onAll: () -> Unit, onPlay: (WatchProgress) -> Unit) {
    val records = IdjApp.instance.library.continueWatching.filter { TvSourceRepo.isShowVisible(it.seriesId) }.take(CONTINUE_LIMIT)
    if (records.isEmpty()) return
    HomeShelfTitle("继续观看")
    TvShelf("继续观看", scroll, action = Triple("全部", "mine:continue:all", onAll), actionHeight = TvDimens.wideCardWidth * 9f / 16f) {
        records.forEach { p -> TvContinueCard(p, key = "mine:continue:${p.seriesId}", onClick = { onPlay(p) }) }
    }
}

@Composable
private fun FavoritesShelf(scroll: androidx.compose.foundation.ScrollState, onOpen: () -> Unit) {
    val lib = IdjApp.instance.library
    val shows = visibleTvFavorites(lib)
    val host = LocalTvOverlayHost.current
    val navigate = LocalTvNavigate.current
    val toast = LocalTvToast.current
    var focusTarget by remember { mutableStateOf<String?>(null) }
    var deletion by remember { mutableStateOf(0) }
    LibraryFocusAfterChange(focusTarget) { focusTarget = null }
    HomeShelfTitle("我的收藏")
    val actionLabel = if (shows.isEmpty()) "全部 0" else "管理 · 全部 ${shows.size}"
    if (shows.isEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(top = TvDimens.spaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd),
        ) {
            LibraryEmptyFade(deletion) {
                TvTag("在详情页或播放页按 ♥ 收藏，喜欢的剧会出现在这里", Modifier.padding(vertical = TvDimens.spaceXs))
            }
            TvButton("mine:fav:all", actionLabel, onOpen)
        }
        return
    }
    TvShelf("我的收藏", scroll) {
        val shelfShows = shows.take(FAVORITES_LIMIT)
        shelfShows.forEach { show ->
            val sid = show.seriesId
            key(sid) {
                LibraryDeletionItem(deletion) {
                    TvPosterCard(show, key = "mine:fav:$sid", onClick = {
                        openTvFavoriteMenu(host, navigate, show) {
                            val neighbor = neighborKey(shelfShows.map { it.seriesId }, sid)
                            lib.removeFavorite(sid)
                            deletion++
                            toast.show("已移出收藏")
                            focusTarget = neighbor?.let { "mine:fav:$it" } ?: "mine:fav:all"
                        }
                    })
                }
            }
        }
        LibraryDeletionItem(deletion) { TvShelfMoreTile("mine:fav:all", actionLabel, onOpen) }
    }
}

private class MineActions(
    val onHistory: () -> Unit,
    val onFavorites: () -> Unit,
    val onSources: () -> Unit,
    val onUpdate: () -> Unit,
    val onToggleAutoUpdate: () -> Unit,
    val onUpdateMirror: () -> Unit,
    val onSwitchMobile: () -> Unit,
    val onWebdav: () -> Unit,
)

@Composable
private fun mineActions(navigate: (String) -> Unit, scope: kotlinx.coroutines.CoroutineScope, toast: app.iduanju.ui.tv.focus.TvToast): MineActions {
    val ctx = LocalContext.current
    val host = LocalTvOverlayHost.current
    val up = IdjApp.instance.updater
    val onUpdate: () -> Unit = { scope.launch { up.manualCheck()?.let(toast::show) } }
    val onToggleAutoUpdate: () -> Unit = {
        val next = !up.autoCheckEnabled
        up.updateAutoCheckEnabled(next)
        toast.show(if (next) "已开启自动检测更新" else "已关闭自动检测更新")
    }
    val onUpdateMirror: () -> Unit = {
        openTextEntry(
            host,
            app.iduanju.ui.tv.components.TvTextEntrySpec(
                title = "更新加速镜像（留空直连 GitHub）",
                value = up.mirrorPrefix,
                placeholder = "https://gh-proxy.com/",
                snippets = app.iduanju.core.update.AppRelease.MIRROR_PRESETS,
            ) { next ->
                val err = up.setMirrorPrefix(next)
                toast.show(err ?: if (up.mirrorPrefix.isEmpty()) "已恢复直连 GitHub 更新" else "已保存镜像：${up.mirrorLabel}")
            },
        )
    }
    return MineActions(
        onHistory = { navigate(TvRoutes.HISTORY) },
        onFavorites = { navigate(TvRoutes.FAVORITES) },
        onSources = { navigate(TvRoutes.SOURCES) },
        onUpdate = onUpdate,
        onToggleAutoUpdate = onToggleAutoUpdate,
        onUpdateMirror = onUpdateMirror,
        onSwitchMobile = { app.iduanju.ui.tv.TvModePrefs.switchToMobileUi(ctx) },
        onWebdav = { navigate(TvRoutes.SYNC) },
    )
}

@Composable
private fun CountTrailing(count: Int, suffix: String = " 部") {
    Row(horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceSm), verticalAlignment = Alignment.CenterVertically) {
        Text("$count$suffix", color = IdjThemeColors.secondary, fontSize = TvDimens.textMeta)
        TvIconView(TvIcon.ChevronRight, tint = IdjThemeColors.secondary)
    }
}

@Composable
private fun TextTrailing(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceSm), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = IdjThemeColors.secondary, fontSize = TvDimens.textMeta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TvIconView(TvIcon.ChevronRight, tint = IdjThemeColors.secondary)
    }
}

private const val FOOTNOTE = "纯净壳 · 所有影视与榜单均由用户自行安装的插件提供 ·"
