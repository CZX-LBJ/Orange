// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.settings

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 按应用操作节奏:首次读取把内置 careful App 预置为「像人」,之后只看存下的列表;删光也不再重新预置。 */
class FeatureFlagsAppPaceTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun homeAssistantAndSettingsShareOneScreenChoice() = runTest {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        val home = FeatureFlags(prefs)
        val panel = FeatureFlags(prefs)
        val states = mutableListOf<Boolean>()
        val collector = launch { panel.mainScreenChanges().take(3).toList(states) }
        testScheduler.runCurrent()
        home.setMainScreenMode(false)
        testScheduler.runCurrent()
        assertEquals(false, FeatureFlags(prefs).mainScreenMode())
        panel.setMainScreenMode(true)
        testScheduler.runCurrent()
        assertEquals(listOf(true, false, true), states)
        assertTrue(home.mainScreenMode())
        assertEquals(false, home.mainScreenMode(local = false))
        collector.cancel()
    }

    private fun flags() = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())

    @Test fun shortDwellIsLocalOnlyAndKeepsAppPreferences() {
        val f = flags()
        val original = f.appPaceOverrides()
        assertTrue(f.shortDwell(true))
        f.setShortDwell(false)
        assertEquals(false, f.shortDwell(true))
        f.setShortDwell(true)
        assertEquals(false, f.shortDwell(false))
        assertEquals(original, f.appPaceOverrides())
    }

    @Test fun localScreenChoiceIsPersistentAndNeverChangesRemoteJobs() {
        val f = flags()
        assertTrue(f.mainScreenMode())
        assertEquals(false, f.mainScreenMode(local = false))
        f.setMainScreenMode(false)
        assertEquals(false, f.mainScreenMode())
        f.setMainScreenMode(true)
        assertEquals(false, f.mainScreenMode(local = false))
    }

    @Test fun seedsBuiltInCarefulAppsOnFirstRead() {
        val f = flags()
        val overrides = f.appPaceOverrides()
        // 内置 App 知识标 careful 的全部包名,预置为「像人」
        val careful = GuideCatalog.loadBundled().carefulApps()
        assertTrue(careful.isNotEmpty())
        assertEquals(careful.associateWith { OperatingPace.HUMAN }, overrides)
        // 已落盘:第二次读同一份,不再重新预置
        assertEquals(overrides, f.appPaceOverrides())
    }

    @Test fun keepsEditsAndEmptyMeansEmpty() {
        val f = flags()
        f.appPaceOverrides()
        f.setAppPaceOverrides(mapOf("com.xing" to OperatingPace.FAST))
        assertEquals(mapOf("com.xing" to OperatingPace.FAST), f.appPaceOverrides())
        // 删光 = 明确不再按应用区分,不重新预置
        f.setAppPaceOverrides(emptyMap())
        assertEquals(emptyMap<String, OperatingPace>(), f.appPaceOverrides())
    }

    @Test fun survivesOddPackageNamesAndUnknownPaces() {
        val f = flags()
        f.setAppPaceOverrides(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN))
        assertEquals(mapOf("com.\"we\\ird\"" to OperatingPace.HUMAN), f.appPaceOverrides())
        // 手写进来的坏值:认不出的档名跳过(向前兼容,旧版存的档位新版改名不至于整表作废)
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", """{"com.a":"FAST","com.b":"quick"}""").commit()
        assertEquals(mapOf("com.a" to OperatingPace.FAST), FeatureFlags(prefs).appPaceOverrides())
    }

    /** 存盘格式不变:按包名排序的紧凑 JSON 对象,和以前手拼的一字不差。 */
    @Test fun storedFormatIsSortedCompactJson() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        FeatureFlags(prefs).setAppPaceOverrides(mapOf("com.b" to OperatingPace.HUMAN, "com.a" to OperatingPace.FAST, "com.\"q\\" to OperatingPace.HUMAN))
        assertEquals("""{"com.\"q\\":"HUMAN","com.a":"FAST","com.b":"HUMAN"}""", prefs.getString("app_pace_overrides", null))
    }

    @Test fun corruptStoredJsonFallsBackToSeeding() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putString("app_pace_overrides", "{oops").commit()
        val overrides = FeatureFlags(prefs).appPaceOverrides()
        assertEquals(GuideCatalog.loadBundled().carefulApps().associateWith { OperatingPace.HUMAN }, overrides)
    }
}
