# i短剧 插件规范 idj1（给写源的人看）

> 版本：idj1 草案 · 2026-11-10（UTC+8）。App 还没有实现，这份是要冻结的格式。
> 字段的完整类型标注见同目录 `idj-plugin.d.ts`，可运行的示例见 `manga18fx/`，检查和测试工具见 `harness/idj.mjs`。

## 1. 一个插件长什么样

```
manga18fx/
├── manifest.json   必须：身份、类型、权限、更新地址
├── main.js         必须：入口脚本（manifest.entry）
└── icon.png        可选
```

插件只有一个脚本文件（不支持 import，包括相对路径 import）。分发时打成 `.idjplugin`：一个 JSON 文件 `{"manifest": {...}, "files": {"main.js": "..."}}`（不是 zip，`files` 里只能有入口脚本）。也可以直接给 `manifest.json` 的网址，App 按 `entry` 把同目录的脚本一起下回来。

## 2. manifest.json 逐项说明

| 字段 | 必填 | 说明 |
|---|---|---|
| `schema` | ✓ | 固定 `1` |
| `id` | ✓ | 反向域名，全局唯一，如 `com.yourname.manga18fx`。装好后不能改，改了算另一个插件 |
| `name` / `version` | ✓ | 显示名；版本号 `x.y.z`，升级必须变大 |
| `author` | ✓ | `{ "name": "...", "contact": "..." }` |
| `type` | ✓ | `video` 长视频 · `shortdrama` 短剧（竖屏、多集） · `comic` 漫画 · `live` 直播 · `music` 音乐 · `novel` 小说（见 §6.6） |
| `adult` | ✓ | 必须显式写 `true/false`。`true` 的插件只在「片源管理」打开成人内容并通过 Face ID 后才出现 |
| `minAppVersion` | ✓ | 低于这个版本的 App 拒绝安装 |
| `entry` | ✓ | 入口脚本文件名 |
| `permissions.http` | ✓ | 脚本能请求的域名。只能写 `a.com` 或 `*.a.com`；不能写 `*`、IP、端口 |
| `permissions.media` | | 播放器/图片加载器能去的域名（CDN 常和网页不同）。不写 = 同 `http` |
| `permissions.cloudflare` | | `true` = 允许 App 在后台浏览器里替它过 CF 验证（只对 `http` 里的域名） |
| `permissions.storage` | | `true` = 可用 `host.storage`（每插件 1MB，互相看不到） |
| `permissions.login` | | `true` = 支持通用账号登录与云同步（独立 Cookie Jar 持久化、可选二维码登录或独立浏览器 `loginUrl` 登录） |
| `permissions.cookieShare` | | 可选：受控同体系 Cookie 转发 `[{ "from": "a.com", "to": ["api.b.com"], "names": ["sessionid"] }]`；`from`/`to` 必须全在 `permissions.http` 白名单内且须声明 `permissions.login: true`，仅宿主 HTTPS 自动转发，JS 不可读取原始 Cookie |
| `permissions.proxy` | | 可选：插件级代理策略，支持 `"system"`（默认，跟随系统/应用代理）或 `"direct"`（直连，绕过系统与手动代理，适用于红果等国内源；同时作用于脚本 HTTP 请求、封面/图片加载与音视频播放流） |
| `loginUrl` | | 可选：网页登录入口（必须是 `https://` 且域名在 `permissions.http` 内）；用于无二维码接口时的通用 WebView 登录或作为扫码登录兜底 |
| `capabilities` | ✓ | 实现了哪些函数。video/shortdrama 至少 `detail`+`play`；comic 至少 `detail`+`pages`；novel 至少 `detail`+`chapters`+`content`（见 §6.6） |
| `settings` | | 让用户填的配置项，如镜像地址、API key：`[{ "key": "mirror", "name": "镜像", "type": "text\|select\|secret", "default": "..." }]`。`secret` 类型脚本只拿到句柄，见安全说明 |
| `update.url` | | 新版 manifest 的地址。必须是 https |
| `integrity` | ✓(打包时) | 每个文件的 `sha256-…`，由 `idj pack` 填写；`signature` 可选（作者 Ed25519 签名） |

