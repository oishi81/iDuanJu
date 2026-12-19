package app.iduanju.ui.tv.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.iduanju.IdjApp
import app.iduanju.core.plugin.PluginManifest
import app.iduanju.core.plugin.PluginSubscription
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.player.speedText
import app.iduanju.ui.theme.IdjThemeColors
import app.iduanju.ui.tv.TvRoutes
import app.iduanju.ui.tv.components.LocalTvOverlayHost
import app.iduanju.ui.tv.components.TvChip
import app.iduanju.ui.tv.components.TvGroupHeader
import app.iduanju.ui.tv.components.TvHealthCard
import app.iduanju.ui.tv.components.TvIcon
import app.iduanju.ui.tv.components.TvIconView
import app.iduanju.ui.tv.components.TvListRow
import app.iduanju.ui.tv.components.TvListGroup
import app.iduanju.ui.tv.components.TvMenuOption
import app.iduanju.ui.tv.components.TvToggleSwitch
import app.iduanju.ui.tv.components.openTextEntry
import app.iduanju.ui.tv.focus.LocalTvToast
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.TvPageShell
import app.iduanju.ui.tv.theme.TvDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext

private const val ASIDE_WIDTH_DP = 240
private const val VERSION_PREFIX = "v"
private val KIND_ORDER = listOf("短剧", "长视频", "直播", "采集站", "小说", "漫画", "音乐")

private val KIND_ICONS = mapOf("短剧" to TvIcon.Bolt, "长视频" to TvIcon.Movie, "直播" to TvIcon.LiveTv, "采集站" to TvIcon.Dns, "video" to TvIcon.Movie, "shortdrama" to TvIcon.Bolt, "live" to TvIcon.LiveTv, "novel" to TvIcon.File, "comic" to TvIcon.File, "music" to TvIcon.Play)

