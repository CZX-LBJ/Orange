// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.voice.ondevice

import android.content.Context
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 随 APK 一起打包的离线语音包。
 *
 * 资源在 `assets/voice-models/bundled/<包 id>/<文件名>`。启动时把尚未安装的包复制进
 * [VoicePackStore] 的 staging，按清单核对大小和 SHA-256 后再提交，并登记进语音目录；
 * 之后设置页显示「已安装」，识别可在完全离线的情况下使用，不需要再下载或买云端额度。
 *
 * 如果某个包没有打进 APK（或文件不全），这里直接跳过，仍可走原来的网络下载。
 */
object BundledVoicePacks {
    private const val ROOT = "voice-models/bundled"

    /** 这个包是否完整地随 APK 打包了。 */
    fun bundled(context: Context, entry: VoicePackEntry): Boolean = try {
        val files = context.assets.list("$ROOT/${entry.id}").orEmpty().toSet()
        entry.files.all { it.name in files }
    } catch (_: Exception) {
        false
    }

    /**
     * 把 APK 里带的语音包装到本机。已安装当前版本的包会跳过；单个包失败只清理该包的 staging，
     * 不影响其他包，也不影响 App 启动。
     */
    suspend fun installMissing(
        context: Context,
        catalog: VoicePackCatalog,
        store: VoicePackStore,
        voiceCatalog: VoiceCatalogStore,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) {
        withContext(io) {
            for (entry in catalog.packs) {
                if (store.installed(entry) != null) {
                    // restoreInstalled 已在启动清理阶段登记过；这里不再反复写语音目录，避免每次启动都改快照。
                    continue
                }
                if (!bundled(context, entry)) continue
                val staging = try {
                    store.stagingDir(entry)
                } catch (e: Exception) {
                    MikaLog.w(TAG, "voice pack ${entry.id}: cannot create staging", e)
                    continue
                }
                try {
                    for (file in entry.files) {
                        copyAsset(context, "$ROOT/${entry.id}/${file.name}", File(staging, file.name))
                        val actualSize = File(staging, file.name).length()
                        if (actualSize != file.size) {
                            throw IllegalStateException("${entry.id}/${file.name} size $actualSize != ${file.size}")
                        }
                        val actualSha = sha256(File(staging, file.name))
                        if (!actualSha.equals(file.sha256, ignoreCase = true)) {
                            throw IllegalStateException("${entry.id}/${file.name} sha256 mismatch")
                        }
                    }
                    store.commit(entry, staging)
                    voiceCatalog.installVoicePack(entry)
                    android.util.Log.i(TAG, "installed bundled voice pack ${entry.id}")
                } catch (e: Exception) {
                    runCatching { store.abandon(entry) }
                    MikaLog.w(TAG, "bundled voice pack ${entry.id} could not be installed", e)
                }
            }
        }
    }

    private fun copyAsset(context: Context, asset: String, target: File) {
        if (target.exists()) target.delete()
        context.assets.open(asset).use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output, 1024 * 1024) }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val TAG = "OrangeVoice"
}
