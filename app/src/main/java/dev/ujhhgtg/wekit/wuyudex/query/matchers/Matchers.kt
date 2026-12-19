package dev.ujhhgtg.wekit.wuyudex.query.matchers

import dev.ujhhgtg.wekit.wuyudex.DexNames
import dev.ujhhgtg.wekit.wuyudex.DexReader
import dev.ujhhgtg.wekit.wuyudex.query.enums.*
import dev.ujhhgtg.wekit.wuyudex.query.matchers.base.AccessFlagsMatcher
import dev.ujhhgtg.wekit.wuyudex.query.matchers.base.IntRange
import dev.ujhhgtg.wekit.wuyudex.result.*

data class TextRule(val text: String, val mode: StringMatchType = StringMatchType.Contains, val ignoreCase: Boolean = false) {
    fun matches(actual: String): Boolean = when (mode) {
        StringMatchType.Equals -> actual.equals(text, ignoreCase)
        StringMatchType.Contains -> actual.contains(text, ignoreCase)
        StringMatchType.StartsWith -> actual.startsWith(text, ignoreCase)
        StringMatchType.EndsWith -> actual.endsWith(text, ignoreCase)
        StringMatchType.SimilarRegex -> if (ignoreCase) Regex(text, RegexOption.IGNORE_CASE).matches(actual) else Regex(text).matches(actual)
    }
}

/** A collection constraint uses distinct witnesses, including repeated identical predicates. */
open class CollectionMatcher<T>(val factory: () -> EntityMatcher<T>) {
    val entries = ArrayList<EntityMatcher<T>>()
    var matchType = MatchType.Contains
    var count: Int? = null
    private var size: IntRange? = null
    fun count(value: Int) = apply { size = IntRange(value) }
    fun count(min: Int, max: Int) = apply { size = IntRange(min, max) }
    fun countMin(min: Int) = apply { size = IntRange(min, Int.MAX_VALUE) }
    fun countMax(max: Int) = apply { size = IntRange(0, max) }
    fun matches(items: List<T>): Boolean {
        if (count != null && count != items.size || size?.matches(items.size) == false || entries.size > items.size ||
            (matchType == MatchType.Equals && entries.size != items.size)) return false
        val assigned = IntArray(items.size) { -1 }
        fun assign(rule: Int, seen: BooleanArray): Boolean {
            for (i in items.indices) {
                if (!seen[i] && entries[rule].matches(items[i])) {
                    seen[i] = true
                    if (assigned[i] == -1 || assign(assigned[i], seen)) { assigned[i] = rule; return true }
                }
            }
            return false
        }
        return entries.indices.all { assign(it, BooleanArray(items.size)) }
    }
}

// Typed builders keep the feature DSL small; the matching engine is independent of JNI/DexKit.
class MethodsMatcher : CollectionMatcher<MethodData>({ MethodMatcher() }) {
    fun add(rule: MethodMatcher) = apply { entries.add(rule) }
    @JvmName("addMethodRule") fun add(block: MethodMatcher.() -> Unit) = apply { entries.add(MethodMatcher().apply(block)) }
}
class FieldsMatcher : CollectionMatcher<FieldData>({ FieldMatcher() }) {
    fun add(rule: FieldMatcher) = apply { entries.add(rule) }
    @JvmName("addFieldRule") fun add(block: FieldMatcher.() -> Unit) = apply { entries.add(FieldMatcher().apply(block)) }
}

abstract class EntityMatcher<T> {
    abstract fun matches(item: T): Boolean
}

