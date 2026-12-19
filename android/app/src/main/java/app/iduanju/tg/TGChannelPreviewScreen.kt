package app.iduanju.tg

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.tg.*
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.*
import app.iduanju.ui.profile.SubPage
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens an external URL or explicit 「在 Telegram 中打开」 escape hatch.
 * When [preferTelegramApp] is true, prefers `tg://` so an installed Telegram client opens directly,
 * falling back to `https://t.me/...` when no `tg://` handler is installed.
 */
internal fun openExternalTelegramUrl(ctx: Context, url: String, preferTelegramApp: Boolean = false) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    if (preferTelegramApp) {
        toTgSchemeUri(trimmed)?.let { tgUri ->
            val opened = runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tgUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (opened) return
        }
    }
    val normalized = when {
        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) || trimmed.startsWith("tg://", true) -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> "https://$trimmed"
    }
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun toTgSchemeUri(url: String): String? = when (val dl = TGDeepLink.parse(url)) {
    is TGDeepLink.Bot -> dl.link.tgUrl
    is TGDeepLink.Channel -> {
        val postPart = dl.msgId?.let { "&post=$it" }.orEmpty()
        "tg://resolve?domain=${dl.username}$postPart"
    }
    is TGDeepLink.PrivateChat -> {
        val rawId = -1_000_000_000_000L - dl.chatId
        val postPart = dl.msgId?.let { "&post=$it" }.orEmpty()
        if (rawId > 0L) "tg://privatepost?channel=$rawId$postPart" else null
    }
    is TGDeepLink.Invite -> {
        val hash = dl.link.substringAfterLast("/+").takeIf { it != dl.link }
            ?: dl.link.substringAfter("/joinchat/", "")
        hash.takeIf { it.isNotEmpty() }?.let { "tg://join?invite=$it" }
    }
    null -> null
}

@Stable
internal class TGActionController(
    val openUrl: (String) -> Unit,
    val openExternalTelegram: (String) -> Unit,
    val onMedia: (TGPost, Int) -> Unit,
)

