// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.wangzan101.mika.settings.ThemeAccent

/**
 * 界面用到的全部颜色。页面一律从 [MikaTheme.colors] 取,不写死色值。
 * 实色只用在强调(主按钮、选中、开关、用户消息)和状态(成功、需要你、出错);图标块一律中性。
 */
@Immutable
class MikaColors(
    /** 页面背景。 */
    val bg: Color,
    /** 卡片、分组。 */
    val surface: Color,
    /** 浅填充:次按钮、分段控件底、代码块底。 */
    val fill: Color,
    /** 文字三级:正文、次要、辅助。 */
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    /** 正文与辅助之间:比正文淡一点点的字(插话收成小字后用它)。 */
    val inkSoft: Color,
    /** 分隔线。 */
    val hair: Color,
    /** 卡片描边。 */
    val edge: Color,
    val accent: Color,
    val accentSoft: Color,
    /** 强调色上的文字和图标。 */
    val onAccent: Color,
    val ok: Color,
    val okSoft: Color,
    /** 「需要你」:[warn] 用于文字,[warnSolid] 用于圆点、描边。 */
    val warn: Color,
    val warnSolid: Color,
    val warnSoft: Color,
    val bad: Color,
    val badSoft: Color,
    /** 图标块的底。 */
    val neutralSoft: Color,
    /** Mika 回答的底:比页面背景深一点点的灰,和用户的蓝色气泡区分开。 */
    val answer: Color,
    /** 灰色胶囊、关着的开关。 */
    val greySoft: Color,
    /** 悬浮玻璃(输入栏、浮在内容上的按钮)的底和描边。 */
    val glass: Color,
    val glassEdge: Color,
    /** 卡片阴影;深色下卡片只靠描边,为透明。 */
    val cardShadow: Color,
    /** 悬浮元素的阴影。 */
    val floatShadow: Color,
    /** 开关的圆钮。 */
    val thumb: Color,
    /**
     * 图表里分类的颜色(例如每家服务商一种),按固定的先后取;超出的归到 [seriesOther]。
     * 只给图形上色,文字一律用 ink 三级。
     */
    val series: List<Color>,
    val seriesOther: Color,
    /** 图表的网格线。 */
    val grid: Color,
    val isDark: Boolean,
) {
    /** 换一种强调色,其余不变;淡底的透明度和原来一样(浅色 10%、深色 16%)。 */
    fun withAccent(accent: Color, onAccent: Color) = MikaColors(
        bg = bg, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
        accent = accent, accentSoft = accent.copy(alpha = if (isDark) 0x29 / 255f else 0x1A / 255f), onAccent = onAccent,
        ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
        neutralSoft = neutralSoft, answer = answer, greySoft = greySoft, glass = glass, glassEdge = glassEdge,
        cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
        grid = grid, isDark = isDark,
    )

    /**
     * 聊天页用的颜色:浅色下延续柔和暖象牙白底,回答是暖羊皮纸实色气泡,用户气泡是实色淡橙底;
     * 深色下回答是比页面亮一级的暖炭灰实色。实色不叠透明黑,避免发灰发脏。
     */
    fun forChat(): MikaColors {
        return MikaColors(
            bg = bg, surface = surface, fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair, edge = edge,
            accent = accent, accentSoft = accentSoft, onAccent = onAccent,
            ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
            neutralSoft = neutralSoft, answer = if (isDark) Color(0xFF211D19) else Color(0xFFF2EAE0), greySoft = greySoft,
            glass = if (isDark) Color(0xEB1D1A17) else Color(0xF5FFFDF9), glassEdge = glassEdge,
            cardShadow = cardShadow, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
            grid = grid, isDark = isDark,
        )
    }

    /**
     * 简约列表页(设置、AI 电话)的配色:暖米白底上放洁白暖卡片,极轻描边区分层级。
     * 深色下页面暖黑,分组暖炭灰。
     */
    fun forPlainList(): MikaColors = MikaColors(
        bg = if (isDark) Color(0xFF12100E) else Color(0xFFF4EDE3),
        surface = if (isDark) Color(0xFF1D1A17) else Color(0xFFFFFDF9),
        fill = fill, ink = ink, ink2 = ink2, ink3 = ink3, inkSoft = inkSoft, hair = hair,
        edge = if (isDark) Color(0x12F5EAE0) else Color(0x102A1E14),
        accent = accent, accentSoft = accentSoft, onAccent = onAccent,
        ok = ok, okSoft = okSoft, warn = warn, warnSolid = warnSolid, warnSoft = warnSoft, bad = bad, badSoft = badSoft,
        neutralSoft = neutralSoft, answer = answer, greySoft = greySoft, glass = glass, glassEdge = glassEdge,
        cardShadow = Color.Transparent, floatShadow = floatShadow, thumb = thumb, series = series, seriesOther = seriesOther,
        grid = grid, isDark = isDark,
    )

    /** 用户气泡的底:淡强调色压成实色。 */
    val userBubble: Color
        get() = accent.copy(alpha = if (isDark) 0.24f else 0.11f).compositeOver(bg)
}