**权限越少越好。** 安装时用户会看到完整列表；升级时如果权限变多（多了域名、开了 CF/登录），App 会单独弹窗让用户再确认一次，不同意就停在旧版。

## 3. 要写哪些函数

`export default { ... }`，每个函数收**一个参数对象**，返回**普通对象**（可以 `async`）。

| 函数 | 参数 | 返回 | 何时调用 |
|---|---|---|---|
| `init` | `{}` | 无 | 每次加载插件 |
| `home` | `{}` | `{ categories, items? }` | 打开插件首页 |
| `category` | `{ id, page, filters }` | `{ items, page, hasMore }` | 分类翻页，`page` 从 1 开始 |
| `search` | `{ keyword, page }` | `{ items, page, hasMore }` | 全局搜索会并发调用所有开着的插件 |
| `detail` | `{ id }` | 视频：`{ title, cover, desc, lines:[{name, episodes:[{id,name}]}], blocks?, mode?, items? }`；漫画：`{ title, cover, desc, chapters:[{id,name}] }` | 进详情页或二级列表 |
| `play` | `{ line, episodeId, id }` | `{ streams:[{ url, format, headers, proxy? }], subtitles?, danmaku?, skip? }` | 点播放；`expiresAt` 到期前会再调 |
| `pages` | `{ chapterId }` | `{ images:[{ url, transform? }], headers? }` | 漫画进章节 |
| `danmaku` | `{ episodeKey, episodeId, seriesId, id, line, title, episodeName, ep, url, from, to }` | `{ items:[{ time, text, color?, mode?, likes? }], truncated? }` 等 | 可选；支持独立 `danmaku()` 导出或由 `play()` 直接返回 |
| `filterPanel` | `{ genre? }` | `{ rows:[{ type, name, selectType?: "single"\|"multi"\|1\|2, items:[{ id, name }] }] }` | 可选；分类找片多维筛选面板（配合 `category({ id: "__filter", filters, offset, sessionId, seenIds })`） |
| `suggestions` | `{ keyword, limit? }` | `{ items:[{ id, title, cover?, remarks?, tags? }] }` | 可选；搜索输入联想 |
| `peopleRank` | `{ offset?, sessionId?, limit?, startRank? }` | `{ items:[{ id, name, avatar?, rank?, score?, intro?, subTitles?, change?, changeNum?, gender? }], rankDate?, hasMore, nextOffset?, sessionId? }` | 可选；演员/人物排行榜（剧星榜） |
| `person` | `{ id }` | `{ person:{ id, name, avatar?, role?, intro? }, related?:[...], works:[...], total? }` | 可选；演员/人物主页与参演作品（配合 `detail().cast`） |
| `authQrStart` / `authQrPoll` | `{}` / `{ token, extra? }` | `{ token, qrImage?, qrUrl?, expiresIn?, extra? }` / `{ status: "waiting"\|"scanned"\|"confirmed"\|"expired"\|"failed", message? }` | 可选（需 `permissions.login`）；纯 HTTP 扫码登录，宿主自动展示二维码并轮询 |
| `accountProfile` / `accountLogout` | `{}` | `{ loggedIn, id?, nickname?, avatar?, subtitle? }` / `{ ok }` | 可选（需 `permissions.login`）；查询登录态与退出登录（宿主同时清空 Cookie 与隔离 WebView） |
| `accountHistory` / `accountReportProgress` | `{ page? }` / `{ seriesId, episodeId, episodeNumber, positionMs, durationMs?, accumulatedMs? }` | `{ items:[{ seriesId, title, cover?, episodeNumber, episodeCount?, positionMs?, durationMs?, updatedAtMs? }] }` / `{ ok, message? }` | 可选（需 `permissions.login`）；云端观看历史拉取与播放进度上报（本地按 LWW 墓碑合并） |
| `accountFavorites` / `accountSetFavorite` | `{ page? }` / `{ seriesId, favorite }` | `{ items:[{ id, title, cover?, episodeCount?, remarks?, updatedAtMs? }] }` / `{ ok, message? }` | 可选（需 `permissions.login`）；云端收藏拉取与收藏状态同步 |

