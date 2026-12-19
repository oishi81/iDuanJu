package app.iduanju.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.util.ContentFilter
import app.iduanju.ui.theme.IdjThemeColors

/**
 * 我的 → 内容过滤词表：把宿主过滤词表交给用户自己维护。
 *
 * 默认值是随包分发的种子（含未成年人与非自愿两组），保存后立刻推入 [ContentFilter] 与黄果的
 * `HuangguoClient.nonConsent`，对所有插件 / 黄果结果生效；清空即关闭对应一组。
 * `HuangguoClient.nonConsent`，对所有插件 / 采集站 / TVBox / 黄果结果生效；清空即关闭对应一组。
 */
@Composable
fun ContentFilterScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val store = IdjApp.instance.contentFilter

    var cjk by remember { mutableStateOf(ContentFilter.encode(store.cjk)) }
    var latin by remember { mutableStateOf(ContentFilter.encode(store.latin)) }
    var nonConsent by remember { mutableStateOf(ContentFilter.encode(store.nonConsent)) }
    var flash by remember { mutableStateOf<String?>(null) }

    // 恢复默认 / 外部改动后同步回输入框。
    LaunchedEffect(store.cjk, store.latin, store.nonConsent) {
        cjk = ContentFilter.encode(store.cjk)
        latin = ContentFilter.encode(store.latin)
        nonConsent = ContentFilter.encode(store.nonConsent)
    }

    val pendingCjk = remember(cjk) { ContentFilter.parse(cjk) }
    val pendingLatin = remember(latin) { ContentFilter.parse(latin) }
    val pendingNonConsent = remember(nonConsent) { ContentFilter.parse(nonConsent) }
    val dirty = pendingCjk != store.cjk || pendingLatin != store.latin || pendingNonConsent != store.nonConsent

    SettingsPage("内容过滤词表", onBack) {
        Group {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("词表由你维护", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = c.text)
                Text(
                    "插件、黄果与漫画的结果都会按这三组词过滤：标题或标签命中任意一个词，该条结果直接丢弃。",
                    "插件、采集站、TVBox、黄果与漫画的结果都会按这三组词过滤：标题或标签命中任意一个词，该条结果直接丢弃。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = c.secondary,
                )
                Text(
                    "词表只保存在本机，改完点「保存」立刻生效，不需要重启；离线安装到新设备时不会随备份迁移，首次启动会写入随包默认值。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = c.secondary,
                )
                Text(
                    "清空任意一组即等于关闭该组过滤。",
                    fontSize = 12.sp, lineHeight = 18.sp, color = c.secondary,
                )
            }
        }

        Group("未成年相关 · 中文", footer = "命中标题 / 标签的简体、繁体、日文词。每行一个。") {
            WordField(pendingCjk.size, cjk) { cjk = it }
        }

        Group("未成年相关 · 拉丁字母", footer = "按整词匹配（前置 / 后置不接字母数字），空格与连字符自动兼容。每行一个。") {
            WordField(pendingLatin.size, latin) { latin = it }
        }

        Group("非自愿题材", footer = "只作用于黄果的剧集标题与副标题。每行一个。") {
            WordField(pendingNonConsent.size, nonConsent) { nonConsent = it }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    store.save(pendingCjk, pendingLatin, pendingNonConsent)
                    flash = if (store.minorsFilterOff) "已保存 · 未成年词表为空，当前不过滤" else "已保存 · 立即生效"
                },
                enabled = dirty,
                modifier = Modifier.weight(1f),
            ) { Text(if (dirty) "保存并立即生效" else "已是最新", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = {
                store.resetToDefaults()
                flash = "已恢复默认词表"
            }, enabled = !(store.isDefault && !dirty)) { Text("恢复默认") }
        }

        flash?.let {
            Text(it, fontSize = 12.sp, color = c.accent, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
        }
    }
}

@Composable
private fun WordField(count: Int, value: String, onChange: (String) -> Unit) {
    val c = IdjThemeColors
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (count == 0) "0 词 · 该组当前不过滤" else "$count 词",
            fontSize = 12.sp, color = if (count == 0) c.accent else c.secondary,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = { Text("每行一个词", fontSize = 13.sp) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp, max = 260.dp),
        )
    }
}
