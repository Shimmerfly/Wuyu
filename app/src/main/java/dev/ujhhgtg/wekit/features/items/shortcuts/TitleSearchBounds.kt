package dev.ujhhgtg.wekit.features.items.shortcuts

/** Find the available interval around the title without covering avatar/search/plus actions. */
object TitleSearchBounds {
    data class Span(val left: Int, val right: Int)
    fun fit(left: Int, right: Int, anchor: Int, obstacles: List<Span>, gap: Int, minimum: Int): Span? {
        if (right <= left || anchor !in left..right || gap < 0 || minimum <= 0) return null
        var start=left; var end=right
        for (obstacle in obstacles) {
            if (obstacle.right <= left || obstacle.left >= right) continue
            if (obstacle.left < anchor && obstacle.right > anchor) return null
            if (obstacle.right <= anchor) start=maxOf(start,obstacle.right+gap)
            if (obstacle.left >= anchor) end=minOf(end,obstacle.left-gap)
        }
        return if (end-start >= minimum) Span(start,end) else null
    }
}