规则：
- **id 都是你自己定的字符串**，App 原样存、原样传回。不要把 cookie、token 塞进 id（会被存进观看历史）。
- 所有地址必须是 `http(s)` 绝对地址，相对地址自己补全。
- 列表里 `title` 和 `id` 不能空；没有封面就不写，别写占位图。
- 漫画 `chapters`、视频 `episodes` 一律**旧→新**。
- 出错用 `throw host.error('E_PARSE', '人能看懂的原因')`，不要吞掉错误返回空列表（空列表 App 会当成「真的没有」）。

分类对象支持可选的 `isHome: true`。当插件需要在最上方明确提供「首页」标签时，在对应分类上声明该字段；宿主不会再额外插入默认的「推荐」标签。未声明时行为与旧版完全一致。

### 图文视频混合详情（可选）

视频插件的 `detail()` 可以额外返回 `blocks` 数组（纯只读声明式结构，不提供 DOM 或 WebView 能力）。App 严格按照数组顺序展示其中的文本、图片和视频卡片；旧插件不返回 `blocks` 时，100% 继续使用原来的 `desc / lines` 布局。使用 `blocks` 时，详情顶部不再显示独立的「立即播放」主按钮；视频块只显示封面与播放标识，绝不在详情页自动播放，用户点击后进入 App 现有的全屏播放器。

```js
blocks: [
  { type: 'text', text: '第一段正文' },
  { type: 'image', url: 'https://img.example.com/1.jpg', caption: '图片说明' },
  { type: 'text', text: '小标题', style: 'heading' },
  { type: 'video', url: 'https://cdn.example.com/1.m3u8', format: 'hls', poster: 'https://img.example.com/1.jpg', caption: '视频说明' },
  { type: 'image', url: 'https://img.example.com/2.jpg' },
  { type: 'text', text: '第二段正文' }
]
```

| 字段 | 说明 |
|---|---|
| `text.text` | 纯文本；保留换行。`style: "heading"` 使用标题样式，默认正文样式。 |
| `image.url` | 图片 HTTPS 地址；`caption` 可选。`headers` 与 `transform` 沿用封面图片规则（支持 `aes` / `xor` / `stripes`）。 |
| `video.url` | 视频公网 HTTPS 443 地址；`format` 可为 `hls` 或 `mp4`。可选提供 `poster`、`posterHeaders`、`posterTransform`、`headers`、`caption`。 |

约束：最多读取 80 个块；文本单块最多 12,000 字；图片和视频域名均须在 `permissions.media`（或 `http`）白名单内且受内容过滤与公网 DNS 防 SSRF 校验。单个块无效时 App 跳过该块，其余块正常渲染。

### 二级列表详情（可选，支持分页）
### 二级列表详情（可选）

App 点击任意卡片时会调用 `detail({ id, page, cursor? })`（首页加载默认 `page = 1`，向下滚动触发下一页时自动传入递增的 `page` 及上一页返回的 `nextCursor`），不会根据标题或封面猜测跳转类型。当 `detail()` 返回 `mode: "list"` 和有序 `items`（单页上限 **2000** 条，沿用 `category()` 的条目结构与内容过滤规则）时，App 显示可切换网格/列表的子作品视图并隐藏顶部「立即播放」按钮；点击子卡片继续走同一个 `detail()` 流程，可递归打开下一级列表、图文混排详情或普通视频详情。未返回 `mode: "list"` 或无有效条目时按普通详情页处理，旧插件（忽略 `page` 且不返回分页字段）完全兼容。

