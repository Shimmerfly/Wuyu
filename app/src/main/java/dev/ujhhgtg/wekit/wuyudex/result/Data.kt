package dev.ujhhgtg.wekit.wuyudex.result

import dev.ujhhgtg.wekit.wuyudex.*
import dev.ujhhgtg.wekit.wuyudex.query.FindMethod

class ClassData(val bridge: WuyuDexBridge, val reader: DexReader?, val index: Int, val descriptor: String) {
    val name get() = DexNames.name(descriptor)
    val modifiers get() = reader?.i32(reader.classStart + index * 32 + 4) ?: 0
    val superClass: ClassData? get() {
        val r = reader ?: return null
        val type = r.i32(r.classStart + index * 32 + 8)
        return if (type == -1) null else bridge.classReference(r.types[type])
    }
    val interfaces: List<ClassData> get() = reader?.let { r ->
        r.typeList(r.offset(r.classStart + index * 32 + 12)).map(bridge::classReference)
    }.orEmpty()
    val methods: List<MethodData> get() = reader?.let { r -> r.classMethods[index].map { MethodData(bridge, r, it) } }.orEmpty()
    val fields: List<FieldData> get() = reader?.let { r -> r.classFields[index].map { FieldData(bridge, r, it) } }.orEmpty()
    val annotations get() = reader?.annotations(index).orEmpty()
    val sourceFile: String? get() = reader?.let { r -> r.i32(r.classStart + index * 32 + 16).takeIf { it >= 0 }?.let { r.strings[it] } }
    fun getInstance(loader: ClassLoader) = DexNames.load(descriptor, loader)
    fun findMethod(block: FindMethod.() -> Unit): List<MethodData> = bridge.findMethod { searchInClass(listOf(this@ClassData)); block() }
    override fun toString() = descriptor
    override fun equals(other: Any?) = other is ClassData && descriptor == other.descriptor
    override fun hashCode() = descriptor.hashCode()
}

class MethodData(val bridge: WuyuDexBridge, val reader: DexReader, val index: Int) {
    val descriptor get() = reader.methodDescriptor(index)
    val name get() = reader.methodName(index)
    val methodName get() = name
    val methodSign get() = "(" + reader.methodParams(index).joinToString("") + ")" + reader.methodReturn(index)
    val declaredClassName get() = DexNames.name(reader.methodOwner(index))
    val className get() = declaredClassName
    val declaredClass get() = bridge.classReference(reader.methodOwner(index))
    val modifiers: Int get() = definition?.let { it.reader.methodAccess[it.index] } ?: 0
    val paramTypeNames get() = reader.methodParams(index).map(DexNames::name)
    val paramTypes get() = reader.methodParams(index).map(bridge::classReference)
    val paramCount get() = paramTypeNames.size
    val returnTypeName get() = DexNames.name(reader.methodReturn(index))
    val returnType get() = bridge.classReference(reader.methodReturn(index))
    private val definition: MethodData? by lazy {
        if (reader.methodAccess[index] >= 0 && bridge.isDefiningReader(reader, reader.methodOwner(index))) this
        else bridge.getMethodData(descriptor)
    }
    // An active caller can still reference a member absent from the winning class. Keep that
    // symbolic reference, but never attach code or flags from the shadowed class definition.
    val code: DexReader.Code by lazy {
        definition?.let { it.reader.code(it.index) }
            ?: DexReader.Code(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
    val usingStrings get() = code.strings
    val invokes get() = code.invokes.map { MethodData(bridge, definition!!.reader, it) }
    val callers get() = bridge.callers(descriptor)
    val usingFields get() = code.reads.map { FieldUsingData(FieldData(bridge, definition!!.reader, it), FieldUsingType.Read) } +
        code.writes.map { FieldUsingData(FieldData(bridge, definition!!.reader, it), FieldUsingType.Write) }
    val isConstructor get() = name == "<init>"
    fun getMethodInstance(loader: ClassLoader) = declaredClass.getInstance(loader)
        .getDeclaredMethod(name, *paramTypeNames.map { DexNames.load(it, loader) }.toTypedArray()).apply { isAccessible = true }
    fun getConstructorInstance(loader: ClassLoader) = declaredClass.getInstance(loader)
        .getDeclaredConstructor(*paramTypeNames.map { DexNames.load(it, loader) }.toTypedArray()).apply { isAccessible = true }
    override fun toString() = descriptor
    override fun equals(other: Any?) = other is MethodData && descriptor == other.descriptor
    override fun hashCode() = descriptor.hashCode()
}

enum class FieldUsingType { Read, Write }
data class FieldUsingData(val field: FieldData, val usingType: FieldUsingType)
class FieldData(val bridge: WuyuDexBridge, val reader: DexReader, val index: Int) {
    val descriptor get() = reader.fieldDescriptor(index)
    val name get() = reader.fieldName(index)
    val fieldName get() = name
    val declaredClassName get() = DexNames.name(reader.fieldOwner(index))
    val className get() = declaredClassName
    val declaredClass get() = bridge.classReference(reader.fieldOwner(index))
    val typeName get() = DexNames.name(reader.fieldType(index))
    val type get() = bridge.classReference(reader.fieldType(index))
    private val definition: FieldData? by lazy {
        if (reader.fieldAccess[index] >= 0 && bridge.isDefiningReader(reader, reader.fieldOwner(index))) this
        else bridge.getFieldData(descriptor)
    }
    val modifiers: Int get() = definition?.let { it.reader.fieldAccess[it.index] } ?: 0
    val readers get() = bridge.fieldUsers(descriptor, false)
    val writers get() = bridge.fieldUsers(descriptor, true)
    fun getFieldInstance(loader: ClassLoader) = declaredClass.getInstance(loader).getDeclaredField(name).apply { isAccessible = true }
    override fun toString() = descriptor
    override fun equals(other: Any?) = other is FieldData && descriptor == other.descriptor
    override fun hashCode() = descriptor.hashCode()
}
