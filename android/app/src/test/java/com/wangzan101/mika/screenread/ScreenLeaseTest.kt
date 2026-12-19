// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import org.junit.Assert.*
import org.junit.Test

class ScreenLeaseTest {
    @Test fun onlyFreshSequentialVoiceTurnsFromOneConversation() {
        val lease = ScreenLease("voice", continuous = true)
        assertFalse(lease.claim("voice", "one", true))
        assertFalse(lease.admit("other"))
        assertTrue(lease.admit("voice"))
        assertFalse(lease.claim("voice", "remote", false))
        assertTrue(lease.claim("voice", "one", true))
        assertFalse(lease.admit("voice"))
        assertFalse(lease.release("two"))
        assertTrue(lease.release("one"))
        assertFalse(lease.valid("one"))
        assertTrue(lease.admit("voice"))
        assertFalse(lease.claim("voice", "one", true))
        assertTrue(lease.claim("voice", "two", true))
        assertEquals("two", lease.close())
        assertFalse(lease.admit("voice"))
        assertFalse(lease.release("two"))
    }
    @Test fun staleStartCannotClaimAfterStop() {
        val lease = ScreenLease("voice", true)
        assertTrue(lease.admit("voice"))
        lease.revokePending()
        assertFalse(lease.claim("voice", "turn", true))
        assertNull(lease.close())
    }
    @Test fun aGrantIsBoundToOneRunAndCannotBeReopened() {
        val lease = ScreenLease("chat")
        assertFalse(lease.claim("other", "task", true))
        assertFalse(lease.claim("chat", "task", false))
        assertTrue(lease.claim("chat", "task", true))
        assertTrue(lease.valid("task"))
        assertFalse(lease.valid("later"))
        assertFalse(lease.claim("chat", "later", true))
        assertEquals("task", lease.close())
        assertFalse(lease.valid("task"))
        assertFalse(lease.claim("chat", "task", true))
        assertNull(lease.close())
    }
    @Test fun revocationBeforeDispatchCancelsPendingUse() {
        val lease = ScreenLease("chat")
        assertNull(lease.close())
        assertFalse(lease.claim("chat", "task", true))
    }
    @Test fun differentPageInvalidatesPositionsButMinorAnimationsDoNot() {
        val start = PageProof.sample(480, 960) { _, _ -> -1 }
        assertTrue(start.matches(PageProof.sample(1080, 2376) { _, y -> if (y < 50) 0 else -1 }))
        assertFalse(start.matches(PageProof.sample(480, 960) { x, _ -> if (x > 200) 0 else -1 }))
    }
}
