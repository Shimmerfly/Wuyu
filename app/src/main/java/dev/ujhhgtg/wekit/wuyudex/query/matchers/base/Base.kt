package dev.ujhhgtg.wekit.wuyudex.query.matchers.base

import dev.ujhhgtg.wekit.wuyudex.query.enums.MatchType

data class IntRange(val min: Int, val max: Int = min) {
    init { require(min >= 0 && max >= min) }
    fun matches(value: Int) = value in min..max
}
data class AccessFlagsMatcher(val value: Int, val matchType: MatchType = MatchType.Contains) {
    fun matches(actual: Int) = if (matchType == MatchType.Equals) actual == value else actual and value == value
}
