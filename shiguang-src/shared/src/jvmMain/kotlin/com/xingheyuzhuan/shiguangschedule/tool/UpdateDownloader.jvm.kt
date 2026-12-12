package com.xingheyuzhuan.shiguangschedule.tool

/**
 * 桌面端没有「下载 APK 再拉起系统安装器」这套东西，
 * 更新按钮仍然退回浏览器打开：supported = false 时上层不会显示应用内下载入口。
 */
actual object PlatformUpdateDownloader {
    actual val supported: Boolean = false

    actual suspend fun download(
        sources: List<UpdateSource>,
        onProgress: (UpdateDownloadState) -> Unit
    ): String? = null

    actual fun install(filePath: String): Boolean = false

    actual fun openInstallPermissionSettings(): Boolean = false
}
