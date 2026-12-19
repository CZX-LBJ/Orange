// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.diag

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** App 主干的警告和错误都经 MikaLog,才进得了诊断包。 */
class LogRuleTest {
    private val main = File("src/main/java/com/wangzan101/mika")
    private val bare = Regex("""(^|[^A-Za-z_.])Log\.(w|e)\(|android\.util\.Log\.(w|e)\(""")

    @Test fun warningsAndErrorsGoThroughMikaLog() {
        assertTrue("找不到源码目录(工作目录应为 app/)", main.isDirectory)
        val bad = main.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.name != "OrangeLog.kt" }
            .flatMap { f ->
                f.readLines().withIndex().filter { (_, line) ->
                    val t = line.trim()
                    !t.startsWith("//") && !t.startsWith("*") && bare.containsMatchIn(t)
                }.map { (i, line) -> "${f.relativeTo(main)}:${i + 1}: ${line.trim()}" }
            }.toList()
        assertTrue(
            "直接调了 Log.w / Log.e,这些警告进不了诊断包。改成 OrangeLog.w / OrangeLog.e(参数一样,照样进 logcat):\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
