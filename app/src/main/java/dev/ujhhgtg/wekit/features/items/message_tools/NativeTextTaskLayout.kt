package dev.ujhhgtg.wekit.features.items.message_tools

/** Layout of the native send task's captured destination, body, flags and arguments. */
data class NativeTextTaskLayout(val talker: Int, val text: Int, val flags: Int, val arguments: Int,
                                val source: Int? = null) {
    companion object {
        fun fromTypes(types: List<String>): NativeTextTaskLayout {
            val arguments = types.indices.single {
                types[it] == "java.util.Map" || types[it] == "java.util.HashMap"
            }
            check(arguments >= 3 && types.count { it == "int" } == 1 && types[arguments - 1] == "int") {
                "Native text task does not have one captured flags/map pair"
            }
            check(types[arguments - 3] == "java.lang.String" && types[arguments - 2] == "java.lang.String") {
                "Native text task destination/body captures changed"
            }
            // The optional strings after the map are weapp source and then explicit msgSource.
            // Earlier task shapes have neither or only the first of these captures.
            val sourceStrings = types.drop(arguments + 1).takeWhile { it == "java.lang.String" }.size
            check(sourceStrings <= 2) { "Native text task has unknown source captures" }
            return NativeTextTaskLayout(arguments - 3, arguments - 2, arguments - 1, arguments,
                if (sourceStrings == 2) arguments + 2 else null)
        }
    }
}
