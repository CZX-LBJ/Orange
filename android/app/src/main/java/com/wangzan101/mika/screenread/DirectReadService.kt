// Copyright Orange contributors. SPDX-License-Identifier: MIT
package com.wangzan101.mika.screenread

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.WindowManager
import android.widget.Toast
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.PhoneOcr
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.media.BitmapImageOps
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/** A user-authorized, one-frame reader. No task, accessibility connection, or app overlay is needed. */
internal object DirectRead {
    enum class State { Idle, Waiting, Reading }
    val state = MutableStateFlow(State.Idle)
    val result = MutableStateFlow<String?>(null)
    var service: DirectReadService? = null
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { result.value = null }

    fun forget() {
        handler.removeCallbacks(expire)
        result.value = null
    }
    fun publish(text: String) {
        forget()
        result.value = text
        handler.postDelayed(expire, 120_000)
    }
    fun request() = service?.read() == true
    fun allowed(context: Context): Boolean {
        val access = (context.applicationContext as MikaApp).appAccess
        // MediaProjection does not identify the selected source package. Fail closed for restricted apps.
        return !access.sensitiveUi && access.current().let { it.available && it.denial(null) == null } &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
            context.getSystemService(PowerManager::class.java).isInteractive
    }
}

class DirectReadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val session = UUID.randomUUID().toString()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var closed = false
    private var width = 0
    private var height = 0
    private var timeout: Job? = null
    private val channelId = "orange.direct.read"
    private val notificationId = 48732
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { if (projection != null) finish() }
    }
    private val lock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { finish() }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(lock, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        fun pending(command: String) = PendingIntent.getService(this, 0,
            Intent(this, DirectReadService::class.java).setAction(session + command),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        return Notification.Builder(this, channelId).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Orange · 直接识屏")
            .setContentText("点此读取一次，随后停止共享。60 秒后自动取消。")
            .setContentIntent(pending("read")).setOnlyAlertOnce(true).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "停止共享", pending("stop")).build()).build()
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            session + "read" -> read()
            session + "stop" -> finish()
            "start" -> if (DirectRead.service == null && !closed) {
                val grant = intent.getParcelableExtra<Intent>("permission")
                if (ScreenTaskService.running.value) finish("请先结束正在进行的看屏任务。")
                else if (grant == null || !DirectRead.allowed(this)) finish("当前无法开始共享，请检查锁屏和应用访问设置。")
                else try {
                    begin(grant)
                } catch (_: Exception) {
                    finish("系统未能开启画面共享，请重新授权。")
                }
            }
            else -> if (DirectRead.service == null) finish()
        }
        return START_NOT_STICKY
    }

    private fun begin(grant: Intent) {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(channelId, "直接识屏", NotificationManager.IMPORTANCE_LOW))
        check(notifications.areNotificationsEnabled() && notifications.getNotificationChannel(channelId).importance != NotificationManager.IMPORTANCE_NONE)
        check(enterForeground(notificationId, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, Build.VERSION_CODES.Q) { notification() })
        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, grant))
        projection = p
        p.registerCallback(callback, handler)
        val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val scale = minOf(1.0, 2400.0 / maxOf(bounds.width(), bounds.height()))
        width = (bounds.width() * scale).toInt()
        height = (bounds.height() * scale).toInt()
        // No output surface or pixels are retained while waiting for the user's explicit action.
        display = requireNotNull(p.createVirtualDisplay("Orange screen text", width, height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, handler))
        DirectRead.service = this
        DirectRead.forget()
        DirectRead.state.value = DirectRead.State.Waiting
        timeout = scope.launch {
            delay(60_000)
            finish()
        }
    }

    internal fun read(): Boolean {
        if (closed || DirectRead.state.value != DirectRead.State.Waiting || display == null) return false
        DirectRead.state.value = DirectRead.State.Reading
        timeout?.cancel()
        scope.launch {
            try {
                delay(1100) // let the notification shade collapse before the first frame
                if (!DirectRead.allowed(this@DirectReadService)) return@launch finish()
                val input = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                reader = input
                requireNotNull(display).surface = input.surface
                val bitmap = withTimeoutOrNull(3200) {
                    var captured: Bitmap? = null
                    while (captured == null) {
                        delay(90)
                        captured = input.acquireLatestImage()?.use { it.toBitmap() }
                    }
                    captured
                }
                releaseProjection()
                if (bitmap == null) return@launch finish("未取得共享画面。请检查系统是否允许共享该页面。")
                if (!DirectRead.allowed(this@DirectReadService) || BitmapImageOps.isMostlyBlack(bitmap) ||
                    DirectReadText.blankCenter(bitmap.width, bitmap.height, bitmap::getPixel)) {
                    bitmap.recycle()
                    return@launch finish("没有可读画面。可能是窗口受保护或页面未显示，已停止。")
                }
                // PhoneOcr owns and releases this bitmap, including on recognition failure.
                val lines = withTimeout(10_000) { PhoneOcr.read(bitmap) }
                if (DirectRead.allowed(this@DirectReadService)) finish(DirectReadText.render(lines)) else finish()
            } catch (e: TimeoutCancellationException) {
                finish("本机识别超时，已停止。")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finish("未能读取这次共享的画面，已停止。")
            }
        }
        return true
    }

    private fun releaseProjection() {
        val p = projection
        projection = null
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
        runCatching { p?.unregisterCallback(callback) }
        runCatching { p?.stop() }
    }

    internal fun finish(message: String? = null) {
        if (closed) return
        closed = true
        scope.cancel()
        releaseProjection()
        if (DirectRead.service === this) DirectRead.service = null
        DirectRead.state.value = DirectRead.State.Idle
        if (message != null) {
            DirectRead.publish(message)
            Toast.makeText(this, "识屏已结束，回到 Orange「手机操作」查看结果。", Toast.LENGTH_SHORT).show()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(lock)
        finish()
        super.onDestroy()
    }
}

internal fun Image.toBitmap(): Bitmap {
    val plane = planes.first()
    require(plane.pixelStride == 4 && plane.rowStride >= width * 4)
    val src = plane.buffer
    val packed = java.nio.ByteBuffer.allocateDirect(width * height * 4)
    val base = src.position()
    repeat(height) { y ->
        val offset = base + y * plane.rowStride
        src.limit(offset + width * 4)
        src.position(offset)
        packed.put(src)
    }
    packed.flip()
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(packed) }
}
