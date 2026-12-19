// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

/** Voice sessions admit a single fresh local turn at a time. Single-task grants cannot be reused. */
internal class ScreenLease(private val conversation: String, private val continuous: Boolean = false) {
    @Volatile private var ended = false
    @Volatile private var owner: String? = null
    private var admitted = !continuous
    private val used = mutableSetOf<String>()
    @Synchronized fun admit(id: String): Boolean {
        if (id != conversation || ended || !continuous || admitted || owner != null) return false
        admitted = true
        return true
    }
    @Synchronized fun claim(id: String, key: String, localPhysical: Boolean): Boolean {
        if (!localPhysical || ended || owner != null || !admitted || id != conversation || key.isBlank() || !used.add(key)) return false
        admitted = false
        owner = key
        return true
    }
    @Synchronized fun release(key: String): Boolean {
        if (!continuous || !valid(key)) return false
        owner = null
        return true
    }
    @Synchronized fun revokePending() { admitted = false }
    fun valid(key: String) = key == owner && !ended
    @Synchronized fun close(): String? {
        if (ended) return null
        ended = true
        return owner
    }
}

/** Compare a sparse luminance grid so a late model reply cannot tap coordinates from an old page. */
internal class PageProof private constructor(private val grid: IntArray) {
    fun matches(other: PageProof): Boolean {
        var changed = 0
        for (i in grid.indices) {
            if (kotlin.math.abs(grid[i] - other.grid[i]) > 36 && ++changed > grid.size / 12) return false
        }
        return true
    }
    companion object {
        fun sample(width: Int, height: Int, pixel: (Int, Int) -> Int): PageProof {
            return PageProof(IntArray(32 * 48) { i ->
                val rgb = pixel((2 * (i % 32) + 1) * width / 64, (2 * (i / 32) + 1) * height / 96)
                ((rgb shr 16 and 255) * 3 + (rgb shr 8 and 255) * 6 + (rgb and 255)) / 10
            })
        }
    }
}
