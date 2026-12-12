package com.xingheyuzhuan.shiguangschedule.tool

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

enum class UpdatePlatform(val title: String) {
    GITEE("Gitee 镜像 (推荐)"),
    GITHUB("GitHub 官方"),

    /** 本定制版自己的仓库，只走 release 检查，不进入官方渠道弹窗 */
    MY_BUILD("本版本更新")
}

sealed class UpdateStatus {
    data class Found(
        val versionName: String,
        val changelog: String,
        val targetUrl: String,
        val isDirectDownload: Boolean
    ) : UpdateStatus()

    data class Latest(val currentVersion: String) : UpdateStatus()
    data class Error(val message: String) : UpdateStatus()
    data object NotSupported : UpdateStatus()
    data object Checking : UpdateStatus()
    data object Idle : UpdateStatus()
}

@Serializable
data class ApiReleaseResponse(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("body") val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("assets") val assets: List<ApiAsset> = emptyList()
)

@Serializable
data class ApiAsset(
    @SerialName("name") val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = ""
)

expect object PlatformUpdateStrategy {
    val isUpdateSupported: Boolean
    fun parseTargetUrl(response: ApiReleaseResponse): String?
    fun openUrl(url: String)
}

/**
 * 添加 @Single 注解，SharedModule 的 @ComponentScan 会自动发现并注册为单例
 */
