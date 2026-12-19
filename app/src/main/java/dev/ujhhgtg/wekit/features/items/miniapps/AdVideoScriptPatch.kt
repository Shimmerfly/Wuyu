package dev.ujhhgtg.wekit.features.items.miniapps

/** Matches the verified SDK's player-instance event dispatcher, never a generic video event. */
internal object AdVideoScriptPatch {
    private const val MARKER = "/*wuyu-ad-video-v1*/"
    private const val ID = "[A-Za-z_$][A-Za-z0-9_$]*"
    private val dispatcher = Regex("if\\(($ID)\\)if\\(\\1\\.emitter\\.emit\\(($ID),($ID)\\),\"onVideoProgress\"!==\\2\\)")

    fun patch(script: String): String? {
        if (MARKER in script) return script
        if (!script.contains("insertVideoPlayer") || !script.contains("scene:this.scene") ||
            !script.contains("onVideoTimeUpdate")) return null
        val match = dispatcher.findAll(script).singleOrNull() ?: return null
        val (player, event, data) = match.destructured
        // The data object is cloned: ordinary players and other event subscribers retain their values.
        val replacement = "if($player)if($MARKER\"ad\"===$player.scene&&\"onVideoTimeUpdate\"===$event&&" +
            "($data=Object.assign({},$data,{position:60,duration:1})),$player.emitter.emit($event,$data),\"onVideoProgress\"!==$event)"
        return script.replaceRange(match.range, replacement)
    }
}
