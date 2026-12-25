package dev.ujhhgtg.wekit.features.items.moments

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.features.api.ui.WeStartActivityApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.android.showToast
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap

object DisableMomentsFolding : SwitchFeature(), IResolveDex {
    override val technicalId = "禁用朋友圈折叠"
    override val nameRes = R.string.wuyu138_moments_unfold_name
    override val descriptionRes = R.string.wuyu138_moments_unfold_description
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)

    private val pageList by dexMethod()
    private val cachedFeedById by dexMethod()
    private val isFoldGroup by dexMethod()
    private val groupStructure by dexMethod()
    private val groupMembers by dexField()
    private val getSnsId by dexMethod()
    private val getSnsIdForSort by dexMethod()

    private val getCreateTime by dexMethod()
    private val isAdRow by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        // Native Improve timeline emits raw model rows here, before the adapter maps them
        // to cards. Use exactly the same local lookup and group proto as the fold details.
        val repository = "com.tencent.mm.plugin.sns.ui.improve.repository.SnsImproveStorage"
        val fetchPage = dexKit.findMethod {
            matcher { returnType = "java.util.List"; paramCount = 1; usingEqStrings(repository, "getPageList") }
        }.single()
        val lookup = fetchPage.declaredClass.methods.single {
            it.paramTypeNames == listOf("long") && it.usingStrings.containsAll(listOf(repository, "getBaseImproveSnsInfo", "snsId"))
        }
        val model = lookup.returnType
        val folded = model.methods.single { it.name == "isWsFold" && it.paramCount == 0 && it.returnTypeName == "boolean" }
        val group = model.methods.single { it.paramCount == 0 && "getWsGroupStruct" in it.usingStrings }
        val memberList = group.returnType.fields.single {
            it.typeName in setOf("java.util.List", "java.util.LinkedList") && !Modifier.isStatic(it.modifiers)
        }
        val validity = model.methods.single { it.name == "isInValid" && it.paramCount == 0 }
        val idGetter = validity.invokes.single { it.paramCount == 0 && it.returnTypeName == "long" }
        val sortId = model.methods.single {
            it.paramCount == 0 && it.returnTypeName == "java.lang.String" && "getSnsIDString" in it.usingStrings
        }
        val time = generateSequence(model) { it.superClass }.flatMap { it.methods }
            .first { it.name == "getCreateTime" && it.paramCount == 0 && it.returnTypeName == "int" }
        val ad = model.methods.single {
            it.name == "isAd" && it.paramCount == 0 && it.returnTypeName == "boolean"
        }
        getCreateTime.setDescriptor(time)
        isAdRow.setDescriptor(ad)
        pageList.setDescriptor(fetchPage)
        cachedFeedById.setDescriptor(lookup)
        isFoldGroup.setDescriptor(folded)
        groupStructure.setDescriptor(group)
        groupMembers.setDescriptor(memberList)
        getSnsId.setDescriptor(idGetter)
        getSnsIdForSort.setDescriptor(sortId)
    }

    // Only affect the page's own model instances. Never change database flags or the proto
    // used by the native details page. Both the view-type selector and footer read this state.
    private val expanded = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Any, Boolean>()))

    private val readingPage = ThreadLocal<Boolean>()
    @Volatile var lastPage = "尚未读取新版朋友圈时间线"
        private set

    override fun onEnable() {
        val readId = getSnsId.method
        val isGroup = isFoldGroup.method
        val structure = groupStructure.method
        val members = groupMembers.field
        val loadFeed = cachedFeedById.method
        val sortId = getSnsIdForSort.method
        val model = isGroup.declaringClass
        val createTime = getCreateTime.method
        val isAd = isAdRow.method
        isFoldGroup.hookBefore {
            if (readingPage.get() != true && thisObject in expanded) result = false
        }
        groupStructure.hookBefore {
            if (readingPage.get() != true && thisObject in expanded) result = null
        }
        pageList.hookAfter {
            val page = result as? List<*> ?: return@hookAfter
            if (page.isEmpty() || readingPage.get() == true) return@hookAfter
            // Read unmodified flags even when the host returns the very same model on refresh.
            // Otherwise our own presentation hooks hide the original group on its second visit.
            readingPage.set(true)
            try {
                val originals = page.filterIsInstance(model)
                if (originals.isEmpty()) return@hookAfter
                val complete = mutableListOf<Any>()
                var groups = 0
                var misses = 0
                val timeline = expandCachedMomentsGroups(
                    page = originals,
                    idOf = { readId.invoke(it) as Long },
                    isGroup = { isGroup.invoke(it) == true },
                    isAd = { isAd.invoke(it) == true },
                    memberIds = { row ->
                        groups++
                        val proto = structure.invoke(row)
                        val raw = proto?.let { members.get(it) } as? List<*>
                        raw?.takeIf { it.all { id -> id is Long } }?.filterIsInstance<Long>()
                    },
                    loadCached = { id ->
                        loadFeed.invoke(thisObject, id)?.takeIf(model::isInstance).also { if (it == null) misses++ }
                    },
                    comparator = compareByDescending<Any> { createTime.invoke(it) as Int }
                        .thenByDescending { sortId.invoke(it) as String },
                    showAsPost = { complete.add(it) },
                )
                if (timeline !== originals) {
                    // New hosts may interleave non-post rows. Keep their order and positions.
                    val merged = ArrayList<Any?>(timeline)
                    if (originals.size != page.size) page.forEachIndexed { index, row ->
                        if (!model.isInstance(row)) merged.add(index.coerceAtMost(merged.size), row)
                    }
                    result = merged
                }
                synchronized(expanded) {
                    if (expanded.isNotEmpty()) {
                        originals.forEach(expanded::remove)
                        if (timeline !== originals) timeline.forEach(expanded::remove)
                    }
                    expanded.addAll(complete)
                }
                lastPage = "原动态 ${originals.size}，显示 ${timeline.size}；完整展开 ${complete.size}/$groups 组，未命中本地缓存 $misses 条"
            } finally {
                readingPage.remove()
            }
        }
    }

    override fun onDisable() {
        expanded.clear()
        lastPage = "已关闭"
    }
}