val LightColors = MikaColors(
    bg = Color(0xFFFAF6F0),
    surface = Color(0xFFFFFDF9),
    fill = Color(0x122A1C12),
    ink = Color(0xFF1C1815),
    ink2 = Color(0xFF5A5149),
    ink3 = Color(0xFF72665C),
    inkSoft = Color(0xFF3E3731),
    hair = Color(0x182A1E14),
    edge = Color(0x142A1E14),
    accent = Color(0xFFC8440E),
    accentSoft = Color(0x1AC8440E),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF1E7E4C),
    okSoft = Color(0x1A1E7E4C),
    warn = Color(0xFF9C5E00),
    warnSolid = Color(0xFFD98B0A),
    warnSoft = Color(0x1CD98B0A),
    bad = Color(0xFFC9352B),
    badSoft = Color(0x1AC9352B),
    neutralSoft = Color(0x102A1C12),
    answer = Color(0xFFF2EAE0),
    greySoft = Color(0x246B5E52),
    glass = Color(0xDCFFFDF9),
    glassEdge = Color(0x1A2A1E14),
    cardShadow = Color(0xFF2B1C10),
    floatShadow = Color(0xFF24170D),
    thumb = Color(0xFFFFFDF9),
    series = listOf(Color(0xFFC8440E), Color(0xFF1E7E4C), Color(0xFF2E6DB4)),
    seriesOther = Color(0xFFB5ABA0),
    grid = Color(0x122A1E14),
    isDark = false,
)

val DarkColors = MikaColors(
    bg = Color(0xFF12100E),
    surface = Color(0xFF1D1A17),
    fill = Color(0x14F5EAE0),
    ink = Color(0xFFF5EFE7),
    ink2 = Color(0xFFB8ACA0),
    ink3 = Color(0xFFA89B90),
    inkSoft = Color(0xFFD5CBC0),
    hair = Color(0x1AF5EAE0),
    edge = Color(0x14F5EAE0),
    accent = Color(0xFFFF985A),
    accentSoft = Color(0x29FF985A),
    onAccent = Color(0xFF2B150A),
    ok = Color(0xFF47BC7C),
    okSoft = Color(0x2447BC7C),
    warn = Color(0xFFF2B649),
    warnSolid = Color(0xFFE59D1A),
    warnSoft = Color(0x29E59D1A),
    bad = Color(0xFFF2665E),
    badSoft = Color(0x24F2665E),
    neutralSoft = Color(0x14F5EAE0),
    answer = Color(0xFF211D19),
    greySoft = Color(0x3894877A),
    glass = Color(0xD91D1A17),
    glassEdge = Color(0x1CF5EAE0),
    cardShadow = Color.Transparent,
    floatShadow = Color(0xFF000000),
    thumb = Color(0xFFF5EFE7),
    series = listOf(Color(0xFFE25B1E), Color(0xFF47BC7C), Color(0xFF5A98E0)),
    seriesOther = Color(0xFF6B6158),
    grid = Color(0x14F5EAE0),
    isDark = true,
)

/** 按深浅色和强调色取整套颜色。默认暖焦橙就是 [LightColors] / [DarkColors] 本身;别的颜色只换强调色那三项。 */
fun palette(dark: Boolean, accent: ThemeAccent): MikaColors {
    val base = if (dark) DarkColors else LightColors
    if (accent == ThemeAccent.Orange) return base
    val (color, on) = accentTone(accent, dark)
    return base.withAccent(color, on)
}

/**
 * 强调色在浅色 / 深色下的取值,和它上面的文字、图标色。
 * 文字的对比度不低于默认强调色,和页面背景的对比度不低于 3:1(见 `AccentPaletteTest`)。
 */
fun accentTone(accent: ThemeAccent, dark: Boolean): Pair<Color, Color> = when (accent) {
    ThemeAccent.Orange -> (if (dark) DarkColors else LightColors).let { it.accent to it.onAccent }
    ThemeAccent.Blue -> Color(if (dark) 0xFF3D97FF else 0xFF0A7CFF) to Color.White
    ThemeAccent.Indigo -> Color(if (dark) 0xFF726FF5 else 0xFF4E4CC7) to Color.White
    ThemeAccent.Purple -> Color(if (dark) 0xFFB352E6 else 0xFF8A30C9) to Color.White
    ThemeAccent.Pink -> Color(if (dark) 0xFFE64270 else 0xFFCC265C) to Color.White
    ThemeAccent.Teal -> Color(if (dark) 0xFF17928B else 0xFF0A7C77) to Color.White
    // 深色下的石墨是暖米灰,上面配深炭字
    ThemeAccent.Graphite -> if (dark) Color(0xFFE8E2DA) to Color(0xFF1A1714) else Color(0xFF332E2A) to Color.White
}

/** 没有包在 [MikaTheme] 里时(比如界面测试)按浅色。 */
val LocalMikaColors = staticCompositionLocalOf { LightColors }