| 字段 | 类型 | 说明 |
|---|---|---|
| `mode` | `"list"` | 声明为二级作品列表模式 |
| `items` | `Array` | 当前页条目列表（单页最多 2000 条，自动按 `id` 去重） |
| `hasMore` | `boolean?` | 是否还有下一页（默认 `false`）；若下一页无任何新增去重条目，App 会自动停止继续翻页以防死循环 |
| `total` / `totalCount` | `number?` | 列表总作品数（可选；用于标题统计与「已加载 M / 共 N 部」角标显示） |
| `nextPage` | `number?` | 可选显式下一页页码（默认 `page + 1`） |
| `nextCursor` / `cursor` | `string?` | 可选游标令牌；非空时 App 请求下一页会原样通过 `cursor` 参数回传 |
App 点击任意卡片时都会先调用 `detail({ id })`，不会根据标题或封面猜测跳转类型。当 `detail()` 返回 `mode: "list"` 和有序 `items`（最多 120 条，沿用 `category()` 的条目结构与内容过滤规则）时，App 显示单列子列表卡片，隐藏顶部「立即播放」按钮；点击子卡片继续走同一个 `detail()` 流程，可递归打开下一级列表、图文混排详情或普通视频详情。未返回 `mode: "list"` 或无有效条目时按普通详情页处理，旧插件完全不受影响。

```js
async detail({ id, page = 1, cursor }) {
  // ...按 page 或 cursor 请求对应分页...
  return {
    title: '年度专题合集',
    mode: 'list',
    total: 281,
    hasMore: page < 10,
    nextCursor: 'opaque_cursor_token', // 可选
    items: [
      { id: '/item/101', title: '第一篇', cover: 'https://img.example.com/101.jpg', remarks: '图文' },
      { id: '/item/102', title: '第二篇' }
    ]
  };
}
return {
  title: '年度专题合集',
  mode: 'list',
  items: [
    { id: '/item/101', title: '第一篇', cover: 'https://img.example.com/101.jpg', remarks: '图文' },
    { id: '/item/102', title: '第二篇' }
  ]
};
```

## 4. 播放怎么描述（插件不碰播放器）

插件只告诉 App **去哪取、带什么请求头、要不要本地代理做什么处理**。播放、倍速、画质切换、预缓冲、弹幕渲染、字幕渲染、横竖屏，全在 App 里，插件不能也不需要控制。

```js
return {
  streams: [{
    name: '1080P', url: 'https://cdn.example.com/x/index.m3u8', format: 'hls',
    headers: { Referer: 'https://example.com/' },
    proxy: { stripFakeHeader: 'auto' }          // TS 段前有假 PNG 头时
  }],
  subtitles: [{ url: 'https://example.com/a.vtt', lang: 'zh', format: 'vtt' }],
  skip: { introEnd: 90 }
};
```

`proxy` 能声明的处理（都由 App 原生代码执行，插件不在播放热路径里跑代码）：`stripFakeHeader`（去假头）、`hlsKey`（覆盖 AES-128 key）、`segmentDecrypt`（分段解密）、`drm: {type:'cenc-ctr', key}`（CENC MP4 解密）、`rewriteHosts`（段地址换 CDN）。

图片同理：`transform: {type:'stripes', segments: 10}` 让 App 原生把打乱的横条拼回去（18comic 这类）；`{type:'aes', ...}` 解密加密图片（黄果封面这类）。

### 4.1 三方插件弹幕接口（参考红果插件实现）

插件可以通过以下**任一方式**接入 App 原生弹幕层（支持竖屏短剧与横屏长视频、字号/透明度/区域/屏蔽词/重复合并全套能力）：

