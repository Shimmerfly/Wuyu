package dev.ujhhgtg.wekit.wuyudex.query

import dev.ujhhgtg.wekit.wuyudex.query.matchers.*
import dev.ujhhgtg.wekit.wuyudex.result.ClassData

open class SearchScope {
    var packages: List<String> = emptyList()
    var excludedPackages: List<String> = emptyList()
    var ignoreCase: Boolean = false
    var classes: List<ClassData>? = null
    fun searchPackages(vararg values: String) { packages = values.toList() }
    fun searchPackages(values: Collection<String>) { packages = values.toList() }
    fun excludePackages(vararg values: String) { excludedPackages = values.toList() }
    fun excludePackages(values: Collection<String>) { excludedPackages = values.toList() }
    fun ignorePackagesCase(value: Boolean) { ignoreCase = value }
    fun searchInClass(values: Collection<ClassData>) { classes = values.toList() }
    fun accepts(name: String): Boolean = (packages.isEmpty() || packages.any { name.startsWith(it, ignoreCase) }) &&
        excludedPackages.none { name.startsWith(it, ignoreCase) }
}
class FindClass : SearchScope() {
    var matcher: ClassMatcher? = null
    fun matcher(block: ClassMatcher.() -> Unit) { matcher = ClassMatcher().apply(block) }
    fun matcher(value: ClassMatcher) { matcher = value }
}
class FindMethod : SearchScope() {
    var matcher: MethodMatcher? = null
    fun matcher(block: MethodMatcher.() -> Unit) { matcher = MethodMatcher().apply(block) }
    fun matcher(value: MethodMatcher) { matcher = value }
}
class FindField : SearchScope() {
    var matcher: FieldMatcher? = null
    fun matcher(block: FieldMatcher.() -> Unit) { matcher = FieldMatcher().apply(block) }
    fun matcher(value: FieldMatcher) { matcher = value }
}
