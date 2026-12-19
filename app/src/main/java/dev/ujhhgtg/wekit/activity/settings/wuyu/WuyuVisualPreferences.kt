package dev.ujhhgtg.wekit.activity.settings.wuyu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.ujhhgtg.wekit.data.KvStore

enum class WuyuCardStyle(val title: String) {
    LIQUID("液态玻璃"), GROUPED("柔光分组 · iOS")
}

enum class WuyuHomeLayout(val title: String) {
    DIRECTORY("分类目录"), DASHBOARD("单页控制台")
}

object WuyuVisualPreferences {
    var cardStyle by mutableStateOf(WuyuCardStyle.entries.firstOrNull {
        it.name == KvStore.getString("wuyu_card_style")
    } ?: WuyuCardStyle.LIQUID)
        private set
    var compact by mutableStateOf(KvStore.getBoolOrFalse("wuyu_compact_rows"))
        private set
    var homeLayout by mutableStateOf(WuyuHomeLayout.entries.firstOrNull {
        it.name == KvStore.getString("wuyu_home_layout")
    } ?: WuyuHomeLayout.DIRECTORY)
        private set

    fun updateCardStyle(value: WuyuCardStyle) {
        cardStyle = value
        KvStore.putString("wuyu_card_style", value.name)
    }

    fun updateCompact(value: Boolean) {
        compact = value
        KvStore.putBool("wuyu_compact_rows", value)
    }

    fun updateHomeLayout(value: WuyuHomeLayout) {
        homeLayout = value
        KvStore.putString("wuyu_home_layout", value.name)
    }
}
