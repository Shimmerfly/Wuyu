package dev.ujhhgtg.wekit.activity.settings.wuyu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.items.beautify.WeChatGlass
import dev.ujhhgtg.wekit.features.items.beautify.WeChatGlassRegion

enum class WuyuCardStyle(val title: String) {
    LIQUID("液态玻璃"), GROUPED("柔光分组 · iOS")
}

enum class WuyuHomeLayout(val title: String) {
    DIRECTORY("分类目录"), DASHBOARD("单页控制台")
}

enum class WuyuGlassMaterial(val title: String, val blurRadius: Float, val refraction: Float, val tintAlpha: Float) {
    SOFT("轻柔", 21f, 5f, 0.34f),
    BALANCED("平衡", 13f, 8f, 0.22f),
    CRYSTAL("通透", 7f, 12f, 0.12f),
    LIQUID("极致", 16f, 14f, 0.16f),
}

enum class GlassControl(val title: String, val min: Int, val max: Int, val unit: String) {
    TRANSPARENCY("透光度", 20, 90, "%"),
    BLUR("磨砂模糊", 0, 36, " dp"),
    LENS("边缘折射", 0, 14, " dp"),
    LIGHT("边缘高光", 0, 100, "%"),
    SHADOW("悬浮阴影", 0, 12, " dp"),
    RADIUS("卡片圆角", 8, 36, " dp"),
    MOTION("液态形变与视差", 0, 100, "%"),
    SPEED("回弹速度", 50, 150, "%");

    val key get() = "wuyu_glass_$name"

    fun preset(material: WuyuGlassMaterial): Int = when (this) {
        TRANSPARENCY -> 100 - (material.tintAlpha * 100).toInt()
        BLUR -> material.blurRadius.toInt()
        LENS -> material.refraction.toInt()
        LIGHT -> if (material == WuyuGlassMaterial.LIQUID) 100 else 78
        SHADOW -> if (material == WuyuGlassMaterial.LIQUID) 7 else 4
        RADIUS -> if (material == WuyuGlassMaterial.LIQUID) 32 else 28
        MOTION -> if (material == WuyuGlassMaterial.LIQUID) 95 else 75
        SPEED -> if (material == WuyuGlassMaterial.LIQUID) 112 else 100
    }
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
    var glassMaterial by mutableStateOf(WuyuGlassMaterial.entries.firstOrNull {
        it.name == KvStore.getString("wuyu_glass_material")
    } ?: WuyuGlassMaterial.BALANCED)
        private set

    private val regions = WeChatGlassRegion.entries.associateWith {
        mutableStateOf(KvStore.getBoolOrDef("wuyu_host_glass_${it.name}", true))
    }
    fun enabled(region: WeChatGlassRegion) = regions.getValue(region).value

    fun updateRegion(region: WeChatGlassRegion, enabled: Boolean) {
        KvStore.putBool("wuyu_host_glass_${region.name}", enabled)
        regions.getValue(region).value = enabled
        WeChatGlass.preferencesChanged()
    }

    private val controls = GlassControl.entries.associateWith { control ->
        mutableStateOf(KvStore.getIntOrDef(control.key, control.preset(glassMaterial)).coerceIn(control.min, control.max))
    }
    var economy by mutableStateOf(KvStore.getBoolOrFalse("wuyu_glass_economy"))
        private set

    operator fun get(control: GlassControl): Int = controls.getValue(control).value

    // A spring's natural frequency is proportional to the square root of its stiffness.
    fun stiffness(base: Float): Float {
        val speed = this[GlassControl.SPEED] / 100f
        return base * speed * speed
    }

    var lake by mutableStateOf(KvStore.getBoolOrDef("wuyu_glass_lake", true))
        private set

    fun updateLake(value: Boolean) {
        lake = value
        KvStore.putBool("wuyu_glass_lake", value)
    }

    fun adjust(control: GlassControl, value: Int) {
        val state = controls.getValue(control)
        val next = value.coerceIn(control.min, control.max)
        if (next == state.value) return
        state.value = next
        KvStore.putInt(control.key, next)
        WeChatGlass.preferencesChanged()
    }

    fun updateEconomy(value: Boolean) {
        economy = value
        KvStore.putBool("wuyu_glass_economy", value)
        WeChatGlass.preferencesChanged()
    }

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

    fun updateGlassMaterial(value: WuyuGlassMaterial) {
        glassMaterial = value
        GlassControl.entries.forEach { adjust(it, it.preset(value)) }
        KvStore.putString("wuyu_glass_material", value.name)
    }
}
