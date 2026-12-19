// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import kotlin.math.*

/** Locate the hollow ring and lower-right stem of a magnifier in a known toolbar.
 * Reject plus buttons, unread badges and multiple plausible icons. Works in dark mode too.
 * No coordinates are reused across pages. */
internal object ToolbarSearch {
    private val samples = (0 until 16).map { cos(it * PI / 8.0) to sin(it * PI / 8.0) }
    fun find(width: Int, height: Int, pixel: (Int, Int) -> Int): Pair<Int, Int>? {
        if (width < 240 || height < width) return null
        val unit = (width / 540).coerceAtLeast(1)
        val maxR = min(width / 30, height / 29)
        val minR = max(5, width / 78)
        val x0 = width * 62 / 100
        val y0 = max(maxR + 1, height / 23)
        val y1 = min(height / 6, width / 3)
        val patch = Array(y1 + 2 * maxR + 3) { y ->
            IntArray(width - x0 + maxR + 5) { x ->
                val p = pixel((x0 - maxR - 3 + x).coerceIn(0, width - 1), y)
                ((p shr 16 and 255) + (p shr 8 and 255) * 2 + (p and 255)) / 4
            }
        }
        fun lum(x: Int, y: Int) = patch[y][x - x0 + maxR + 3]
        var hit: Pair<Int, Int>? = null
        var best = 0
        for (y in y0..y1 step unit) for (x in x0 until width - 2 * maxR step unit) {
            val center = lum(x,y)
            fun ink(a: Int, b: Int) = abs(lum(a,b) - center) >= 72
            if (ink(x + minR / 2, y) || ink(x, y - minR / 2)) continue
            for (r in minR..maxR step unit) {
                if (!ink(x-r,y) || !ink(x+r,y) || !ink(x,y-r) || !ink(x,y+r)) continue
                if (ink(x+r/2,y) || ink(x,y+r/2) || ink(x-r/2,y) || ink(x,y-r/2)) continue
                var score = 0
                for ((dx, dy) in samples) {
                    val px = (dx*r).roundToInt()
                    val py = (dy*r).roundToInt()
                    if (ink(x+px, y+py) && !ink(x+px/2, y+py/2)) score++
                }
                if (score < 14) continue
                if (!ink(x+r,y+r) || !ink(x+11*r/10,y+11*r/10) || ink(x-r,y-r)) continue
                if (hit != null && (abs(hit.first-x) > r || abs(hit.second-y) > r)) return null
                if (score > best) { hit = x to y; best = score }
            }
        }
        return hit
    }
}