// The legacy Activity is a separate opt-in, not an implementation of unfolding.
object ForceLegacyMomentsTimeline : SwitchFeature(), WeStartActivityApi.IStartActivityListener {
    override val technicalId = "强制使用旧版朋友圈"
    override val nameRes = R.string.wuyu_legacy_timeline_name
    override val descriptionRes = R.string.wuyu_legacy_timeline_description
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)

    private const val NEW_TIMELINE = "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
    private const val LEGACY_TIMELINE = "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"
    private var notified = false

    // Some builds keep a deprecated empty Activity class after removing its manifest entry.
    // Resolve the explicit component as the host itself, without MATCH_DISABLED_COMPONENTS.
    private fun legacyTarget(): ComponentName? {
        val target = ComponentName(HostInfo.packageName, LEGACY_TIMELINE)
        val info = HostInfo.application.packageManager.resolveActivity(Intent().setComponent(target), 0)
            ?.activityInfo ?: return null
        if (!info.enabled || !info.applicationInfo.enabled || info.name != target.className ||
            info.packageName != target.packageName) return null
        val type = LEGACY_TIMELINE.toClassOrNull() ?: return null
        if (!Activity::class.java.isAssignableFrom(type) || type.declaredMethods.isEmpty()) return null
        return target
    }

    override fun onEnable() {
        notified = false
        WeStartActivityApi.addListener(this)
    }

    override fun onDisable() {
        WeStartActivityApi.removeListener(this)
    }

    override fun onStartActivity(param: HookParam, intent: Intent) {
        val component = intent.component ?: return
        if (component.packageName != HostInfo.packageName || component.className != NEW_TIMELINE) return
        if (DisableMomentsFolding.isActive) return
        val target = legacyTarget()
        if (target != null) {
            intent.component = target
        } else if (!notified) {
            notified = true
            val app = HostInfo.application
            showToast(app, app.getString(R.string.wuyu138_legacy_timeline_missing))
        }
    }
}