1. **方式 A：导出 `danmaku(arg)` 函数（推荐，与 `PluginsSrc/hongguo/main.js` 一致）**
   - 在 `manifest.json` 的 `capabilities` 中加入 `"danmaku"`（未写但脚本实际导出了 `danmaku` 函数也会自动识别）。
   - App 播放分集时会调用 `danmaku(arg)`，入参同时提供：
     - `episodeKey` / `episodeId`：当前集 ID（与 `play()` 的 `episodeId` 相同）
     - `seriesId` / `id`：剧集 ID（与 `detail()` / `play()` 的 `id` 相同）
     - `line`：当前线路名称；`title`：剧名；`episodeName`：分集标题；`ep`：集数序号（从 1 开始）；`url`：当前选中的视频流地址
     - `from` / `to`：起止秒数（全量拉取时均为 `0`）
   - 支持的返回格式（上限 12,000 条，自动去重与按时间排序）：
     ```js
     // 1) 标准结构化列表（红果插件同款）
     return {
       items: [
         {
           time: 12.5,          // 秒（也兼容毫秒字段 progress: 12500）
           text: '前方高能',     // 弹幕文本（<=200 字）
           color: '#FFFFFF',    // 可选：#RRGGBB 或十进制整数如 16777215
           mode: 'scroll',      // 可选：'scroll' | 'top' | 'bottom'（或 B 站 1/5/4）
           likes: 0             // 可选：点赞数（>=50 高亮加粗）
         }
       ],
       truncated: false
     };

     // 2) 直接透传 B 站 XML 或弹弹Play / DPlayer JSON 文本
     const res = await host.http.get('https://comment.example.com/123.xml');
     return { xml: res.body };

     // 3) 返回白名单内的 HTTPS 弹幕文件地址（自动附带插件 Cookie 与自定义请求头）
     return { url: 'https://comment.example.com/123.xml', headers: { Referer: 'https://example.com/' } };
     ```

2. **方式 B：在 `play()` 返回值中直接附带 `danmaku` 字段**
   - 适合在解析播放地址时就能一并拿到弹幕链接或内联弹幕数据的站点：
     ```js
     return {
       streams: [{ name: '1080P', url: m3u8Url, format: 'hls' }],
       danmaku: 'https://comment.example.com/ep1.xml' // 或 { url, headers } / { items: [...] } / { xml: '...' }
     };
     ```

## 5. 宿主能力 host.*

| 能力 | 说明 |
|---|---|
| `host.http.request(o)` | 唯一的联网方式。只能访问 `permissions.http` 里的域名（跳转后的落点也查），禁止本机/内网地址。自动带本插件自己的 cookie（及声明的 `cookieShare` 规则）。支持 `direct: true/false` 按请求覆盖代理策略（缺省遵循 `permissions.proxy`，`"direct"` 时绕过系统/手动代理直连上游）。`cloudflare:'auto'` 时遇到 CF 会由 App 在本插件专用的后台浏览器里过验证再重试 |
| `host.html.parse(text)` | 原生 HTML 解析，`select(css)` / `selectFirst(css)` / `text()` / `attr()` / `html()`。比在 JS 里用正则快得多 |
| `host.crypto.*` | md5 / sha1 / sha256 / hmac / aes(cbc/ecb/ctr/gcm) / rsa 公钥加密与验签 / 随机数 |
| `host.codec.*` | base64、hex、gunzip、`unpackPacker`（解 `eval(function(p,a,c,k,e,d)…)`，纯字符串替换，不执行） |
| `host.m3u8.parse` | 解析 master/media playlist，地址自动补全 |
| `host.storage` | 本插件私有 KV（需 `permissions.storage`） |
| `host.settings` | 用户在插件设置里填的值 |
| `host.log` | 写入本插件日志（「片源管理 → 插件 → 日志」可看） |
| `host.error(code, msg)` | 构造标准错误 |