@Single
class UpdateChecker(
    private val httpClient: HttpClient = defaultHttpClient
) {
    companion object {
        private const val GITHUB_REPO = "XingHeYuZhuan/shiguangschedule"
        private const val GITEE_REPO = "XingHeYuZhuan-gh/shiguangschedule"

        /**
         * 本定制版仓库（广海拾光）。
         * 只服务于「检查本版本更新」，与原作者仓库完全分开，
         * 避免把官方更新通道据为己有（原作者项目为 Apache-2.0，商标不在授权范围内）。
         */
        private const val MY_GITHUB_REPO = "mingweichen069-eng/gdou-shiguang-tools"

        /**
         * V52：国内下载加速前缀（按优先级排列）。
         *
         * GitHub 的 release 直链会 302 到 objects.githubusercontent.com，
         * 国内直连经常只有几十 KB/s 甚至超时，用户看到的就是"点下载后网页一直转圈"。
         * 这里在检查更新时并发探测，谁先通就用谁；**全部不通自动回退原始 GitHub 链接**，
         * 不让"加速"本身变成新的卡点。用户重试一次会重新探测，代理挂了也能自愈。
         */
        private val MY_DOWNLOAD_MIRRORS = listOf(
            "https://ghfast.top/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
            "https://gh.llkk.cc/"
        )

        /** 单次探测上限：四个镜像并发，最坏 2.5s 出结果，不拖慢检查更新 */
        private const val PROBE_TIMEOUT_MS = 2500L

        /** 检查更新接口本身的超时（GitHub API 国内偶发挂起） */
        private const val API_TIMEOUT_MS = 8000L

        /** 官方渠道弹窗里只展示这两个，不包含 MY_BUILD */
        val officialChannels: List<UpdatePlatform> =
            listOf(UpdatePlatform.GITEE, UpdatePlatform.GITHUB)

        val defaultHttpClient by lazy {
            HttpClient {
                install(ContentNegotiation) {
                    json(Json {
                        ignoreUnknownKeys = true
                        coerceInputValues = true
                    })
                }
            }
        }
    }

    suspend fun checkUpdate(
        platform: UpdatePlatform,
        currentVersionName: String
    ): UpdateStatus = withContext(Dispatchers.IO) {
        if (!PlatformUpdateStrategy.isUpdateSupported) {
            return@withContext UpdateStatus.NotSupported
        }

        // 本版本仓库还没发 release 时，404 是常态，不应该暗示"渠道坏了"
        val errorText = if (platform == UpdatePlatform.MY_BUILD) {
            "暂时取不到本版本更新信息，请直接打开仓库下载"
        } else {
            "远程数据异常，请更换仓库重试"
        }

        try {
            val apiUrl = when (platform) {
                UpdatePlatform.GITHUB -> "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
                UpdatePlatform.GITEE -> "https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest"
                UpdatePlatform.MY_BUILD -> "https://api.github.com/repos/$MY_GITHUB_REPO/releases/latest"
            }

            // V52：接口本身也可能是"连上了但一直不回"，加超时，避免检查按钮一直转圈
            val response = withTimeoutOrNull(API_TIMEOUT_MS) {
                httpClient.get(apiUrl).body<ApiReleaseResponse>()
            } ?: return@withContext UpdateStatus.Error(errorText)

            if (response.tagName.isBlank()) {
                return@withContext UpdateStatus.Error(errorText)
            }

            val latestVersion = response.tagName.removePrefix("v").removePrefix("V").trim()
            val currentVersion = currentVersionName.removePrefix("v").removePrefix("V").trim()

            if (!isNewerVersion(latestVersion, currentVersion)) {
                return@withContext UpdateStatus.Latest(currentVersionName)
            }

            val downloadUrl = PlatformUpdateStrategy.parseTargetUrl(response)

            val (targetUrl, isDirectDownload) = if (!downloadUrl.isNullOrEmpty()) {
                Pair(downloadUrl, true)
            } else if (response.tagName.isNotEmpty()) {
                val fallbackTagUrl = when (platform) {
                    UpdatePlatform.GITHUB -> "https://github.com/$GITHUB_REPO/releases/tag/${response.tagName}"
                    UpdatePlatform.GITEE -> "https://gitee.com/$GITEE_REPO/releases/tag/${response.tagName}"
                    UpdatePlatform.MY_BUILD -> "https://github.com/$MY_GITHUB_REPO/releases/tag/${response.tagName}"
                }
                Pair(fallbackTagUrl, false)
            } else {
                return@withContext UpdateStatus.Error(errorText)
            }

            // V52：本版本的安装包在 GitHub release 上，直链国内很慢；
            // 先探测一个可用的加速前缀，都不可用就原样返回（回退直连）。
            val resolvedUrl = if (isDirectDownload && platform == UpdatePlatform.MY_BUILD) {
                accelerateGithubDownload(targetUrl)
            } else {
                targetUrl
            }

            UpdateStatus.Found(
                versionName = response.tagName,
                changelog = response.body,
                targetUrl = resolvedUrl,
                isDirectDownload = isDirectDownload
            )

        } catch (_: Exception) {
            UpdateStatus.Error(errorText)
        }
    }

    /**
     * 比较版本号：判断 latest 是否大于 current
     */
    private fun isNewerVersion(latest: String, current: String): Boolean {
        val latestParts = latest.split('.', '-').mapNotNull { it.toIntOrNull() }
        val currentParts = current.split('.', '-').mapNotNull { it.toIntOrNull() }

        val maxLen = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    /**
     * 给 GitHub 下载直链套一层国内加速前缀。
     *
     * 四个镜像**并发**探测，各 2.5s 上限，按 [MY_DOWNLOAD_MIRRORS] 的顺序取第一个可用的；
     * 全部失败返回原始链接——宁可慢，也不能因为代理挂了而让用户完全下不了。
     */
    private suspend fun accelerateGithubDownload(url: String): String {
        if (!url.startsWith("https://github.com/") &&
            !url.startsWith("https://raw.githubusercontent.com/")
        ) return url

        val picked = coroutineScope {
            MY_DOWNLOAD_MIRRORS
                .map { mirror -> async { if (probeDownload(mirror + url)) mirror else null } }
                .awaitAll()
                .firstOrNull { it != null }
        }
        return if (picked != null) picked + url else url
    }

    /**
     * 探测一个下载地址是否真的能拿到数据。
     *
     * 先 HEAD；部分镜像对 HEAD 返回 403/405（但对 GET 正常），再用 Range 取 1 字节确认，
     * 不会真把 6MB 拉下来。任何异常都当作不可用。
     */
    private suspend fun probeDownload(url: String): Boolean = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
        try {
            val headCode = httpClient.head(url).status.value
            if (headCode in 200..399) return@withTimeoutOrNull true
            val rangeCode = httpClient.get(url) {
                header(HttpHeaders.Range, "bytes=0-0")
            }.status.value
            rangeCode in 200..399
        } catch (_: Exception) {
            false
        }
    } ?: false

    fun launchUpdate(targetUrl: String) {
        PlatformUpdateStrategy.openUrl(targetUrl)
    }
}