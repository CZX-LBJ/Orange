// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.*
import org.junit.Test

class PrimaryAppTest {
    @Test fun exactOwnerAndLabelOnly() {
        val chooser = "com.oplus.multiapp"
        assertEquals(0, PrimaryApp.index(chooser, "抖音", listOf("抖音", "抖音(分身)")))
        assertEquals(1, PrimaryApp.index(chooser, "微信", listOf("微信（分身）", "微信")))
        assertNull(PrimaryApp.index(chooser, "微信", listOf("微信", "微信")))
        assertNull(PrimaryApp.index(chooser, "微信", listOf("微信", "微信支付")))
        assertNull(PrimaryApp.index("untrusted", "微信", listOf("微信", "微信(分身)")))
        assertNull(PrimaryApp.index(chooser, "抖音", listOf("微信", "微信(分身)")))
    }
}