@Composable
internal fun rememberTGActions(
    onPlay: (String) -> Unit,
    chatId: Long? = null,
    channelTitleHint: String? = null,
    onPostResolved: ((TGPost) -> Unit)? = null,
): Pair<TGActionController, @Composable () -> Unit> {
    val app = IdjApp.instance
    val store = app.tg
    val td = app.tdlib
    val ctx = LocalContext.current
    val go = LocalNavigate.current
    val scope = rememberCoroutineScope()

    var botSheet by remember { mutableStateOf<TGBotLink?>(null) }
    var inviteSheet by remember { mutableStateOf<String?>(null) }
    var imageViewer by remember { mutableStateOf<TGImageViewerState?>(null) }

    val latestOnPlay by rememberUpdatedState(onPlay)
    val latestOnResolved by rememberUpdatedState(onPostResolved)
    val latestTitleHint by rememberUpdatedState(channelTitleHint)

    val openExternalTg: (String) -> Unit = remember(ctx) {
        { u -> openExternalTelegramUrl(ctx, u, preferTelegramApp = true) }
    }

    val routeUrl: (String) -> Unit = remember(ctx, td, go) {
        { rawUrl ->
            when (val dl = TGDeepLink.parse(rawUrl)) {
                is TGDeepLink.Bot -> {
                    botSheet = dl.link
                }
                is TGDeepLink.Channel -> {
                    botSheet = null
                    inviteSheet = null
                    val msgParam = dl.msgId ?: 0
                    go("tg/preview/${Uri.encode(dl.username)}?msgId=$msgParam")
                }
                is TGDeepLink.PrivateChat -> {
                    botSheet = null
                    inviteSheet = null
                    scope.launch {
                        val ready = if (td.authState.isStarting) td.waitUntilSettled() else td.authState.isReady
                        if (ready) {
                            val title = td.chats.firstOrNull { it.id == dl.chatId }?.title?.takeIf { it.isNotBlank() } ?: "频道"
                            go("tg/chat/${dl.chatId}/${Uri.encode(title)}")
                        } else {
                            GlassToast.show("私有频道链接需先登录 TDLib")
                            go("tg/tdlib")
                        }
                    }
                }
                is TGDeepLink.Invite -> {
                    botSheet = null
                    inviteSheet = dl.link
                }
                null -> openExternalTelegramUrl(ctx, rawUrl, preferTelegramApp = false)
            }
        }
    }

    val handleMedia: (TGPost, Int) -> Unit = remember(ctx, td, store, chatId) {
        { post, idx ->
            val m = post.media.getOrNull(idx)
            if (m != null) {
                if (m.kind == TGMedia.Kind.photo) {
                    val title = latestTitleHint ?: store.channel(post.channel)?.displayName ?: "@${post.channel}"
                    tgPhotoViewerFor(post, idx, title)?.let { imageViewer = it }
                } else if (m.video != null) {
                    td.cachePosts(listOf(post), chatId)
                    val sid = if (chatId != null) TGVideo.tdSid(chatId, post, idx) else TGVideo.sid(post, idx)
                    botSheet = null
                    latestOnPlay(sid)
                } else {
                    scope.launch {
                        val ready = if (td.authState.isStarting) td.waitUntilSettled() else td.authState.isReady
                        if (ready && !post.channel.startsWith("td")) {
                            GlassToast.show("正在通过 TDLib 获取视频…")
                            val resolved = runCatching { td.resolvePost(post.channel, post.msgId) }.getOrNull()
                            if (resolved != null) {
                                td.cachePosts(listOf(resolved))
                                store.replacePost(resolved)
                                latestOnResolved?.invoke(resolved)
                                val targetIdx = if (resolved.media.getOrNull(idx)?.video != null) {
                                    idx
                                } else {
                                    resolved.media.indexOfFirst { it.video != null }
                                }
                                if (targetIdx >= 0) {
                                    botSheet = null
                                    latestOnPlay(TGVideo.sid(resolved, targetIdx))
                                    return@launch
                                }
                            }
                            GlassToast.show("TDLib 未能获取视频直链，正在外部打开")
                            openExternalTg(m.link.ifEmpty { post.permalink })
                        } else {
                            GlassToast.show("视频过大，网页预览不提供直链，请登录 TDLib 或在 Telegram 中打开", long = true)
                            openExternalTg(m.link.ifEmpty { post.permalink })
                        }
                    }
                }
            }
        }
    }

    val controller = remember(routeUrl, openExternalTg, handleMedia) {
        TGActionController(
            openUrl = routeUrl,
            openExternalTelegram = openExternalTg,
            onMedia = handleMedia,
        )
    }

    val overlays: @Composable () -> Unit = {
        botSheet?.let { link ->
            TGBotSheet(
                link = link,
                onDismiss = { botSheet = null },
                onOpenUrl = routeUrl,
                onOpenExternal = openExternalTg,
                onMedia = handleMedia,
            )
        }
        inviteSheet?.let { link ->
            TGInviteSheet(
                inviteLink = link,
                onDismiss = { inviteSheet = null },
                onOpenChat = { targetChatId, title ->
                    inviteSheet = null
                    go("tg/chat/$targetChatId/${Uri.encode(title.ifBlank { "频道" })}")
                },
                onOpenLogin = {
                    inviteSheet = null
                    go("tg/tdlib")
                },
                onOpenExternal = { u ->
                    inviteSheet = null
                    openExternalTg(u)
                },
            )
        }
        imageViewer?.let { state ->
            TGImageViewerDialog(
                state = state,
                onDismiss = { imageViewer = null },
            )
        }
    }

    return controller to overlays
}

