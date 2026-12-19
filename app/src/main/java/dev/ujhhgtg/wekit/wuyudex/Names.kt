package dev.ujhhgtg.wekit.wuyudex

object DexNames {
    private val primitive = mapOf("V" to "void", "Z" to "boolean", "B" to "byte", "S" to "short", "C" to "char", "I" to "int", "J" to "long", "F" to "float", "D" to "double")
    fun name(descriptor: String): String = when {
        descriptor.startsWith("[") -> name(descriptor.substring(1)) + "[]"
        descriptor.startsWith("L") && descriptor.endsWith(";") -> descriptor.substring(1, descriptor.length - 1).replace('/', '.')
        else -> primitive[descriptor] ?: descriptor
    }
    fun descriptor(value: Any): String {
        val text = when (value) {
            is Class<*> -> value.name
            is kotlin.reflect.KClass<*> -> value.java.name
            else -> value.toString()
        }
        return when {
            text.startsWith("[") -> text.replace('.', '/')
            text.endsWith("[]") -> "[" + descriptor(text.dropLast(2))
            text.startsWith("L") && text.endsWith(";") -> text.replace('.', '/')
            text in primitive -> text
            text in primitive.values -> primitive.entries.single { it.value == text }.key
            else -> "L" + text.replace('.', '/') + ";"
        }
    }
    fun type(value: Any) = name(descriptor(value))
    fun load(value: String, loader: ClassLoader): Class<*> = when (name(value)) {
        "void" -> Void.TYPE; "boolean" -> Boolean::class.javaPrimitiveType!!; "byte" -> Byte::class.javaPrimitiveType!!
        "short" -> Short::class.javaPrimitiveType!!; "char" -> Char::class.javaPrimitiveType!!; "int" -> Int::class.javaPrimitiveType!!
        "long" -> Long::class.javaPrimitiveType!!; "float" -> Float::class.javaPrimitiveType!!; "double" -> Double::class.javaPrimitiveType!!
        else -> Class.forName(if (descriptor(value).startsWith("[")) descriptor(value).replace('/', '.') else name(value), false, loader)
    }
}