/** 片源管理（原型 sources.js）：健康概览、按类型分组的开关（整组全开 / 全停）、从网址添加、播放设置。 */
@Composable
fun TvSourcesScreen() {
    val app = IdjApp.instance
    val store = app.plugins
    val adult = app.settings.adultUnlocked
    val adult = app.cms.adultUnlocked
    val plugins = store.plugins.filter { adult || !it.adult }
    val subscriptions = store.subscriptions.toList()
    val adultPluginCount = store.plugins.count { it.adult }
    val adultSubCount = subscriptions.sumOf { sub -> sub.plugins.count { it.adult == true } }
    val updates = newestUpdates(plugins, subscriptions, adult)
    TvPage(routeKey = TvRoutes.SOURCES, initialFocus = { plugins.firstOrNull()?.let { "sources:toggle:${it.id}" } ?: "sources:add:url" }) {
        TvPageShell {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 700.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceXxl)) {
                        SourcesAside(plugins, updates.size, subscriptions.size, Modifier.width(ASIDE_WIDTH_DP.dp))
                        SourcesMain(plugins, subscriptions, updates, adult, adultPluginCount, adultSubCount, Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
                        SourcesAside(plugins, updates.size, subscriptions.size, Modifier.fillMaxWidth())
                        SourcesMain(plugins, subscriptions, updates, adult, adultPluginCount, adultSubCount, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** 右栏：按类型分组的开关、已导入订阅、添加片源、成人内容开关、播放设置。 */
@Composable
private fun SourcesMain(
    plugins: List<PluginStore.Installed>,
    subscriptions: List<PluginSubscription>,
    updates: Map<String, String>,
    adult: Boolean,
    adultPluginCount: Int,
    adultSubCount: Int,
    modifier: Modifier,
) {
    val toast = LocalTvToast.current
    val host = LocalTvOverlayHost.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val speed = remember { mutableStateOf(PlayerPrefs.getSpeed(ctx)) }
    val autoNext = remember { mutableStateOf(PlayerPrefs.getAutoNext(ctx)) }
    val onInstall: (String) -> Unit = { url -> scope.launch { install(url, host, scope, toast) } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(TvDimens.spaceXl)) {
        pluginGroups(plugins).forEach { (kind, list) -> KindGroup(kind, list, updates, toast) }
        if (subscriptions.isNotEmpty()) SubscriptionsSection(subscriptions, host, scope, toast)
        AddSection(host, onInstall)
        AdultSection(adult, adultPluginCount, adultSubCount, host, toast)
        PlaybackSection(speed, autoNext, ctx, host, toast)
    }
}

private suspend fun install(
    url: String,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    scope: kotlinx.coroutines.CoroutineScope,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    val text = url.trim()
    if (text.isEmpty()) return
    val store = IdjApp.instance.plugins
    val outcome = withContext(Dispatchers.IO) {
        runCatching { store.interpret(text) }
    }
    outcome.fold(
        onSuccess = { pasted ->
            when (pasted) {
                is PluginStore.Pasted.Plugin -> toast.show("已安装「${pasted.rec.name}」${pasted.rec.version}")
                is PluginStore.Pasted.Subscription -> {
                    toast.show("已添加订阅「${pasted.sub.name}」（共 ${pasted.sub.plugins.size} 个插件）")
                    openSubscriptionPicker(pasted.sub, host, scope, toast)
                }
                is PluginStore.Pasted.TVBox -> {
                    IdjApp.instance.settings.updateShowTVBoxTab(true)
                    val tvMsg = runCatching {
                        when (val r = IdjApp.instance.tvbox.importText(pasted.source)) {
                            is app.iduanju.tvbox.ImportResult.Imported -> {
                                val parts = buildList {
                                    if (r.repo.sites.isNotEmpty()) add("${r.repo.sites.size} 个站点")
                                    if (r.repo.lives.isNotEmpty()) add("${r.repo.lives.size} 个直播源")
                                }.joinToString(" · ").ifEmpty { "0 个站点" }
                                "已导入 TVBox「${r.repo.name}」（$parts）"
                            }
                            is app.iduanju.tvbox.ImportResult.Depot -> "已添加 TVBox 多仓「${r.depot.name}」"
                            is app.iduanju.tvbox.ImportResult.Attachment -> "已保存 TVBox 附件「${r.name}」"
                        }
                    }.getOrElse { it.message ?: "TVBox 导入失败" }
                    toast.show(tvMsg)
                }
            }
        },
        onFailure = {
            toast.show((it as? app.iduanju.core.plugin.PluginException)?.friendly ?: (it.message ?: "安装失败"))
        },
    )
}

@Composable
private fun SubscriptionsSection(
    subscriptions: List<app.iduanju.core.plugin.PluginSubscription>,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    scope: kotlinx.coroutines.CoroutineScope,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    Column {
        TvGroupHeader("已添加订阅 · ${subscriptions.size}")
        TvListGroup {
            subscriptions.forEachIndexed { idx, sub ->
                val title = sub.name.ifEmpty { sub.url }
                val subText = if (!sub.error.isNullOrBlank()) "刷新异常：${sub.error}" else "${sub.plugins.size} 个插件 · 按 OK 选择安装或更新"
                TvListRow(
                    key = "sources:sub:$idx",
                    title = title,
                    subtitle = subText,
                    icon = TvIcon.CloudDownload,
                    onClick = { openSubscriptionPicker(sub, host, scope, toast) },
                )
            }
        }
    }
}

private fun openSubscriptionPicker(
    sub: app.iduanju.core.plugin.PluginSubscription,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    scope: kotlinx.coroutines.CoroutineScope,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    val store = IdjApp.instance.plugins
    val adultUnlocked = IdjApp.instance.settings.adultUnlocked
    val adultUnlocked = IdjApp.instance.cms.adultUnlocked
    val installedIds = store.plugins.associateBy { it.id }
    val visibleEntries = sub.plugins.filter { it.adult != true || adultUnlocked }
    val videoEntries = visibleEntries.filter { it.type?.let(PluginStore::isPlayableVideoType) ?: true }

    val options = buildList {
        if (videoEntries.isNotEmpty()) {
            add(
                TvMenuOption(
                    key = "install-all-video",
                    label = "一键安装常用影视/短剧/直播源（${videoEntries.size} 个）",
                    detail = "跳过未解锁的隐藏片源，失败项不影响其余安装",
                ) {
                    scope.launch {
                        toast.show("正在后台安装 ${videoEntries.size} 个片源…")
                        val (ok, fail) = withContext(Dispatchers.IO) {
                            var s = 0
                            var f = 0
                            for (e in videoEntries) {
                                runCatching { store.interpret(e.manifest, "订阅：${sub.name}", e.name) }
                                    .onSuccess { s++ }
                                    .onFailure { f++ }
                            }
                            s to f
                        }
                        toast.show("订阅安装完成：成功 $ok 个" + if (fail > 0) "，跳过 $fail 个" else "")
                    }
                },
            )
        }
        add(
            TvMenuOption(key = "refresh-sub", label = "刷新订阅列表", detail = sub.url) {
                scope.launch {
                    val refreshed = withContext(Dispatchers.IO) { store.refreshSubscription(sub.url) }
                    toast.show(
                        if (refreshed?.error != null) "刷新失败：${refreshed.error}"
                        else "已刷新「${refreshed?.name?.ifEmpty { sub.name } ?: sub.name}」",
                    )
                }
            },
        )
        visibleEntries.forEach { entry ->
            val inst = installedIds[entry.id]
            val badge = when {
                inst == null -> "未安装"
                entry.version != null && inst.version != entry.version -> "已装 v${inst.version} → v${entry.version}"
                else -> "已装 v${inst.version}"
            }
            add(
                TvMenuOption(
                    key = "pkg:${entry.id}",
                    label = entry.name,
                    detail = badge,
                    isSelected = inst != null,
                ) {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            runCatching {
                                store.interpret(entry.manifest, "订阅：${sub.name}", entry.name)
                                "已安装「${entry.name}」"
                            }.getOrElse {
                                (it as? app.iduanju.core.plugin.PluginException)?.friendly ?: (it.message ?: "安装失败")
                            }
                        }
                        toast.show(msg)
                    }
                },
            )
        }
    }
    host.menu(sub.name.ifEmpty { "订阅详情" }, "按 OK 即可安装或更新对应片源", options)
}

private fun newestUpdates(
    plugins: List<PluginStore.Installed>,
    subscriptions: List<PluginSubscription>,
    adult: Boolean,
): Map<String, String> {
    val installed = plugins.associateBy { it.id }
    val updates = mutableMapOf<String, String>()
    subscriptions.forEach { sub ->
        sub.plugins.forEach entryLoop@{ entry ->
            if (entry.adult == true && !adult) return@entryLoop
            val version = entry.version ?: return@entryLoop
            val current = updates[entry.id] ?: installed[entry.id]?.version ?: return@entryLoop
            if (PluginManifest.compare(version, current) > 0) updates[entry.id] = version
        }
    }
    return updates
}

/** 左栏：标题、说明与健康卡。 */
@Composable
private fun SourcesAside(plugins: List<PluginStore.Installed>, updates: Int, subscriptions: Int, modifier: Modifier = Modifier) {
    val c = IdjThemeColors
    val enabled = plugins.count { it.enabled }
    val subCount = maxOf(subscriptions, plugins.count { it.origin.startsWith("订阅") })
    Column(modifier, verticalArrangement = Arrangement.spacedBy(TvDimens.spaceMd)) {
        Text("片源管理", color = c.text, fontSize = TvDimens.textDisplay, fontWeight = FontWeight.ExtraBold)
        Text("启用或停用片源会立即影响首页频道、搜索和找剧。插件在独立沙箱中运行，彼此的 Cookie 与存储互相隔离。", color = c.secondary, fontSize = TvDimens.textMeta)
        TvHealthCard("$enabled/${plugins.size}", "已启用", Modifier.fillMaxWidth())
        TvHealthCard("$updates", "可更新", Modifier.fillMaxWidth())
        TvHealthCard("$subCount", "订阅源", Modifier.fillMaxWidth())
    }
}

private fun pluginGroups(plugins: List<PluginStore.Installed>): List<Pair<String, List<PluginStore.Installed>>> =
    plugins.groupBy { kindLabel(it) }.entries.sortedBy { (kind, _) -> KIND_ORDER.indexOf(kind).takeIf { it >= 0 } ?: KIND_ORDER.size }.map { it.key to it.value }

private fun kindLabel(p: PluginStore.Installed): String = when (p.type) { "video" -> "长视频"; "shortdrama" -> "短剧"; "live" -> "直播"; "comic" -> "漫画"; "novel" -> "小说"; "music" -> "音乐"; else -> p.type }

/** 按类型分组：标题 + 全开 / 全停，组内每行可聚焦，OK 切换且焦点不动。 */
@Composable
private fun KindGroup(
    kind: String,
    list: List<PluginStore.Installed>,
    updates: Map<String, String>,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    val plugins = IdjApp.instance.plugins
    Column {
        TvGroupHeader("$kind · ${list.size}", actions = {
            TvChip("sources:group:$kind:on", "全开", { plugins.setEnabledBatch(list.map { it.id }.toSet(), true); toast.show("已全部启用 ${list.size} 个片源") })
            TvChip("sources:group:$kind:off", "全停", { plugins.setEnabledBatch(list.map { it.id }.toSet(), false); toast.show("已全部停用 ${list.size} 个片源") })
        })
        TvListGroup { list.forEach { p -> SourceRow(p, kind, updates[p.id], toast) } }
    }
}

/** 片源行：名称 +「可更新」徽标、版本 · 来源 · 状态，右侧开关；OK 切换，焦点不动。 */
@Composable
private fun SourceRow(p: PluginStore.Installed, kind: String, update: String?, toast: app.iduanju.ui.tv.focus.TvToast) {
    val plugins = IdjApp.instance.plugins
    val version = p.version.withVersionPrefix()
    val subtitle = "$version · ${p.origin} · ${if (p.enabled) "已启用" else "已停用"}" +
        (update?.let { " · 可更新至 ${it.withVersionPrefix()}" } ?: "")
    TvListRow(key = "sources:toggle:${p.id}", title = p.name, onClick = { plugins.setEnabled(p.id, !p.enabled); toast.show("${if (!p.enabled) "已启用" else "已停用"}「${p.name}」") },
        icon = KIND_ICONS[p.type] ?: TvIcon.Extension, subtitle = subtitle, zone = "sources:list:$kind",
        trailing = { TvToggleSwitch(p.enabled) })
}

private fun String.withVersionPrefix() = if (startsWith(VERSION_PREFIX) || isEmpty()) this else VERSION_PREFIX + this

/** 添加片源：支持遥控器屏幕键盘输入或同局域网手机扫码一键推送网址。 */
@Composable
private fun AddSection(host: app.iduanju.ui.tv.components.TvOverlayHost, onInstall: (String) -> Unit) {
    val spec = app.iduanju.ui.tv.components.TvTextEntrySpec(title = "从网址添加片源", placeholder = "插件包或订阅 json 地址", snippets = listOf("https://", "http://", ".json"), onSubmit = onInstall)
    val spec = app.iduanju.ui.tv.components.TvTextEntrySpec(title = "从网址添加片源", placeholder = "插件包、订阅 json 或 TVBox 地址", snippets = listOf("https://", "http://", ".json"), onSubmit = onInstall)
    Column {
        TvGroupHeader("添加片源")
        TvListGroup { TvListRow("sources:add:url", "扫码或从网址添加", { openTextEntry(host, spec) }, icon = TvIcon.Link, subtitle = "支持手机扫码推送或屏幕键盘输入订阅 / 插件地址") }
    }
}

/** 成人内容开关：默认隐藏，确认满 18 周岁后在片源列表、订阅、首页与搜索中显示。 */
@Composable
private fun AdultSection(
    adult: Boolean,
    adultPluginCount: Int,
    adultSubCount: Int,
    host: app.iduanju.ui.tv.components.TvOverlayHost,
    toast: app.iduanju.ui.tv.focus.TvToast,
) {
    val settings = IdjApp.instance.settings
    val cms = IdjApp.instance.cms
    val detailHint = buildList {
        if (adultPluginCount > 0) add("已装 $adultPluginCount 个")
        if (adultSubCount > 0) add("订阅含 $adultSubCount 个")
    }.joinToString(" · ")
    val subtitle = if (adult) {
        "已开启显示" + (if (detailHint.isNotEmpty()) "（$detailHint）" else "") + " · 按 OK 立即隐藏"
    } else {
        "成人插件 / 订阅条目 · 仅限年满 18 周岁" + (if (detailHint.isNotEmpty()) "（$detailHint）" else "")
        "成人插件 / 采集站 / 订阅条目 · 仅限年满 18 周岁" + (if (detailHint.isNotEmpty()) "（$detailHint）" else "")
    }
    Column {
        TvGroupHeader("成人内容（默认隐藏）")
        TvListGroup {
            TvListRow(
                key = "sources:adult",
                title = "显示成人片源",
                onClick = {
                    if (adult) {
                        settings.adultUnlocked = false
                        cms.adultUnlocked = false
                        toast.show("已隐藏成人片源")
                    } else {
                        host.confirm(
                            title = "显示成人片源？",
                            message = "请确认你已年满 18 周岁。开启后将显示已安装与订阅中的 18+ 片源，随时可在此关闭。",
                            confirmLabel = "确认已满 18 岁",
                        ) {
                            settings.adultUnlocked = true
                            cms.adultUnlocked = true
                            toast.show("已开启成人片源")
                        }
                    }
                },
                icon = TvIcon.Movie,
                subtitle = subtitle,
                trailing = { TvToggleSwitch(adult) },
            )
        }
    }
}

/** 播放设置：默认倍速（菜单）与自动连播（行内开关）。 */
@Composable
private fun PlaybackSection(speed: androidx.compose.runtime.MutableState<Float>, autoNext: androidx.compose.runtime.MutableState<Boolean>, ctx: android.content.Context, host: app.iduanju.ui.tv.components.TvOverlayHost, toast: app.iduanju.ui.tv.focus.TvToast) {
    Column {
        TvGroupHeader("播放设置")
        TvListGroup {
            TvListRow("sources:speed", "默认倍速", { openSpeedMenu(host, speed, ctx) }, icon = TvIcon.Speed, trailing = { ValueTrailing(speedText(speed.value)) })
            TvListRow("sources:autonext", "自动连播", { autoNext.value = !autoNext.value; PlayerPrefs.setAutoNext(ctx, autoNext.value); toast.show(if (autoNext.value) "已开启自动连播" else "已关闭自动连播") },
                icon = TvIcon.SkipNext, subtitle = "播完自动进入下一集", trailing = { TvToggleSwitch(autoNext.value) })
        }
    }
}

private fun openSpeedMenu(host: app.iduanju.ui.tv.components.TvOverlayHost, speed: androidx.compose.runtime.MutableState<Float>, ctx: android.content.Context) {
    host.menu("默认倍速", "选 1.0× 即恢复原速", app.iduanju.ui.tv.player.PLAYER_SPEEDS.map { s ->
        TvMenuOption("speed:$s", speedText(s), isSelected = s == speed.value) { speed.value = s; PlayerPrefs.setSpeed(ctx, s) }
    })
}

@Composable
private fun ValueTrailing(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = IdjThemeColors.secondary, fontSize = TvDimens.textMeta)
        TvIconView(TvIcon.ChevronRight, tint = IdjThemeColors.secondary)
    }
}