class ClassMatcher : EntityMatcher<ClassData>() {
    var className: String? = null
    var superClass: String? = null
    var modifiers: Int? = null
    private var nameRule: TextRule? = null
    private var access: AccessFlagsMatcher? = null
    private var parent: ClassMatcher? = null
    private var methodRules: MethodsMatcher? = null
    private var fieldRules: FieldsMatcher? = null
    private var interfaceSize: IntRange? = null
    private val interfaceRules = ArrayList<ClassMatcher>()
    private val annotations = ArrayList<AnnotationMatcher>()
    val strings = ArrayList<TextRule>()
    private val any = ArrayList<ClassMatcher>()
    private val all = ArrayList<ClassMatcher>()
    val anchorStrings: List<TextRule> get() = strings.ifEmpty {
        methodRules?.entries?.filterIsInstance<MethodMatcher>()?.firstOrNull { it.strings.isNotEmpty() }?.strings.orEmpty()
    }
    fun className(value: String, matchType: StringMatchType = StringMatchType.Equals, ignoreCase: Boolean = false) = apply { nameRule = TextRule(value, matchType, ignoreCase) }
    fun superClass(value: Any) = apply { superClass = DexNames.type(value) }
    fun superClass(rule: ClassMatcher) = apply { parent = rule }
    fun superClass(block: ClassMatcher.() -> Unit) = apply { parent = ClassMatcher().apply(block) }
    fun modifiers(value: Int) = apply { access = AccessFlagsMatcher(value) }
    fun modifiers(value: AccessFlagsMatcher) = apply { access = value }
    fun addUsingString(rule: TextRule) = apply { strings.add(rule) }
    fun addUsingString(value: String) = addUsingString(TextRule(value))
    fun usingEqStrings(vararg values: String) = apply { strings.addAll(values.map { TextRule(it, StringMatchType.Equals) }) }
    fun usingStrings(vararg values: String) = apply { strings.addAll(values.map { TextRule(it) }) }
    fun usingStrings(values: Collection<String>) = usingStrings(*values.toTypedArray())
    fun methods(rules: MethodsMatcher) = apply { methodRules = rules }
    fun methods(block: MethodsMatcher.() -> Unit) = apply { methodRules = (methodRules ?: MethodsMatcher()).apply(block) }
    fun fields(rules: FieldsMatcher) = apply { fieldRules = rules }
    fun fields(block: FieldsMatcher.() -> Unit) = apply { fieldRules = (fieldRules ?: FieldsMatcher()).apply(block) }
    fun addMethod(rule: MethodMatcher) = methods { entries.add(rule) }
    fun addMethod(block: MethodMatcher.() -> Unit) = methods { entries.add(MethodMatcher().apply(block)) }
    fun addField(rule: FieldMatcher) = fields { entries.add(rule) }
    fun addField(block: FieldMatcher.() -> Unit) = fields { entries.add(FieldMatcher().apply(block)) }
    fun addFieldForType(value: Any) = addField { type(value) }
    fun addFieldForName(value: String) = addField { name = value }
    fun addInterface(rule: ClassMatcher) = apply { interfaceRules.add(rule) }
    fun addInterface(value: Any) = apply { interfaceRules.add(ClassMatcher().apply { className = DexNames.type(value) }) }
    fun addInterface(block: ClassMatcher.() -> Unit) = apply { interfaceRules.add(ClassMatcher().apply(block)) }
    fun interfaceCount(value: Int) = apply { interfaceSize = IntRange(value) }
    fun fieldCount(value: Int) = fields { count(value) }
    fun fieldCount(min: Int, max: Int) = fields { count(min, max) }
    fun methodCount(value: Int) = methods { count(value) }
    fun anyOf(vararg values: ClassMatcher) = apply { any.addAll(values) }
    fun allOf(vararg values: ClassMatcher) = apply { all.addAll(values) }
    fun addAnyOf(block: ClassMatcher.() -> Unit) = anyOf(ClassMatcher().apply(block))
    fun addAnnotation(block: AnnotationMatcher.() -> Unit) = apply { annotations.add(AnnotationMatcher().apply(block)) }
    override fun matches(item: ClassData): Boolean {
        if (className != null && item.name != DexNames.type(className!!) || nameRule?.matches(item.name) == false) return false
        if (modifiers != null && item.modifiers and modifiers!! != modifiers || access?.matches(item.modifiers) == false) return false
        if (superClass != null && item.superClass?.name != DexNames.type(superClass!!)) return false
        if (parent != null && item.superClass?.let { parent!!.matches(it) } != true) return false
        if (interfaceSize?.matches(item.interfaces.size) == false || interfaceRules.any { rule -> item.interfaces.none(rule::matches) }) return false
        if (fieldRules?.matches(item.fields) == false || methodRules?.matches(item.methods) == false) return false
        if (annotations.any { rule -> item.annotations.none(rule::matches) }) return false
        if (strings.isNotEmpty()) {
            val used = item.methods.flatMap { it.usingStrings }.toSet()
            if (strings.any { rule -> used.none(rule::matches) }) return false
        }
        return (any.isEmpty() || any.any { it.matches(item) }) && all.all { it.matches(item) }
    }
}