**没有的东西**：`eval` / `new Function` / 动态 `import()`、`fetch` / `XMLHttpRequest` / `WebSocket`、`document` / `window`、文件系统、剪贴板、通知、打开网页、Telegram/红果/其他插件的任何数据。

## 6. 错误码

| 码 | 含义 | App 怎么处理 |
|---|---|---|
| `E_NETWORK` / `E_TIMEOUT` | 网络不通 / 超时 | 提示重试，可自动换镜像（如果插件设置里有） |
| `E_HTTP` | 非 2xx | 显示状态码 |
| `E_CF_REQUIRED` | 后台过不了 CF | 弹出「去验证」 |
| `E_LOGIN_REQUIRED` | 需要登录 | 有 `login` 权限时弹出登录页 |
| `E_PARSE` | 页面结构变了 | 提示「源可能失效，去更新」 |
| `E_NOT_FOUND` / `E_GEO` / `E_RATE_LIMIT` | 不存在 / 地区限制 / 被限流 | 原样提示 |
| `E_UNSUPPORTED` | 这个操作本插件不支持 | 隐藏入口 |
| `E_PERMISSION` | 访问了未声明的域名 | 宿主抛出，记日志 |
| `E_INTERNAL` | 其他 | 显示消息 |

### 6.5 音乐插件（`type: "music"`）标准导出接口

音乐插件至少导出 `play`，其余能力按需声明在 `capabilities`：

| 导出函数 | 入参 | 返回结构 |
| :--- | :--- | :--- |
| `play`（必需） | `{ id, title?, artist?, quality?, extraHash? }` | `{ url, headers?, quality?, entitlement?: "full"\|"preview" }` 或 `{ streams: [...] }`（`url` 需在 `permissions.media`/`http` 白名单内） |
| `search` | `{ keyword, page?, limit? }` | `{ items: [Track] }` |
| `charts` | `{ limit? }` | `{ items: [{ id, name, subtitle?, updatedLabel?, cover?, tracks: [Track] }] }` |
| `playlists` | `{ limit? }` | `{ items: [{ id, name, subtitle?, cover?, trackCount?, playCountText?, tracks?: [Track] }], personalized? }` |
| `searchPlaylists` | `{ keyword, page?, limit? }` | `{ items: [{ id, name, subtitle?, cover?, trackCount?, playCountText?, tracks?: [Track] }] }`（在线搜索歌单，点开后复用 `playlistDetail`） |
| `playlistDetail` | `{ id }` | `{ tracks: [Track] }` |
| `daily` | `{ limit? }` | `{ items: [Track], personalized? }` |
| `fm` | `{ limit? }` | `{ items: [Track], personalized?, sourceLabel? }` |
| `lyrics` | `{ id, title?, artist?, extraHash? }` | `{ lrc, tlyric?, romalrc? }` 或直接返回 LRC/KRC 字符串 |
| `artist` | `{ id?, name }` | `{ id, name, cover?, bio?, hotSongs: [Track], albums: [{ id, name, artist?, cover?, yearText?, trackCount? }] }` |
| `album` | `{ id?, name, artist? }` | `{ id, name, artist?, artistId?, cover?, releaseDate?, company?, description?, tracks: [Track] }` |
| `accountPlaylists` | `{}` | `{ items: [{ id, name, subtitle?, cover?, trackCount?, isSubscribed?, tracks?: [Track] }] }`（登录账号云歌单同步） |

其中 `Track` 字段：`{ id, title, artist, album?, cover?, duration?, quality?, entitlement?, url?, headers?, artistId?, albumId?, extraHash?, lxPlatform? }`；若设置 `lxPlatform`（如 `"wy"` / `"tx"` / `"kg"`），用户额外导入的洛雪自定义音源脚本（`.js`）可自动对该插件曲目提供补充解析。

## 6.6 小说插件（`type: "novel"`）标准导出接口

