// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo

/** Only choose an exact, unique original when the system offers its named clone. */
internal object PrimaryApp {
    private val systems = setOf("com.oplus.multiapp", "com.coloros.multiapp")
    private fun clean(label: String) = label.filterNot(Char::isWhitespace).replace('（', '(').replace('）', ')')

    fun index(owner: String, requested: String, options: List<String>): Int? {
        if (owner !in systems || requested.isBlank() || options.size != 2) return null
        val main = clean(requested)
        val names = options.map(::clean)
        val i = names.indices.singleOrNull { names[it] == main } ?: return null
        return i.takeIf { names[1 - i] in setOf("$main(分身)", "$main(應用分身)", "$main(Clone)", "$main(Appcloner)") }
    }

    fun choose(service: ScreenAccessibility, target: String, allowed: (String) -> Boolean): Boolean {
        val root = service.rootInActiveWindow ?: return false
        val owner = root.packageName?.toString() ?: return false
        if (owner !in systems || !allowed(owner) || !allowed(target)) return false
        val pm = service.packageManager
        val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(target, 0)).toString() }.getOrNull() ?: return false
        val nodes = root.breadthFirst(100).filter { it.isVisibleToUser && it.viewIdResourceName in
            setOf("$owner:id/info_lable", "$owner:id/info_label") }.toList()
        val i = index(owner, name, nodes.map { it.text?.toString().orEmpty() }) ?: return false
        val entry = nodes[i]
        val button = entry.selfAndAncestors(3).firstOrNull { it.isClickable && it.isEnabled } ?: return false
        if (!entry.refresh() || entry.text?.toString()?.let(::clean) != clean(name) ||
            !button.refresh() || !button.isVisibleToUser ||
            service.rootInActiveWindow?.windowId != root.windowId || !allowed(target) || !allowed(owner)) return false
        return button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
