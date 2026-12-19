package dev.ujhhgtg.wekit.features.items.contacts

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.Spanned
import android.text.SpannedString
import android.text.SpannableString
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.BaseAdapter
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.*
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.currentWxId
import dev.ujhhgtg.wekit.utils.HookCallback
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.hookDirectly
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType
import dev.ujhhgtg.wekit.wuyudex.result.MethodData
import java.util.WeakHashMap

/** All obfuscated targets are persisted by the existing IResolveDex/cache pipeline. */
object ContactDisplayHooks : ApiFeature(), IResolveDex {
    override val technicalId = "联系人本机显示服务"
    override val nameRes = R.string.contact_display_hooks_name
    override val categoryIds = listOf(FeatureCategoryIds.API)

    private const val HEADER = "com.tencent.mm.plugin.profile.ui.NormalProfileHeaderPreference"
    private const val MORE = "com.tencent.mm.plugin.profile.ui.ContactMoreInfoUI"
    private const val MORE_WX = "com.tencent.mm.plugin.profile.ui.ContactMoreInfoUIWxContact"
    private val moreWxClass by dexClass(allowFailure = true) {
        matcher { className = MORE_WX }
    }
    private val signatureItemWx by dexMethod()
    private val addMoreItemWx by dexMethod()
    private val bindHeader by dexMethod {
        matcher {
            declaredClass = HEADER
            paramTypes("android.view.View")
            returnType = "void"
            usingEqStrings("[onBindView] never attach!")
        }
    }
    private val cloneContact by dexMethod {
        searchPackages("com.tencent.mm.storage")
        matcher { usingStrings("clone Contact error. e:"); paramCount = 0 }
    }
    private val signatureItem by dexMethod {
        matcher {
            name = "invoke"
            paramTypes("java.lang.Object", "java.lang.Object")
            usingEqStrings("Contact_Signature", "MicroMsg.ContactMoreInfoUI")
            usingFields { add { type = MORE } }
        }
    }
    private val addMoreItem by dexMethod {
        matcher {
            declaredClass = MORE
            paramTypes("int", null, null)
            returnType = "void"
        }
    }
    private val requestRow by dexMethod {
        matcher {
            name = "getView"
            paramTypes("int", "android.view.View", "android.view.ViewGroup")
            returnType = "android.view.View"
            usingEqStrings("MicroMsg.FMessageConversationUI")
        }
    }
    private val bindAddress by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.Mvvm.AddressItemConvert", "addressbook_cell", "addressbook_cell_type")
            paramTypes(null, null, "int", "int", "boolean", "java.util.List")
            returnType = "void"
        }
    }
    private val ftsAdapterConstructor by dexConstructor {
        matcher { usingEqStrings("MicroMsg.FTS.FTSBaseAdapter", "Create FTSBaseAdapter") }
    }
    private val bindSearch by dexMethod()
    private val addressContact by dexField()
    private val addressNameView by dexField()
    private val searchContact by dexField()
    private val searchNameView by dexField()
    private val requestNameView by dexField()
    private val headerNameView by dexField()
    private val readHeaderName by dexMethod()
    private val writeHeaderName by dexMethod()
    private val headerContact by dexField()
    private val username by dexField()
    private val encryptedUsername by dexField()
    private val nickname by dexField()
    private val remark by dexField()
    private val signature by dexField()
    private val regionA by dexField()
    private val regionB by dexField()
    private val getContactDisplayName by dexMethod()
    private val getHeaderDisplayName by dexMethod()
    private val headerLongClick by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        // DEX invocation owners may be subclasses that inherit the actual implementation.
        fun declaredMethod(reference: MethodData): MethodData = generateSequence(reference.declaredClass) { it.superClass }
            .flatMap { it.methods.asSequence() }.firstOrNull { candidate ->
                candidate.name == reference.name && candidate.paramTypeNames == reference.paramTypeNames &&
                    candidate.returnTypeName == reference.returnTypeName
            } ?: reference
        val contact = cloneContact.data.returnTypeName
        val signatureData = signatureItem.data.usingFields
            .filter { it.usingType == FieldUsingType.Read }
            .map { it.field }
            .filter { field -> field.typeName == "java.lang.String" &&
                field.declaredClass.fields.any { it.fieldName == "field_username" } }
            .distinctBy { it.descriptor }.single()
        signature.setDescriptor(signatureData)
        val base = signatureData.declaredClass
        username.setDescriptor(base.fields.single { it.fieldName == "field_username" })
        encryptedUsername.setDescriptor(base.fields.single { it.fieldName == "field_encryptUsername" })
        nickname.setDescriptor(base.fields.single { it.fieldName == "field_nickname" })
        remark.setDescriptor(base.fields.single { it.fieldName == "field_conRemark" })
        val header = checkNotNull(bindHeader.data.declaredClass)
        headerContact.setDescriptor(header.fields.single { it.typeName == contact })
        val display = header.methods.single { it.paramTypeNames == listOf(contact) && it.returnTypeName == "java.lang.String" }
        getHeaderDisplayName.setDescriptor(display)
        val regionFields = display.usingFields.filter { it.usingType == FieldUsingType.Read }
            .map { it.field }.filter { it.declaredClassName == base.name && it.typeName == "java.lang.String" }
            .distinctBy { it.descriptor }.sortedBy { it.fieldName }
        check(regionFields.size == 2) { "profile region requires exactly province and city fields" }
        regionA.setDescriptor(regionFields[0]); regionB.setDescriptor(regionFields[1])
        val displayGetter = display.invokes.filter {
            (it.paramTypeNames.isEmpty() || it.paramTypeNames == listOf("boolean")) && it.returnTypeName == "java.lang.String"
        }
            .map(::declaredMethod).distinctBy { it.descriptor }.single {
            (it.paramTypeNames.isEmpty() || it.paramTypeNames == listOf("boolean")) && it.returnTypeName == "java.lang.String" &&
                it.declaredClassName.startsWith("com.tencent.mm.contact.")
        }
        getContactDisplayName.setDescriptor(displayGetter)
        headerLongClick.setDescriptor(header.methods.single { it.name == "onLongClick" && it.paramTypeNames == listOf("android.view.View") })
        val top = bindHeader.data.usingFields.map { it.field }
            .distinctBy { it.descriptor }.single { it.typeName == "com.tencent.mm.ui.widget.MMNeat7extView" }
        headerNameView.setDescriptor(top)
        writeHeaderName.setDescriptor(bindHeader.data.invokes.distinctBy { it.descriptor }.single {
            it.declaredClassName == top.typeName && it.paramTypeNames == listOf("java.lang.CharSequence") &&
                it.returnTypeName == "void"
        })
        val neatHierarchy = generateSequence(top.type) { it.superClass }.map { it.name }.toSet()
        readHeaderName.setDescriptor(headerLongClick.data.invokes.distinctBy { it.descriptor }.single {
            it.declaredClassName in neatHierarchy && it.paramTypeNames.isEmpty() &&
                it.returnTypeName == "java.lang.CharSequence"
        })

        // Pinned DexKit 2.2.0 preserves instruction order and duplicates in usingFields
        // (dex_item.cpp GetUsingFields). Keep this order when selecting the rendered name.
        fun reads(method: MethodData) = method.usingFields.filter { it.usingType == FieldUsingType.Read }.map { it.field }
        fun resolveNameBinding(method: MethodData, contactField: DexFieldDelegate, viewField: DexFieldDelegate) {
            val fields = reads(method)
            val index = fields.indexOfFirst { it.typeName == "java.lang.CharSequence" }
            check(index >= 0) { "contact renderer has no name text" }
            val model = checkNotNull(fields[index].declaredClass)
            check(model.fields.count { it.typeName == "java.lang.CharSequence" } == 2)
            contactField.setDescriptor(model.fields.single { it.typeName == contact })
            viewField.setDescriptor(fields.drop(index + 1).first { it.typeName == "android.widget.TextView" })
        }
        resolveNameBinding(bindAddress.data, addressContact, addressNameView)
        val requestFields = reads(requestRow.data)
        val fallbackIndex = requestFields.indexOfFirst { it.fieldName == "field_displayName" }
        check(fallbackIndex >= 0) { "request display-name fallback is missing" }
        requestNameView.setDescriptor(requestFields.drop(fallbackIndex + 1).first { it.typeName == "android.widget.TextView" })

        val ftsAdapter = checkNotNull(ftsAdapterConstructor.data.declaredClass)
        val ftsGetView = ftsAdapter.methods.single { it.name == "getView" &&
            it.paramTypeNames == listOf("int", "android.view.View", "android.view.ViewGroup") }
        val ftsBase = ftsGetView.invokes.distinctBy { it.descriptor }.single {
            it.declaredClassName == ftsAdapter.name && it.paramTypeNames == listOf("int") &&
                it.returnTypeName != "java.lang.Object"
        }.returnTypeName
        val ftsModel = dexKit.findClass { matcher { superClass = ftsBase } }.single { candidate ->
            java.lang.reflect.Modifier.isAbstract(candidate.modifiers) &&
                candidate.fields.count { it.typeName == contact } == 1 &&
                candidate.fields.count { it.typeName == "java.lang.CharSequence" } == 2
        }
        bindSearch.setDescriptor(dexKit.findMethod {
            matcher {
                paramTypes("android.content.Context", null, ftsBase, "java.lang.Object[]")
                returnType = "void"
                declaredClass { fields { add { type = ftsModel.name } } }
            }
        }.single())
        resolveNameBinding(bindSearch.data, searchContact, searchNameView)
        if (moreWxClass.isPlaceholder) {
            signatureItemWx.setPlaceholderDescriptor(true, "WxContact more-info page is absent")
            addMoreItemWx.setPlaceholderDescriptor(true, "WxContact more-info page is absent")
        } else {
            signatureItemWx.find(dexKit) {
                matcher {
                    name = "invoke"
                    paramTypes("java.lang.Object", "java.lang.Object")
                    usingEqStrings("Contact_Signature", "MicroMsg.ContactMoreInfoUI")
                    usingFields { add { type = MORE_WX } }
                }
            }
            addMoreItemWx.find(dexKit) {
                matcher { declaredClass = MORE_WX; paramTypes("int", null, null); returnType = "void" }
            }
        }
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private data class BoundHeader(val view: java.lang.ref.WeakReference<View>, val account: String)
    private val headers = WeakHashMap<Any, BoundHeader>()
    private val moreActivities = WeakHashMap<Activity, String>()
    private data class BoundName(
        val account: String,
        val id: String,
        val original: CharSequence,
        val eligible: Boolean,
        val search: Boolean,
        var applied: CharSequence? = null,
        var yielded: Boolean = false,
    )
    private val names = WeakHashMap<View, BoundName>()
    private data class RequestBinding(val account: String, val id: String, val candidates: MutableSet<String>)
    private val requestBinding = ThreadLocal<RequestBinding?>()
    private data class RequestCall(val previous: RequestBinding?, val binding: RequestBinding)
    private data class HeaderSwap(val original: Any, val copy: Any)

    private fun contactId(contact: Any): String = (username.field.get(contact) as String?).orEmpty()
    private fun observe(contact: Any): String {
        val id = contactId(contact)
        ContactDisplayStore.observeIdentity(id, setOf((encryptedUsername.field.get(contact) as String?).orEmpty()))
        return id
    }
    private fun nativeNames(contact: Any): Set<String> = setOf(
        (nickname.field.get(contact) as String?).orEmpty(),
        (remark.field.get(contact) as String?).orEmpty(), contactId(contact),
    ).filterTo(mutableSetOf()) { it.isNotBlank() }

    private fun snapshot(text: CharSequence): CharSequence = if (text is Spanned) SpannedString(text) else text.toString()
    private fun sameText(first: CharSequence, second: CharSequence): Boolean {
        if (first.toString() != second.toString()) return false
        val a = (first as? Spanned)?.getSpans(0, first.length, Any::class.java).orEmpty()
        val b = (second as? Spanned)?.getSpans(0, second.length, Any::class.java).orEmpty()
        return a.size == b.size && a.all { span ->
            b.any { it === span } && (first as Spanned).getSpanStart(span) == (second as Spanned).getSpanStart(span) &&
                first.getSpanEnd(span) == second.getSpanEnd(span) && first.getSpanFlags(span) == second.getSpanFlags(span)
        }
    }
    private fun readName(view: View): CharSequence = if (view is TextView) view.text
        else readHeaderName.method.invoke(view) as CharSequence
    private fun writeName(view: View, value: CharSequence) {
        if (view is TextView) view.text = value else writeHeaderName.method.invoke(view, value)
    }
    private fun bindName(view: View, id: String, candidates: Set<String>, account: String = WeApi.selfWxId, search: Boolean = false) {
        if (account.isBlank() || account != WeApi.selfWxId || id.isBlank()) { names.remove(view); return }
        val current = readName(view)
        val previous = names[view]
        val binding = if (previous != null && previous.account == account && previous.id == id &&
            previous.applied?.let { sameText(current, it) } == true) previous
        else BoundName(account, id, snapshot(current), current.toString() in candidates, search)
        names[view] = binding
        updateName(view, binding)
    }
    private fun replacementText(binding: BoundName, local: String): CharSequence? {
        val original = binding.original as? Spanned ?: return local
        val replacement = SpannableString(local)
        for (span in original.getSpans(0, original.length, Any::class.java)) {
            if (span is CharacterStyle && span !is ReplacementSpan &&
                original.getSpanStart(span) == 0 && original.getSpanEnd(span) == original.length) {
                // Whole-name styling remains meaningful on a different name, including third-party styling.
                replacement.setSpan(span, 0, local.length, original.getSpanFlags(span))
            } else if (span is ReplacementSpan && span.javaClass.name.startsWith("com.tencent.mm.")) {
                // The host's emoji span represents old characters, which the replacement no longer contains.
                continue
            } else if (binding.search && span is ForegroundColorSpan) {
                // Native FTS highlights match ranges in the old query/name, not in the replacement.
                continue
            } else return null // Unknown or partial styling has no reliable mapping; keep that module's value.
        }
        return replacement
    }
    private fun updateName(view: View, binding: BoundName) {
        if (binding.account != WeApi.selfWxId || !binding.eligible || binding.yielded) return
        if (!sameText(readName(view), binding.applied ?: binding.original)) {
            binding.yielded = true // Another module changed the text or its spans; keep its value.
            return
        }
        val local = ContactDisplayStore.name(binding.id)
        if (local == null && binding.applied == null) return
        if (local != null && binding.applied?.toString() == local) return
        if (local != null) {
            val native = ContactDisplayStore.originalNames(binding.account, binding.id) ?: return
            if (binding.original.toString() !in native) { binding.yielded = true; return }
        }
        val desired = if (local == null) binding.original else replacementText(binding, local)
        if (desired == null) { binding.yielded = true; return }
        writeName(view, desired)
        val actual = readName(view)
        if (!sameText(actual, desired)) { binding.yielded = true; return }
        binding.applied = if (local == null) null else snapshot(actual)
    }
    private fun isContactSearch(context: Context): Boolean {
        var current = context
        while (current is ContextWrapper && current !is Activity && current.baseContext !== current) current = current.baseContext
        return current.javaClass.name in setOf(
            "com.tencent.mm.plugin.fts.ui.FTSMainUI", "com.tencent.mm.plugin.fts.ui.FTSDetailUI",
        )
    }

    override fun onEnable() {
        // Observe the raw contact only while binding a friend request; never replace this getter's result.
        getContactDisplayName.hookBefore {
            requestBinding.get()?.let { binding ->
                if (binding.account == WeApi.selfWxId) binding.candidates += nativeNames(thisObject!!)
            }
        }
        bindAddress.hookAfter(priority = 0) {
            val contact = addressContact.field.get(args[1]!!)!!
            bindName(addressNameView.field.get(args[0]!!) as View, observe(contact), nativeNames(contact))
        }
        bindSearch.hookAfter(priority = 0) {
            if (!isContactSearch(args[0] as Context)) return@hookAfter
            val contact = searchContact.field.get(args[2]!!) ?: return@hookAfter // Native FTS may have an absent contact.
            bindName(searchNameView.field.get(args[1]!!) as View, observe(contact), nativeNames(contact), search = true)
        }
        registerUnhook(requestRow.method.hookDirectly(object : HookCallback(0) {
            override fun beforeHookedMethod(param: HookParam) = executeHookAction(param) {
                val record = (thisObject as BaseAdapter).getItem(args[0] as Int).reflekt()
                fun value(field: String) = (record.getField(field, true) as String?).orEmpty()
                val talker = value("field_talker")
                val from = value("field_contentFromUsername")
                val encrypted = value("field_encryptTalker")
                val id = from.ifBlank { talker }.ifBlank { encrypted }
                ContactDisplayStore.observeIdentity(id, setOf(talker, encrypted))
                val binding = RequestBinding(WeApi.selfWxId, id, mutableSetOf(
                    value("field_displayName"), value("field_contentNickname"), talker, from, encrypted,
                ).apply { remove("") })
                extra = RequestCall(requestBinding.get(), binding)
                requestBinding.set(binding)
            }
            override fun afterHookedMethod(param: HookParam) = executeHookAction(param) {
                val call = extra as? RequestCall ?: return@executeHookAction
                requestBinding.set(call.previous)
                if (throwable != null) return@executeHookAction
                val view = result as View
                bindName(requestNameView.field.get(view.tag) as View, call.binding.id,
                    call.binding.candidates, call.binding.account)
            }
        }))
        registerUnhook(bindHeader.method.hookDirectly(object : HookCallback(0) {
            override fun beforeHookedMethod(param: HookParam) = executeHookAction(param) {
                val original = headerContact.field.get(thisObject!!) ?: return@executeHookAction // Native pre-attach state.
                val id = observe(original)
                val hideSignature = ContactDisplayStore.hideSignature(id)
                val hideRegion = ContactDisplayStore.hideRegion(id)
                // Hide the duplicate nickname row for configured local names, unless a getter already supplies another name.
                val localName = ContactDisplayStore.name(id)
                val hideDuplicate = localName != null && getHeaderDisplayName.method.invoke(thisObject, original) in
                    ContactDisplayStore.originalNames(WeApi.selfWxId, id).orEmpty()
                if (!hideSignature && !hideRegion && !hideDuplicate) return@executeHookAction
                val copy = checkNotNull(cloneContact.method.invoke(original)) { "host contact clone failed" }
                if (hideDuplicate) remark.field.set(copy, "")
                if (hideSignature) signature.field.set(copy, "")
                if (hideRegion) { regionA.field.set(copy, ""); regionB.field.set(copy, "") }
                extra = HeaderSwap(original, copy)
                headerContact.field.set(thisObject, copy)
            }
            override fun afterHookedMethod(param: HookParam) = executeHookAction(param) {
                val swap = extra as? HeaderSwap
                if (swap != null && headerContact.field.get(thisObject!!) === swap.copy) headerContact.field.set(thisObject, swap.original)
                if (throwable != null) return@executeHookAction
                val view = args[0] as View
                val holder = view.tag ?: return@executeHookAction
                val original = headerContact.field.get(thisObject!!) ?: return@executeHookAction
                headers[thisObject!!] = BoundHeader(java.lang.ref.WeakReference(view), WeApi.selfWxId)
                bindName(headerNameView.field.get(holder) as View, observe(original), nativeNames(original))
            }
        }))
        headerLongClick.hookBefore {
            if (!ModifyContactLocalName.isActive) return@hookBefore
            val view = args[0] as View
            // This is the actual native top name view, distinct from the WeChat ID/region rows.
            if (view.javaClass.name != "com.tencent.mm.ui.widget.MMNeat7extView") return@hookBefore
            val original = headerContact.field.get(thisObject!!) ?: return@hookBefore
            val id = observe(original)
            if (id.isBlank() || id == WeApi.selfWxId) return@hookBefore
            ContactDisplaySettings.editName(view.context, id, (nickname.field.get(original) as String?).orEmpty())
            result = true
        }
        val morePages = mutableListOf(addMoreItem to signatureItem)
        if (!moreWxClass.isPlaceholder) morePages += addMoreItemWx to signatureItemWx
        for ((builder, signatureLambda) in morePages) builder.hookBefore {
            val activity = thisObject as Activity
            moreActivities[activity] = WeApi.selfWxId
            if (args[2]?.javaClass == signatureLambda.method.declaringClass &&
                ContactDisplayStore.hideSignature(activity.currentWxId.orEmpty())) result = null
        }
    }

    fun refresh() {
        if (!isActive) return
        main.post {
            val account = WeApi.selfWxId
            for ((header, bound) in headers.entries.toList()) {
                val view = bound.view.get() ?: continue
                if (bound.account == account && view.isAttachedToWindow) {
                    runCatching {
                        val top = headerNameView.field.get(view.tag) as View
                        val before = names[top]
                        val current = snapshot(readName(top))
                        val external = before != null && (!before.eligible || before.yielded ||
                            !sameText(current, before.applied ?: before.original))
                        bindHeader.method.invoke(header, view)
                        val rebound = names[top]
                        // A manual rebind must not erase an earlier module's final-view change.
                        // If a module supplied a newer value during this bind, keep that newer value.
                        if (external && rebound != null && rebound.account == before.account &&
                            rebound.id == before.id && rebound.eligible && !rebound.yielded &&
                            rebound.original.toString() in ContactDisplayStore.originalNames(account, rebound.id).orEmpty() &&
                            sameText(readName(top), rebound.applied ?: rebound.original)) {
                            writeName(top, current)
                            rebound.yielded = true
                        }
                    }.onFailure { WeLogger.e(technicalId, "profile refresh failed", it) }
                }
            }
            for ((activity, owner) in moreActivities.entries.toList()) {
                if (owner == account && !activity.isFinishing && !activity.isDestroyed) activity.recreate()
            }
            moreActivities.clear()
            for ((view, binding) in names.entries.toList()) {
                runCatching { updateName(view, binding) }
                    .onFailure { WeLogger.e(technicalId, "contact name refresh failed", it) }
            }
        }
    }

    fun ensureReady(): Boolean {
        if (isActive) return true
        if (dexDelegates.any { it.getDescriptorString().isNullOrBlank() }) return false
        enable()
        return isActive
    }

    override fun onDisable() {
        headers.clear(); moreActivities.clear(); names.clear(); requestBinding.remove()
    }
}
