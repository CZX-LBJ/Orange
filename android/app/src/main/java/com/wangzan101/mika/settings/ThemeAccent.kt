// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.settings

/**
 * 默认使用橙色，保留旧版明确选择的强调色。色值见 ui/theme/Colors.kt。
 */
enum class ThemeAccent {
    Orange, Blue, Indigo, Purple, Pink, Teal, Graphite;

    companion object {
        fun parse(s: String?): ThemeAccent = entries.firstOrNull { it.name == s } ?: Orange
    }
}