/**
 * In-app confirmation sheet for `t.me/+<hash>`, `t.me/joinchat/<hash>`, `tg://join?invite=<hash>`.
 * Checks invite via TDLib first: if already joined (`chatId != 0`), opens directly in-app;
 * otherwise shows title + member count + explicit 「加入并在应用内打开」 button.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TGInviteSheet(
    inviteLink: String,
    onDismiss: () -> Unit,
    onOpenChat: (chatId: Long, title: String) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenExternal: (String) -> Unit,
) {
    val c = IdjThemeColors
    val td = IdjApp.instance.tdlib
    val scope = rememberCoroutineScope()

    var checking by remember(inviteLink) { mutableStateOf(false) }
    var joining by remember(inviteLink) { mutableStateOf(false) }
    var info by remember(inviteLink) { mutableStateOf<TDInviteInfo?>(null) }
    var error by remember(inviteLink) { mutableStateOf<String?>(null) }

    LaunchedEffect(inviteLink) {
        val ready = if (td.authState.isStarting) td.waitUntilSettled() else td.authState.isReady
        if (!ready) return@LaunchedEffect
        checking = true
        error = null
        runCatching { td.checkInvite(inviteLink) }
            .onSuccess { checked ->
                if (checked.chatId != 0L) {
                    onOpenChat(checked.chatId, checked.title.ifBlank { "频道" })
                } else {
                    info = checked
                }
            }
            .onFailure { t ->
                error = t.message ?: "无法解析邀请链接"
            }
        checking = false
    }

    GlassBottomSheet(onDismiss, title = "Telegram 邀请链接", doneText = "关闭", scroll = true) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!td.authState.isReady && !td.authState.isStarting) {
                Text(
                    "私有频道/群组邀请链接需要先登录 TDLib 才能在应用内预览与加入（当前：${td.authState.label}）。",
                    color = c.secondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton("在 Telegram 中打开", modifier = Modifier.weight(1f), tone = ButtonTone.Tinted) {
                        onOpenExternal(inviteLink)
                    }
                    GlassButton("去登录 TDLib", modifier = Modifier.weight(1f), tone = ButtonTone.Primary) {
                        onOpenLogin()
                    }
                }
            } else if (checking) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassSpinner(size = 22.dp)
                    Text("正在检查邀请链接…", color = c.secondary, fontSize = 14.sp)
                }
            } else if (info != null) {
                val inv = info!!
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.glass)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(c.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (inv.isChannel) Icons.Outlined.Campaign else Icons.Outlined.Groups,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            inv.title.ifBlank { if (inv.isChannel) "私有频道" else "私有群组" },
                            color = c.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val kindLabel = if (inv.isChannel) "频道" else "群组"
                        val countLabel = if (inv.memberCount > 0) " · ${inv.memberCount} 位成员" else ""
                        Text("$kindLabel$countLabel", color = c.secondary, fontSize = 13.sp)
                    }
                }
                error?.let { Text(it, color = c.danger, fontSize = 13.sp) }
                GlassButton(
                    text = if (joining) "正在加入…" else "加入并在应用内打开",
                    modifier = Modifier.fillMaxWidth(),
                    tone = ButtonTone.Primary,
                    enabled = !joining,
                    onClick = {
                        scope.launch {
                            joining = true
                            error = null
                            runCatching { td.joinInvite(inviteLink) }
                                .onSuccess { chat ->
                                    onOpenChat(chat.id, chat.title.ifBlank { inv.title.ifBlank { "频道" } })
                                }
                                .onFailure { t ->
                                    error = t.message ?: "加入失败"
                                }
                            joining = false
                        }
                    },
                )
                GlassButton(
                    text = "在 Telegram 中打开",
                    modifier = Modifier.fillMaxWidth(),
                    tone = ButtonTone.Tinted,
                    onClick = { onOpenExternal(inviteLink) },
                )
            } else {
                Text(error ?: "无法检查该邀请链接", color = c.danger, fontSize = 14.sp, lineHeight = 20.sp)
                GlassButton(
                    text = "在 Telegram 中打开",
                    modifier = Modifier.fillMaxWidth(),
                    tone = ButtonTone.Tinted,
                    onClick = { onOpenExternal(inviteLink) },
                )
            }
        }
    }
}

/**
 * In-app public channel preview & browse page (`tg/preview/{username}?msgId={msgId}`).
 * Loads via TDLib first when logged in, falling back to `t.me/s/<username>` web preview when logged out.
 * Features top-bar 「订阅」/「已订阅」 toggle, message search, focusMsgId jump, in-app video & photo viewing,
 * and recursive deep-link routing.
 */