小说插件承载**发现/榜单 → 搜索 → 详情与目录 → 正文**的完整阅读链路，并可选接入只读书评/段评与听书音频。三端（Android / iOS / PC）共用同一份契约，宿主只维护 idj1 契约，站点协议留在插件里独立更新。

**必需能力**：`detail`、`chapters`、`content`（`chapters` 单独拆出的原因是千章长篇需要按需加载目录）。

**可选能力**：`home`、`category`、`filterPanel`、`search`、`suggestions`、`contentBatch`、`reviews`、`paragraphComments`、`audioPlay`；账号与云书架（须 `permissions.login: true`）：`authQrStart`、`authQrPoll`、`accountProfile`、`accountLogout`、`accountBookshelf`、`accountSetBookshelf`、`accountReportNovelProgress`。

| 导出函数 | 入参 | 返回结构 |
| :--- | :--- | :--- |
| `home` | `{}` | `{ categories: [{ id, name, group?, isRank? }], items?: [NovelItem] }`（`items` 为空时宿主自动拉第一个分类） |
| `category` | `{ id, page, filters?, offset?, sessionId? }` | `{ items: [NovelItem], page, hasMore, nextOffset?, sessionId? }` |
| `search` | `{ keyword, page, offset? }` | `{ items: [NovelItem], page, hasMore }` |
| `suggestions` | `{ keyword, limit? }` | `{ items: [{ id, title, author?, cover?, remarks? }] }` |
| `detail` | `{ id }` | `{ id, title, author?, cover?, desc?, status?: "ongoing"\|"completed", wordCount?, score?, tags?, chapterCount?, latestChapter?, supportsAudio?, chapters?: [ChapterItem] }` |
| `chapters` | `{ id, page?, cursor? }` | `{ chapters: [ChapterItem], hasMore?, nextCursor? }`；不分页时一次返回全部 |
| `content` | `{ bookId, chapterId }` | `{ title?, paragraphs?: [{ index, text, commentCount? }], text?, images?: [{ url, headers? }], authorNote? }` |
| `contentBatch` | `{ bookId, chapterIds: [string] }` | `{ chapters: [{ chapterId, paragraphs?, text?, images? }] }`（预取用；不支持时宿主逐章调用 `content`） |
| `reviews` | `{ bookId, page?, cursor? }` | `{ items: [{ id, author, avatar?, rating?, content, likes?, createdAtMs? }], hasMore, nextCursor? }` |
| `paragraphComments` | `{ bookId, chapterId, paraIndex, cursor? }` | `{ items: [{ id, author, avatar?, content, likes?, createdAtMs? }], hasMore, nextCursor? }` |
| `audioPlay` | `{ bookId, chapterId, toneId? }` | `{ url, headers?, format?, durationMs?, tones?: [{ id, name }] }`（`url` 须在 `permissions.media`/`http` 白名单内） |
| `accountBookshelf` | `{ page?, group? }` | `{ groups?: [{ id, name, count? }], items: [{ id, title, author?, cover?, groupId?, groupName?, pinned?, sortOrder?, latestChapter?, chapterId?, chapterIndex?, progressRatio?, addedAtMs?, updatedAtMs?, readAtMs? }], hasMore? }` |
| `accountSetBookshelf` | `{ bookId, inShelf, groupId? }` | `{ ok, message? }` |
| `accountReportNovelProgress` | `{ bookId, chapterId, chapterIndex, progressRatio?, readAtMs? }` | `{ ok, message? }` |

数据结构：

```js
NovelItem  = { id, title, author?, cover?, coverHeaders?, remarks?, desc?, tags?: [string], status?, chapterCount?, score?, latestChapter? }
ChapterItem= { id, title, index?, volume?, isVip?, wordCount?, updatedAtMs? }
```

规则（与视频/漫画一致的部分不再重复）：

