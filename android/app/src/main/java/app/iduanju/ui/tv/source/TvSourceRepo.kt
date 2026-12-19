package app.iduanju.ui.tv.source

import app.iduanju.core.hongguo.VideoCategory
import app.iduanju.core.cms.CMSCategory
import app.iduanju.core.hongguo.HGActorRankPage
import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGPanel
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.IdjApp
import app.iduanju.core.plugin.PluginVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一个榜单（原型 source.boards 中的一项）。 */
data class TvBoard(val id: String, val name: String)

/**
 * 电视端片源：找剧 / 搜索 / 首页共用的抽象。真实插件与 debug 夹具走同一条代码路径，
 * 页面只面对这一层，不直接触碰 PluginVideo。
 */
abstract class TvSource(val id: String, val name: String) {
    /** 榜单列表；没有榜单分类时退回全部分类。 */
    abstract val boards: List<TvBoard>
    /** 全部分类（首页子榜 Chip、找剧的片源 / 子榜行）。 */
    abstract val categories: List<VideoCategory>
    abstract val categories: List<CMSCategory>
    open suspend fun loadBoards(): List<TvBoard> = boards
    open val supportsSearch: Boolean = true
    open val supportsActorRank: Boolean = false
    open suspend fun actorRank(offset: Int, session: String, startRank: Int): HGActorRankPage =
        throw UnsupportedOperationException("此片源不支持剧星榜")
    open suspend fun actorWorks(id: String): List<HGSeries>? = null
    abstract suspend fun rank(boardId: String, page: Int = 1, offset: Int? = null, sessionId: String? = null, seenIds: List<String> = emptyList()): HGPage
    abstract suspend fun filterPanel(genre: String = ""): HGPanel
    abstract suspend fun filteredList(filterIds: List<String>, offset: Int = 0, sessionId: String? = null, seenIds: List<String> = emptyList()): HGPage
    abstract suspend fun search(keyword: String, page: Int = 1): HGPage
    open suspend fun search(keyword: String, page: Int, cursor: String?): HGPage = search(keyword, page)
    abstract suspend fun suggestions(keyword: String): List<HGSeries>

    override fun equals(other: Any?): Boolean =
        other is TvSource && other::class == this::class && other.id == id

    override fun hashCode(): Int = 31 * this::class.hashCode() + id.hashCode()
}

/** 已安装视频插件对应的片源。 */
class PluginTvSource(private val installed: app.iduanju.plugin.PluginStore.Installed) : TvSource(installed.id, installed.name) {
    private fun plugin(): PluginVideo = IdjApp.instance.plugins.video(installed.id)

    override val categories: List<VideoCategory> get() = runCatching { plugin().categories }.getOrDefault(emptyList())
    override val categories: List<CMSCategory> get() = runCatching { plugin().categories }.getOrDefault(emptyList())

    private fun boardsOf(cats: List<VideoCategory>): List<TvBoard> =
    private fun boardsOf(cats: List<CMSCategory>): List<TvBoard> =
        cats.filter { it.isRank }.ifEmpty { cats }.map { TvBoard(it.id, it.name) }

    override val boards: List<TvBoard> get() = boardsOf(categories)

    override suspend fun loadBoards(): List<TvBoard> = withContext(Dispatchers.IO) {
        val provider = plugin()
        if (provider.categories.isEmpty()) provider.list("", 1)
        boardsOf(provider.categories)
    }

    override val supportsSearch: Boolean
        get() = app.iduanju.plugin.PluginStore.isVodType(installed.type) || IdjApp.instance.plugins.hasCapability(id, "search")

    override val supportsActorRank: Boolean
        get() = IdjApp.instance.plugins.hasCapability(id, "peopleRank")

    override suspend fun actorRank(offset: Int, session: String, startRank: Int): HGActorRankPage =
        withContext(Dispatchers.IO) {
            val provider = plugin()
            if (!supportsActorRank || !provider.hasExport("peopleRank")) {
                throw UnsupportedOperationException("此片源不支持剧星榜，请更新或更换插件")
            }
            provider.peopleRank(offset, session, 20, startRank)
        }

    override suspend fun actorWorks(id: String): List<HGSeries>? = withContext(Dispatchers.IO) {
        val provider = plugin()
        if (provider.hasExport("person")) provider.person(id).second.items else null
    }

    override suspend fun rank(boardId: String, page: Int, offset: Int?, sessionId: String?, seenIds: List<String>): HGPage =
        withContext(Dispatchers.IO) { plugin().listBoard(boardId, page, offset, sessionId, seenIds) }

    override suspend fun filterPanel(genre: String): HGPanel = withContext(Dispatchers.IO) { plugin().filterPanel(genre) }

    override suspend fun filteredList(filterIds: List<String>, offset: Int, sessionId: String?, seenIds: List<String>): HGPage =
        withContext(Dispatchers.IO) { plugin().filteredList(filterIds, offset, sessionId, seenIds) }

    override suspend fun search(keyword: String, page: Int): HGPage = withContext(Dispatchers.IO) { plugin().search(keyword, page) }

    override suspend fun search(keyword: String, page: Int, cursor: String?): HGPage =
        withContext(Dispatchers.IO) { plugin().search(keyword, page, cursor) }

    override suspend fun suggestions(keyword: String): List<HGSeries> =
        withContext(Dispatchers.IO) { runCatching { plugin().suggestions(keyword) }.getOrDefault(emptyList()) }
}

/** 电视端的片源仓库：已启用且启用的视频插件；没有任何插件时（debug）用夹具片源。 */
object TvSourceRepo {
    private var fixtureLoader: (() -> List<TvSource>)? = null

    /** debug 夹具注册入口；release 永远为空。 */
    fun installFixtureLoader(loader: () -> List<TvSource>) { fixtureLoader = loader }

    internal fun actorSources(): List<TvSource> = enabled().filter { it.supportsActorRank }

    fun enabled(): List<TvSource> {
        val real = IdjApp.instance.plugins.videoPlugins(IdjApp.instance.settings.adultUnlocked)
        val real = IdjApp.instance.plugins.videoPlugins(IdjApp.instance.cms.adultUnlocked)
            .map { PluginTvSource(it) }
        return real.ifEmpty { fixtureLoader?.invoke().orEmpty() }
    }

    /** 片源前缀是否对应某已启用片源下的剧。 */
    fun isShowVisible(sid: String): Boolean {
        val pid = PluginVideo.pluginId(sid)
        return pid == null || enabled().any { it.id == pid }
    }
}