@Composable
fun TGChannelPreviewScreen(
    username: String,
    focusMsgId: Int = 0,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
) {
    val c = IdjThemeColors
    val app = IdjApp.instance
    val store = app.tg
    val td = app.tdlib
    val go = LocalNavigate.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val cleanUser = remember(username) { TGChannel.normalize(username) ?: username.trim().removePrefix("@") }
    val subscribedChannel = store.channel(cleanUser)
    val isSubscribed = subscribedChannel != null

    var channelInfo by remember(cleanUser) {
        mutableStateOf(subscribedChannel ?: TGChannel(username = cleanUser))
    }
    val posts = remember(cleanUser) { mutableStateListOf<TGPost>() }
    var beforeCursor by remember(cleanUser) { mutableStateOf<Int?>(null) }
    var usedBackend by remember(cleanUser) { mutableStateOf<TGStore.Backend?>(null) }
    var loading by remember(cleanUser) { mutableStateOf(false) }
    var error by remember(cleanUser) { mutableStateOf<String?>(null) }
    var isRestricted by remember(cleanUser) { mutableStateOf(false) }
    var needsLogin by remember(cleanUser) { mutableStateOf(false) }

    var query by remember(cleanUser) { mutableStateOf("") }
    var activeQuery by remember(cleanUser) { mutableStateOf("") }
    var currentFocusId by remember(cleanUser, focusMsgId) { mutableIntStateOf(focusMsgId) }
    var suggestFor by remember { mutableStateOf<TGPost?>(null) }

    val (actions, actionOverlays) = rememberTGActions(
        onPlay = onPlay,
        channelTitleHint = channelInfo.displayName,
        onPostResolved = { resolved ->
            val idx = posts.indexOfFirst { it.msgId == resolved.msgId }
            if (idx >= 0) posts[idx] = resolved
        },
    )

    suspend fun loadPage(reset: Boolean, jumpToMsgId: Int = if (reset) currentFocusId else 0) {
        if (loading || cleanUser.isBlank()) return
        loading = true
        if (reset) {
            error = null
            isRestricted = false
            needsLogin = false
        }
        try {
            val cursor = when {
                reset && jumpToMsgId > 0 && activeQuery.isBlank() -> jumpToMsgId + 1
                reset -> null
                else -> beforeCursor
            }
            val q = activeQuery.takeIf { it.isNotBlank() }
            val tdReady = td.waitUntilSettled()
            var loadedViaTd = false
            if (tdReady) {
                try {
                    val r = td.channelPage(cleanUser, cursor, q)
                    if (reset) posts.clear()
                    val seen = posts.mapTo(HashSet()) { it.msgId }
                    posts.addAll(r.posts.filter { !it.isService && seen.add(it.msgId) })
                    beforeCursor = r.before
                    usedBackend = TGStore.Backend.tdlib
                    val nextTitle = r.info.title.ifEmpty { channelInfo.title }
                    val nextSubs = if (r.info.memberCount > 0) "${r.info.memberCount} subscribers" else channelInfo.subscribers
                    channelInfo = channelInfo.copy(title = nextTitle, subscribers = nextSubs)
                    store.upsertMeta(channelInfo)
                    loadedViaTd = true
                } catch (e: TDException.Restricted) {
                    error = e.message
                    isRestricted = true
                    loadedViaTd = true
                } catch (e: TDException.PrivateChannel) {
                    error = e.message
                    loadedViaTd = true
                } catch (e: TDException.NotFound) {
                    error = e.message
                    loadedViaTd = true
                } catch (_: Exception) {
                    // Transient TDLib error: fall back to web preview below
                }
            }
            if (!loadedViaTd) {
                try {
                    val p = withContext(Dispatchers.IO) { store.client.page(cleanUser, cursor, q) }
                    if (reset) posts.clear()
                    val seen = posts.mapTo(HashSet()) { it.msgId }
                    posts.addAll(p.posts.filter { !it.isService && seen.add(it.msgId) })
                    beforeCursor = p.before
                    usedBackend = TGStore.Backend.web
                    p.info?.let { info ->
                        channelInfo = channelInfo.copy(
                            title = info.title.ifEmpty { channelInfo.title },
                            avatar = info.avatar.ifEmpty { channelInfo.avatar },
                            subscribers = info.subscribers.ifEmpty { channelInfo.subscribers },
                            about = info.about.ifEmpty { channelInfo.about },
                        )
                        store.upsertMeta(channelInfo)
                    }
                } catch (webErr: Exception) {
                    val msg = webErr.message ?: "加载失败"
                    val previewBlocked = "网页预览不可用" in msg
                    if (!tdReady) needsLogin = true
                    error = if (previewBlocked && !tdReady) "$msg 登录 TDLib 后可直接在此读取。" else msg
                }
            }
        } finally {
            loading = false
        }
    }

    LaunchedEffect(cleanUser, focusMsgId) {
        currentFocusId = focusMsgId
        loadPage(reset = true, jumpToMsgId = focusMsgId)
        if (focusMsgId > 0) {
            val targetIdx = posts.indexOfFirst { it.msgId == focusMsgId }
            if (targetIdx >= 0) {
                // Header + search take 2 items above posts
                runCatching { listState.scrollToItem(targetIdx + 2) }
            }
        }
    }

    SubPage(
        title = channelInfo.displayName,
        onBack = onBack,
        pinned = { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 },
        trailing = {
            GlassButton(
                text = if (isSubscribed) "已订阅" else "订阅",
                tone = if (isSubscribed) ButtonTone.Tinted else ButtonTone.Primary,
                size = ButtonSize.Small,
                onClick = {
                    if (isSubscribed) {
                        store.remove(cleanUser.lowercase())
                        GlassToast.show("已取消订阅 @$cleanUser")
                    } else {
                        val added = store.add(cleanUser, adult = app.settings.adultUnlocked && subscribedChannel?.isAdult == true)
                        val added = store.add(cleanUser, adult = app.cms.adultUnlocked && subscribedChannel?.isAdult == true)
                        if (added != null) {
                            store.upsertMeta(channelInfo)
                            if (posts.isNotEmpty() && activeQuery.isBlank() && currentFocusId == 0) {
                                store.posts[added.id] = posts.toList()
                                store.before[added.id] = beforeCursor
                                usedBackend?.let { store.backend[added.id] = it }
                            }
                            GlassToast.show("已订阅 @$cleanUser")
                        } else {
                            GlassToast.show("无效的频道用户名")
                        }
                    }
                },
            )
        },
    ) { top ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(
                top = top + 8.dp,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp,
            ),
        ) {
            item("header", "header") {
                Row(
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .dsCard(16.dp)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(c.glass),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (channelInfo.avatar.isNotEmpty()) {
                            AsyncImage(channelInfo.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Text(channelInfo.displayName.take(1), color = c.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            channelInfo.displayName,
                            color = c.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metaParts = buildList {
                            add("@$cleanUser")
                            if (channelInfo.subscribers.isNotEmpty()) add(channelInfo.subscribers)
                            when (usedBackend) {
                                TGStore.Backend.tdlib -> add("TDLib 直连")
                                TGStore.Backend.web -> add("网页预览")
                                null -> {}
                            }
                        }
                        Text(metaParts.joinToString(" · "), color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (channelInfo.about.isNotBlank()) {
                            Text(
                                channelInfo.about,
                                color = c.secondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            item("search", "search") {
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f),
                            placeholder = "搜索 @$cleanUser 消息…",
                            capsule = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                activeQuery = query.trim()
                                currentFocusId = 0
                                scope.launch { loadPage(reset = true, jumpToMsgId = 0) }
                            }),
                        )
                        GlassButton(
                            text = if (activeQuery.isNotEmpty() && query.isBlank()) "清除" else "搜索",
                            tone = ButtonTone.Tinted,
                            size = ButtonSize.Small,
                            onClick = {
                                activeQuery = query.trim()
                                currentFocusId = 0
                                scope.launch { loadPage(reset = true, jumpToMsgId = 0) }
                            },
                        )
                    }
                    if (currentFocusId > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("当前定位至消息 #$currentFocusId", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            GlassTextButton("查看最新消息", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) {
                                currentFocusId = 0
                                scope.launch { loadPage(reset = true, jumpToMsgId = 0) }
                            }
                        }
                    }
                }
            }

            error?.let { msg ->
                item("err", "error") {
                    Row(
                        Modifier
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .fillMaxWidth()
                            .dsCard(14.dp)
                            .padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp),
                    ) {
                        Icon(Icons.Rounded.Warning, null, tint = c.accentWarm, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(msg, color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (needsLogin && !td.authState.isReady) {
                                    GlassTextButton("去登录 TDLib", Modifier.offset(x = (-12).dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold) {
                                        go("tg/tdlib")
                                    }
                                } else if (isRestricted) {
                                    GlassTextButton("TDLib 设置", Modifier.offset(x = (-12).dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold) {
                                        go("tg/tdlib")
                                    }
                                }
                                GlassTextButton(
                                    "在 Telegram 中打开",
                                    Modifier.offset(x = (-12).dp),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ) {
                                    actions.openExternalTelegram("https://t.me/$cleanUser")
                                }
                            }
                        }
                    }
                }
            }

            items(posts, key = { it.id }) { p ->
                val isFocused = currentFocusId > 0 && p.msgId == currentFocusId
                Column(
                    if (isFocused) {
                        Modifier
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(c.accent.copy(alpha = 0.08f))
                            .border(1.dp, c.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    } else {
                        Modifier
                    },
                ) {
                    PostCard(
                        p = p,
                        ch = channelInfo,
                        blocked = false,
                        open = actions.openUrl,
                        onMedia = actions.onMedia,
                        openExternal = actions.openExternalTelegram,
                        onBlock = { suggestFor = p },
                    )
                    Hairline(Modifier.padding(start = 66.dp))
                }
            }

            if (loading) {
                item("loading", "loading") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { GlassSpinner(size = 24.dp) }
                }
            } else if (posts.isNotEmpty() && beforeCursor != null) {
                item("more", "more") {
                    LaunchedEffect(posts.size, beforeCursor) { loadPage(reset = false) }
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { GlassSpinner(size = 22.dp) }
                }
            } else if (posts.isEmpty() && error == null) {
                item("empty", "empty") {
                    Text(
                        if (activeQuery.isBlank()) "暂无公开消息" else "没有匹配「$activeQuery」的消息",
                        color = c.secondary,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp, start = 24.dp, end = 24.dp),
                    )
                }
            }
        }
    }

    suggestFor?.let { p -> TGSuggestSheet(store, p, onDismiss = { suggestFor = null }) }
    actionOverlays()
}
