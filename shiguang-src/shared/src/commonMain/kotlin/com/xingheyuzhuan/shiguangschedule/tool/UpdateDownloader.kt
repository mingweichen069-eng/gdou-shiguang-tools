package com.xingheyuzhuan.shiguangschedule.tool

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 一条下载线路：label 只用来给用户看清楚走的哪条，url 是真实地址。
 */
data class UpdateSource(
    val label: String,
    val url: String
)

/**
 * 应用内下载的即时状态（进度弹窗直接读它）。
 */
data class UpdateDownloadState(
    val running: Boolean = false,
    val percent: Float = 0f,
    val transferred: Long = 0L,
    val total: Long = 0L,
    val speedBps: Long = 0L,
    /** 当前正在尝试的线路名 */
    val sourceLabel: String = "",
    val attempt: Int = 0,
    val attemptTotal: Int = 0,
    val finished: Boolean = false,
    val installed: Boolean = false,
    val error: String? = null
)

/**
 * 平台侧的下载与安装能力。
 *
 * Android 上真正下载 APK 并拉起系统安装器；桌面端没有这套东西，返回不支持。
 */
expect object PlatformUpdateDownloader {
    val supported: Boolean

    /**
     * 逐条尝试 sources，成功返回本地 APK 路径，全部失败返回 null。
     * [onProgress] 可能在后台线程回调，实现方负责切主线程。
     */
    suspend fun download(
        sources: List<UpdateSource>,
        onProgress: (UpdateDownloadState) -> Unit
    ): String?

    /** 拉起系统安装器；返回是否成功发起 */
    fun install(filePath: String): Boolean

    /** 没有「安装未知应用」权限时，跳到系统设置页 */
    fun openInstallPermissionSettings(): Boolean
}

/**
 * 应用内更新下载器（全局单例）。
 *
 * 为什么不用浏览器：把链接交给浏览器后，国内镜像限速时用户只能看到一个 0 KB/s 的下载页，
 * 既不知道在走哪条线路，也没法换。这里自己下，能看到百分比、速度和线路，
 * 一条线路 6 秒不动就换下一条，全部失败再给浏览器兜底。
 */
object UpdateDownloader {

    var state by mutableStateOf(UpdateDownloadState())
        private set

    /** 进度弹窗是否显示 */
    var visible by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** 上一次的线路列表：失败后「重试」直接复用，不用再回上一页点一遍 */
    private var lastSources: List<UpdateSource> = emptyList()

    val isSupported: Boolean
        get() = PlatformUpdateDownloader.supported

    /** 浏览器兜底地址（线路列表最后一条就是 GitHub 直连） */
    val fallbackUrl: String
        get() = lastSources.lastOrNull()?.url.orEmpty()

    fun start(sources: List<UpdateSource>) {
        if (!PlatformUpdateDownloader.supported) return
        val list = sources
            .filter { it.url.isNotBlank() }
            .distinctBy { it.url }
        if (list.isEmpty()) return

        lastSources = list
        job?.cancel()
        visible = true
        state = UpdateDownloadState(
            running = true,
            attemptTotal = list.size,
            sourceLabel = list.first().label
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        job = scope.launch {
            val failed = mutableListOf<String>()
            var index = 0

            for (source in list) {
                index++
                state = UpdateDownloadState(
                    running = true,
                    attempt = index,
                    attemptTotal = list.size,
                    sourceLabel = source.label
                )

                val path = try {
                    PlatformUpdateDownloader.download(listOf(source)) { p ->
                        state = state.copy(
                            running = true,
                            percent = p.percent,
                            transferred = p.transferred,
                            total = p.total,
                            speedBps = p.speedBps,
                            attempt = index,
                            attemptTotal = list.size,
                            sourceLabel = source.label,
                            error = null
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }

                if (!path.isNullOrBlank()) {
                    state = state.copy(
                        running = false,
                        finished = true,
                        percent = 1f,
                        speedBps = 0L
                    )
                    val ok = PlatformUpdateDownloader.install(path)
                    state = state.copy(
                        installed = ok,
                        error = if (ok) null else "安装包已下载，但系统没能拉起安装器（可能是权限被拦截）"
                    )
                    return@launch
                }

                failed += source.label
            }

            state = state.copy(
                running = false,
                finished = false,
                error = "已试过 ${failed.size} 条线路都没能下载成功，可以换个网络或改用浏览器下载"
            )
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        state = UpdateDownloadState()
        visible = false
    }

    /** 失败后原地重试：沿用上一次的线路列表 */
    fun retry() {
        val list = lastSources
        if (list.isEmpty()) return
        start(list)
    }

    fun dismiss() {
        job?.cancel()
        job = null
        visible = false
        state = UpdateDownloadState()
    }

    /**
     * 给本版本更新准备候选线路：镜像在前、直连兜底。
     * 顺序就是尝试顺序，前面的更快，后面的更稳。
     */
    fun sourcesFor(directUrl: String, mode: UpdateDownloadMode): List<UpdateSource> =
        when (mode) {
            UpdateDownloadMode.DIRECT -> {
                val url = UpdateChecker.normalizeGithubUrl(directUrl)
                listOf(
                    UpdateSource(
                        if (url.contains("gitee.com/")) "Gitee 直链" else "GitHub 直连",
                        url
                    )
                )
            }
            UpdateDownloadMode.AUTO -> UpdateChecker.mirroredSources(directUrl)
        }
}

/** 下载方式：自动挑最快的线路 / 只走 GitHub 直连 */
enum class UpdateDownloadMode { AUTO, DIRECT }