class MethodMatcher : EntityMatcher<MethodData>() {
    var name: String? = null
    var declaredClass: String? = null
    var returnType: Any? = null
    var modifiers: Int? = null
    var paramCount: Int? = null
    val strings = ArrayList<TextRule>()
    private var nameRule: TextRule? = null
    var ownerRule: ClassMatcher? = null
        private set
    private var returnRule: ClassMatcher? = null
    private var returnNameRule: TextRule? = null
    private var access: AccessFlagsMatcher? = null
    private var parameterTypes: List<Any?>? = null
    private var parameterRange: IntRange? = null
    private var numbers: List<Number> = emptyList()
    private var invokeRules: MethodsMatcher? = null
    private var fieldRules: FieldsMatcher? = null
    private val any = ArrayList<MethodMatcher>()
    private val all = ArrayList<MethodMatcher>()
    private var opcodes: List<Int>? = null
    private var opcodeMode = OpCodeMatchType.Contains
    private var opcodeSize: IntRange? = null
    fun name(value: String, matchType: StringMatchType = StringMatchType.Equals) = apply { nameRule = TextRule(value, matchType) }
    fun declaredClass(value: Any) = apply { declaredClass = DexNames.type(value) }
    fun declaredClass(rule: ClassMatcher) = apply { ownerRule = rule }
    fun declaredClass(block: ClassMatcher.() -> Unit) = apply { ownerRule = ClassMatcher().apply(block) }
    fun returnType(value: Any) = apply { returnType = value }
    fun returnType(value: String, matchType: StringMatchType) = apply { returnNameRule = TextRule(value, matchType) }
    fun returnType(rule: ClassMatcher) = apply { returnRule = rule }
    fun returnType(block: ClassMatcher.() -> Unit) = apply { returnRule = ClassMatcher().apply(block) }
    fun modifiers(value: Int) = apply { access = AccessFlagsMatcher(value) }
    fun modifiers(value: AccessFlagsMatcher) = apply { access = value }
    fun paramTypes(vararg values: Any?) = apply { parameterTypes = values.toList() }
    fun paramTypes(values: Collection<Any?>) = apply { parameterTypes = values.toList() }
    fun paramCount(value: Int) = apply { parameterRange = IntRange(value) }
    fun paramCount(min: Int, max: Int) = apply { parameterRange = IntRange(min, max) }
    fun addUsingString(rule: TextRule) = apply { strings.add(rule) }
    fun addUsingString(value: String) = addUsingString(TextRule(value))
    fun usingEqStrings(vararg values: String) = apply { strings.addAll(values.map { TextRule(it, StringMatchType.Equals) }) }
    fun usingStrings(vararg values: String) = apply { strings.addAll(values.map { TextRule(it) }) }
    fun usingStrings(values: Collection<String>) = usingStrings(*values.toTypedArray())
    fun addUsingNumber(value: Number) = apply { numbers = numbers + value }
    fun usingNumbers(vararg values: Number) = apply { numbers = values.toList() }
    fun invokeMethods(rules: MethodsMatcher) = apply { invokeRules = rules }
    fun invokeMethods(block: MethodsMatcher.() -> Unit) = apply { invokeRules = (invokeRules ?: MethodsMatcher()).apply(block) }
    fun addInvoke(rule: MethodMatcher) = invokeMethods { entries.add(rule) }
    fun addInvoke(block: MethodMatcher.() -> Unit) = invokeMethods { entries.add(MethodMatcher().apply(block)) }
    fun usingFields(rules: FieldsMatcher) = apply { fieldRules = rules }
    fun usingFields(block: FieldsMatcher.() -> Unit) = apply { fieldRules = (fieldRules ?: FieldsMatcher()).apply(block) }
    fun addUsingField(rule: FieldMatcher) = usingFields { entries.add(rule) }
    fun addUsingField(block: FieldMatcher.() -> Unit) = usingFields { entries.add(FieldMatcher().apply(block)) }
    fun anyOf(vararg values: MethodMatcher) = apply { any.addAll(values) }
    fun allOf(vararg values: MethodMatcher) = apply { all.addAll(values) }
    fun addAnyOf(block: MethodMatcher.() -> Unit) = anyOf(MethodMatcher().apply(block))
    fun opNames(opNames: List<String>, matchType: OpCodeMatchType = OpCodeMatchType.Contains, opCodeSize: IntRange? = null) = apply {
        opcodes = opNames.map { name -> OPCODE_NAMES[name] ?: error("Unsupported opcode name: $name") }
        opcodeMode = matchType; opcodeSize = opCodeSize
    }
    override fun matches(item: MethodData): Boolean {
        if (name != null && item.name != name || nameRule?.matches(item.name) == false) return false
        if (declaredClass != null && item.declaredClassName != DexNames.type(declaredClass!!)) return false
        if (modifiers != null && item.modifiers and modifiers!! != modifiers || access?.matches(item.modifiers) == false) return false
        if (paramCount != null && item.paramCount != paramCount || parameterRange?.matches(item.paramCount) == false) return false
        parameterTypes?.let { expected ->
            val actual = item.paramTypeNames
            if (expected.size != actual.size || expected.indices.any { expected[it] != null && DexNames.type(expected[it]!!) != actual[it] }) return false
        }
        if (returnType != null && item.returnTypeName != DexNames.type(returnType!!) || returnNameRule?.matches(item.returnTypeName) == false) return false
        if (ownerRule?.matches(item.declaredClass) == false || returnRule?.matches(item.returnType) == false) return false
        if (strings.any { rule -> item.usingStrings.none(rule::matches) }) return false
        if (numbers.any { n -> item.code.numbers.none { bits -> when (n) {
                is Float -> Float.fromBits(bits.toInt()) == n
                is Double -> Double.fromBits(bits) == n
                else -> bits == n.toLong()
            } } }) return false
        if (invokeRules?.matches(item.invokes) == false || fieldRules?.matches(item.usingFields.map { it.field }.distinct()) == false) return false
        if (opcodeSize?.matches(item.code.opcodes.size) == false) return false
        opcodes?.let { expected ->
            val actual = item.code.opcodes
            if (expected.size > actual.size) return false
            val match = when (opcodeMode) {
                OpCodeMatchType.Equals -> actual == expected
                OpCodeMatchType.StartsWith -> actual.take(expected.size) == expected
                OpCodeMatchType.EndsWith -> actual.takeLast(expected.size) == expected
                OpCodeMatchType.Contains -> expected.isEmpty() || (0..actual.size - expected.size).any { i -> expected.indices.all { actual[i + it] == expected[it] } }
            }
            if (!match) return false
        }
        return (any.isEmpty() || any.any { it.matches(item) }) && all.all { it.matches(item) }
    }
    companion object {
        val OPCODE_NAMES = mapOf("nop" to 0, "return-void" to 0x0e, "return" to 0x0f, "return-wide" to 0x10,
            "return-object" to 0x11, "new-instance" to 0x22, "const-string" to 0x1a, "const-string/jumbo" to 0x1b,
            "invoke-virtual" to 0x6e, "invoke-super" to 0x6f, "invoke-direct" to 0x70, "invoke-static" to 0x71,
            "invoke-interface" to 0x72)
    }
}

