package com.xingheyuzhuan.shiguangschedule.tool

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.core.context.GlobalContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Android 侧的应用内下载。
 *
 * 用 OkHttp 自己拉流，好处是能拿到「当前下了多少 / 现在多快」，
 * 并且可以在一条线路明显卡死时主动掐掉换下一条——浏览器里做不到这件事。
 */
actual object PlatformUpdateDownloader {

    actual val supported: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // 卡住 8 秒没有任何字节就抛异常，交给上层换线路
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    actual suspend fun download(
        sources: List<UpdateSource>,
        onProgress: (UpdateDownloadState) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        val ctx: Context = GlobalContext.get().get()
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val target = File(dir, "shiguang-update.apk")

        for (source in sources) {
            val part = File(dir, "shiguang-update.part")
            if (part.exists()) part.delete()

            val ok = try {
                downloadOne(source, part, onProgress)
            } catch (e: Exception) {
                false
            }

            if (ok && part.length() > 1_000_000L && looksLikeApk(part)) {
                if (target.exists()) target.delete()
                if (part.renameTo(target)) return@withContext target.absolutePath
            }
            if (part.exists()) part.delete()
        }
        null
    }

    /** 下一条线路，成功后返回 true */
    private fun downloadOne(
        source: UpdateSource,
        part: File,
        onProgress: (UpdateDownloadState) -> Unit
    ): Boolean {
        // Gitee 的直链最终会 302 到 foruda CDN，那个 200 响应是 chunked，
        // GET 读 contentLength() 只能拿到 -1，进度条就会退化成"不知道总量"。
        // 单独发一次 HEAD 能拿到准确字节数（实测 6,351,786），代价是几百毫秒。
        val presetTotal = if (source.label.contains("Gitee")) probeLength(source.url) else 0L

        val request = Request.Builder()
            .url(source.url)
            .header("User-Agent", "ShiGuangSchedule-Update/1.0")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return false
            val body = response.body ?: return false
            val total = body.contentLength().takeIf { it > 0 } ?: presetTotal

            var transferred = 0L
            var windowTs = System.currentTimeMillis()
            var windowBytes = 0L
            var lastEmit = 0L

            body.byteStream().use { input ->
                FileOutputStream(part).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        transferred += read

                        val now = System.currentTimeMillis()
                        if (now - windowTs >= 1000) {
                            val speed = (transferred - windowBytes) * 1000 / (now - windowTs)
                            // 6 秒窗口几乎没有进展：这条线路基本是 0 速，换下一条
                            if (now - windowTs in 6000..8000 && transferred - windowBytes < 96 * 1024) {
                                throw IllegalStateException("线路 ${source.label} 6 秒只下了不到 96 KB")
                            }
                            windowTs = now
                            windowBytes = transferred

                            if (now - lastEmit >= 250) {
                                lastEmit = now
                                emit(
                                    onProgress,
                                    UpdateDownloadState(
                                        running = true,
                                        percent = if (total > 0) (transferred.toFloat() / total) else 0f,
                                        transferred = transferred,
                                        total = total,
                                        speedBps = speed,
                                        sourceLabel = source.label
                                    )
                                )
                            }
                        }
                    }
                    out.flush()
                }
            }

            if (total > 0 && transferred < total) return false

            emit(
                onProgress,
                UpdateDownloadState(
                    running = true,
                    percent = 1f,
                    transferred = transferred,
                    total = if (total > 0) total else transferred,
                    speedBps = 0L,
                    sourceLabel = source.label
                )
            )
            return true
        }
    }

    /**
     * 只探长度，不下载：HEAD 跟随 302 后拿 Content-Length。
     * 拿不到（403/无该头/超时）就返回 0，上层退化成"只显示已下载量"。
     */
    private fun probeLength(url: String): Long = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "ShiGuangSchedule-Update/1.0")
            .head()
            .build()
        client.newCall(req).execute().use { r ->
            if (r.isSuccessful) r.body?.contentLength()?.takeIf { it > 0 } ?: 0L else 0L
        }
    } catch (e: Exception) {
        0L
    }

    private fun emit(onProgress: (UpdateDownloadState) -> Unit, state: UpdateDownloadState) {
        mainHandler.post { onProgress(state) }
    }

    /** 简单校验：APK 是 zip，头两个字节必须是 PK */
    private fun looksLikeApk(file: File): Boolean = try {
        file.inputStream().use { input ->
            val head = ByteArray(2)
            input.read(head) == 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        }
    } catch (e: Exception) {
        false
    }

    actual fun install(filePath: String): Boolean = try {
        val ctx: Context = GlobalContext.get().get()
        val file = File(filePath)
        if (!file.exists()) {
            false
        } else {
            val uri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            true
        }
    } catch (e: Exception) {
        false
    }

    actual fun openInstallPermissionSettings(): Boolean = try {
        val ctx: Context = GlobalContext.get().get()
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }
}
