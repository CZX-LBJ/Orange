// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.wangzan101.mika.settings.FeatureFlags

@Composable
internal fun currentScreenMode(): Boolean {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    return remember(flags) { flags.mainScreenChanges() }.collectAsState(flags.mainScreenMode()).value
}