class FieldMatcher : EntityMatcher<FieldData>() {
    var name: String? = null
    var declaredClass: String? = null
    var type: Any? = null
    var modifiers: Int? = null
    private var nameRule: TextRule? = null
    private var ownerRule: ClassMatcher? = null
    private var typeRule: ClassMatcher? = null
    private var access: AccessFlagsMatcher? = null
    private val reads = ArrayList<MethodMatcher>()
    private val writes = ArrayList<MethodMatcher>()
    fun name(value: String, matchType: StringMatchType = StringMatchType.Equals) = apply { nameRule = TextRule(value, matchType) }
    fun declaredClass(value: Any) = apply { declaredClass = DexNames.type(value) }
    fun declaredClass(rule: ClassMatcher) = apply { ownerRule = rule }
    fun declaredClass(block: ClassMatcher.() -> Unit) = apply { ownerRule = ClassMatcher().apply(block) }
    fun type(value: Any) = apply { type = value }
    fun type(rule: ClassMatcher) = apply { typeRule = rule }
    fun type(block: ClassMatcher.() -> Unit) = apply { typeRule = ClassMatcher().apply(block) }
    fun modifiers(value: Int) = apply { access = AccessFlagsMatcher(value) }
    fun modifiers(value: AccessFlagsMatcher) = apply { access = value }
    fun addReadMethod(rule: MethodMatcher) = apply { reads.add(rule) }
    fun addReadMethod(block: MethodMatcher.() -> Unit) = apply { reads.add(MethodMatcher().apply(block)) }
    fun addWriteMethod(rule: MethodMatcher) = apply { writes.add(rule) }
    fun addWriteMethod(block: MethodMatcher.() -> Unit) = apply { writes.add(MethodMatcher().apply(block)) }
    override fun matches(item: FieldData): Boolean {
        if (name != null && item.name != name || nameRule?.matches(item.name) == false) return false
        if (declaredClass != null && item.declaredClassName != DexNames.type(declaredClass!!)) return false
        if (type != null && item.typeName != DexNames.type(type!!)) return false
        if (modifiers != null && item.modifiers and modifiers!! != modifiers || access?.matches(item.modifiers) == false) return false
        return ownerRule?.matches(item.declaredClass) != false && typeRule?.matches(item.type) != false &&
            reads.all { rule -> item.readers.any(rule::matches) } && writes.all { rule -> item.writers.any(rule::matches) }
    }
}

class AnnotationMatcher {
    private var type: String? = null
    private val elements = ArrayList<ElementMatcher>()
    fun type(value: String) { type = DexNames.descriptor(value) }
    fun addElement(block: ElementMatcher.() -> Unit) { elements.add(ElementMatcher().apply(block)) }
    fun matches(item: DexReader.Annotation) = (type == null || item.type == type) && elements.all { it.matches(item.elements) }
}
class ElementMatcher {
    var name: String? = null
    private var array: ArrayValueMatcher? = null
    fun arrayValue(block: ArrayValueMatcher.() -> Unit) { array = ArrayValueMatcher().apply(block) }
    fun matches(elements: Map<String, Any?>): Boolean = elements.entries.any {
        (name == null || it.key == name) && (array == null || (it.value is List<*> && array!!.matches(it.value as List<*>)))
    }
}
class ArrayValueMatcher : CollectionMatcher<Any?>({ ValueMatcher() }) {
    fun add(block: ValueMatcher.() -> Unit) { entries.add(ValueMatcher().apply(block)) }
}
class ValueMatcher : EntityMatcher<Any?>() {
    private var text: String? = null
    fun stringValue(value: String) { text = value }
    override fun matches(item: Any?) = item == text
}