- `chapters` 一律**旧 → 新**；`index` 缺省时宿主按返回顺序编号。目录超过一页时用 `page`/`cursor` 续拉，`hasMore` 必须准确，否则书架上会缺章。
- `content` 的正文二选一：`paragraphs`（推荐，段评按 `index` 绑定）或 `text`（整段纯文本，宿主自行分段）；两者都为空视为**解析失败**，请 `throw host.error('E_PARSE', …)`。
- `isVip` 章节若当前账号/游客无权访问，直接 `throw host.error('E_LOGIN_REQUIRED', …)` 或 `E_NOT_FOUND`。**插件不得内置绕过付费/会员校验的逻辑**，只展示当前身份本就有权访问的内容。
- `reviews` / `paragraphComments` **只读**：不发评、不点赞、不签到、不刷阅读时长。
- 封面/插图/音频地址走 `permissions.media` 白名单；带防盗链时在 `coverHeaders`/`headers` 里声明允许的请求头（`referer`/`user-agent`/`origin`/`accept`/`accept-language`）。
- 章节正文只在 **App 私有缓存目录**落地（单本清理、预取开关、阅读时前向预取 N 章都由宿主控制）；**不提供 TXT / EPUB 导出**，换设备只同步书架元数据与阅读进度。
- 阅读进度上报按宿主节流（默认 30 秒一次 + 退出阅读器时一次），插件不要自行计时或在 `content` 里上报。

账号书架合并口径（宿主侧，插件不需要实现）：

- 书架条目以 `id` 为键与本地 `web|plugin:<pluginId>|<bookId>` 合并，`readAtMs`/`updatedAtMs` 比本地新时才覆盖阅读位置。
- 本地移出书架时写入 LWW 墓碑并异步调用 `accountSetBookshelf({ inShelf: false })`，避免云端删书回弹。
- 云端拉取失败必须在 UI 显示「同步未生效：原因」，不静默吞错。

可运行的参考实现：`examples/plugins/novel-fanqie/`（番茄小说，只读、无登录）。三端宿主对 `type: "novel"` 的桥接分别见 iOS `STV/Plugins/PluginNovel.swift`、Android `core/.../plugin/PluginNovel.kt`、PC `desktop/rust/src/novel.rs`。

## 7. 只支持 idj1 格式

App 只接受本规范（idj1）的插件，不提供 FongMi / 影视TV（CatVod）兼容模式；manifest 里出现 `compat` 且不是 `idj1` 会被拒绝安装。老脚本需要按本规范改写（函数名和返回结构见上文）。苹果 CMS 采集站（`/api.php/provide/vod/`）不需要脚本：App 内置通用适配器，在「我的 → 插件 → 采集站」里填接口地址，或写进订阅列表的 `cms` 数组。

可从插件导入入口选择 TVBox JSON 配置。App 只映射 `sites` 里 `type: 1` 且 `api` 可规范化为公网 HTTPS 的站点到内置苹果 CMS 适配器，并逐个请求分类接口验证；单次最多处理 50 个站点。其它 type、无效/重复地址会跳过。`spider`/JAR、CatVod JavaScript、Python spider、直播规则和解析器不会下载或执行，也不因此获得兼容支持。映射后的 MacCMS API 仍受本应用安全检查及只播放直链 m3u8/mp4 的限制。

订阅列表格式：`{"name": "...", "plugins": [{"id","name","manifest","type","adult","version","description"}], "cms": [{"name","api","adult"}]}`，`manifest` 可以是相对订阅地址的路径。

## 8. 写完怎么自测

```
cd harness && npm i && node idj.mjs validate ../你的插件
node idj.mjs test ../你的插件 搜索词
```

`validate` 查 manifest 格式、禁用写法（eval / fetch / require / window…）、脚本里写死但没声明的域名。`test` 在和 App 同样的限制下（无 eval、域名白名单、禁内网）实际跑 home → category → search → detail → pages/play，并校验返回结构，最后自检越权访问会被拦。App 里也会有同样的「插件调试」页。
