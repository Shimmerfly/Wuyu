package dev.ujhhgtg.wekit.features.items.moments

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import java.lang.reflect.Modifier

private const val UNFOLD_KEY = "clicfg_sns_ws_un_fold_total_switch"

internal fun isMomentsUnfoldKey(value: Any?, keyType: Class<*>): Boolean =
    value is Enum<*> && keyType.isInstance(value) && value.name == UNFOLD_KEY

object DisableMomentsFolding : SwitchFeature(), IResolveDex {
    override val technicalId = "禁用朋友圈折叠"
    override val nameRes = R.string.wuyu138_moments_unfold_name
    override val descriptionRes = R.string.wuyu138_moments_unfold_description
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)

    private val unfoldKeyType by dexClass()
    private val readTimelinePreference by dexMethod()
    private val pageList by dexMethod()
    private val cachedFeedById by dexMethod()
    private val isFoldGroup by dexMethod()
    private val groupStructure by dexMethod()
    private val groupMembers by dexField()
    private val getSnsId by dexMethod()
    private val getSnsIdForSort by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        val timeline = dexKit.findMethod {
            matcher {
                name = "<init>"
                paramTypes("long", "long", "int")
                usingEqStrings("MicroMsg.NetSceneSnsTimeLine", "SwitchOfWsNotFold = ")
            }
        }.single()
        val keyType = dexKit.findMethod {
            matcher { name = "<clinit>"; usingEqStrings(UNFOLD_KEY) }
        }.map { it.declaredClass }.distinct().single { it.superClass?.name == "java.lang.Enum" }
        val keyParameterTypes = (listOf(keyType) + keyType.interfaces).map { it.name }.toSet()
        val getter = timeline.invokes.asSequence()
            .filter { call ->
                call.returnTypeName == "int" && call.paramTypeNames.let { params ->
                    params.size == 2 && params[0] in keyParameterTypes && params[1] == "int"
                }
            }
            .mapNotNull { dexKit.getMethodData(it.descriptor) }.distinct()
            .single { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }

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
        unfoldKeyType.setDescriptor(keyType)
        readTimelinePreference.setDescriptor(getter)
        pageList.setDescriptor(fetchPage)
        cachedFeedById.setDescriptor(lookup)
        isFoldGroup.setDescriptor(folded)
        groupStructure.setDescriptor(group)
        groupMembers.setDescriptor(memberList)
        getSnsId.setDescriptor(idGetter)
        getSnsIdForSort.setDescriptor(sortId)
    }

    override fun onEnable() {
        val keyType = unfoldKeyType.clazz
        val readId = getSnsId.method
        val isGroup = isFoldGroup.method
        val structure = groupStructure.method
        val members = groupMembers.field
        val loadFeed = cachedFeedById.method
        val sortId = getSnsIdForSort.method
        val model = isGroup.declaringClass
        val createTime = model.getMethod("getCreateTime")
        val isAd = model.getMethod("isAd")

        readTimelinePreference.hookBefore {
            if (isMomentsUnfoldKey(args[0], keyType)) result = 1
        }
        pageList.hookAfter {
            val page = result as? List<*> ?: return@hookAfter
            if (page.isEmpty() || page.any { !model.isInstance(it) }) return@hookAfter
            val originals = page.filterNotNull()
            val expanded = expandCachedMomentsGroups(
                page = originals,
                idOf = { readId.invoke(it) as Long },
                isGroup = { isGroup.invoke(it) == true },
                isAd = { isAd.invoke(it) == true },
                memberIds = { row ->
                    val proto = structure.invoke(row)
                    val raw = proto?.let { members.get(it) } as? List<*>
                    raw?.takeIf { it.all { id -> id is Long } }?.filterIsInstance<Long>()
                },
                loadCached = { id -> loadFeed.invoke(thisObject, id)?.takeIf(model::isInstance) },
                comparator = compareByDescending<Any> { createTime.invoke(it) as Int }
                    .thenByDescending { sortId.invoke(it) as String },
            )
            // Preserve the original result object if we cannot reconstruct the complete group.
            if (expanded !== originals) result = expanded
        }
    }
}
