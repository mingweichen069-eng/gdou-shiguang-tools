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

    /**
     * 已是最新。[downloadUrl] 只在「本版本更新」渠道下给出：
     * 用来支持重新下载当前版本的安装包（重装、换机、或者只是想验证下载通道）。
     */
    data class Latest(
        val currentVersion: String,
        val downloadUrl: String? = null
    ) : UpdateStatus()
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
         * 本定制版的 Gitee 镜像仓库（同一份源码、同一个 tag、同一个安装包文件名）。
         *
         * 为什么要它：GitHub release 直链在国内经常是 0 KB/s，公益加速前缀也不保证速度（只看通不通）。
         * Gitee 是国内直连，实测 6.3 MB 的包十几秒下完，所以让「检查更新」先问 Gitee，
         * 下载也把 Gitee 直链排第一条；Gitee 挂了再自动退回 GitHub 加速线路。
         */
        private const val MY_GITEE_REPO = "chen-mingwei069/gdou-shiguang-tools"

        /**
         * 国内下载加速前缀（按优先级排列）。
         *
         * GitHub 的 release 直链会 302 到 objects.githubusercontent.com，
         * 国内直连经常只有几十 KB/s 甚至超时。应用内下载会按这个顺序逐条尝试，
         * 一条 6 秒没有进展就换下一条，全部失败再回退 GitHub 直链。
         * 公益镜像随时可能限速或停服，所以列表宁多一点，不做单点依赖。
         */
        private val MY_DOWNLOAD_MIRRORS = listOf(
            "https://ghfast.top/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
            "https://gh.llkk.cc/",
            "https://ghp.ci/",
            "https://hub.gitmirror.com/",
            "https://ghproxy.cc/",
            "https://gh.xxooo.cf/"
        )

        /** 单次探测上限：四个镜像并发，最坏 2.5s 出结果，不拖慢检查更新 */
        private const val PROBE_TIMEOUT_MS = 2500L

        /** 检查更新接口本身的超时（GitHub API 国内偶发挂起） */
        private const val API_TIMEOUT_MS = 8000L

        /** 官方渠道弹窗里只展示这两个，不包含 MY_BUILD */
        val officialChannels: List<UpdatePlatform> =
            listOf(UpdatePlatform.GITEE, UpdatePlatform.GITHUB)

        /**
         * 把「已经套过加速前缀」的地址还原成 GitHub 直链。
         *
         * checkUpdate 给浏览器兜底时会把 ghfast.top/https://github.com/... 这种地址直接交出来，
         * 但应用内下载需要拿原始直链自己组合线路，否则会把镜像当直连、只试一条就结束。
         */
        fun normalizeGithubUrl(url: String): String {
            val marker = "https://github.com/"
            val idx = url.indexOf(marker)
            return if (idx > 0) url.substring(idx) else url
        }

        /**
         * 给一个下载直链准备候选线路：**Gitee 直链在前**，然后是公益加速镜像，GitHub 直连兜底。
         *
         * 两个仓库发的是同一份 release（同 tag、同文件名），所以能互相推导出对方地址：
         * 拿到 GitHub 直链时顺手补一条 Gitee 直链，拿到 Gitee 直链时也补上 GitHub 那几条，
         * 哪边通都行。应用内下载按返回顺序逐条尝试，所以这里不要打乱顺序。
         */
        fun mirroredSources(url: String): List<UpdateSource> {
            val direct = normalizeGithubUrl(url)

            // 已经是 Gitee 直链：Gitee 优先，GitHub 那几条只当后路
            if (direct.contains("gitee.com/")) {
                val gitee = UpdateSource("Gitee 直链", direct)
                val github = githubFromGitee(direct) ?: return listOf(gitee)
                return listOf(gitee) + githubLines(github)
            }

            if (!direct.startsWith("https://github.com/") &&
                !direct.startsWith("https://raw.githubusercontent.com/")
            ) {
                return listOf(UpdateSource("直连", direct))
            }

            val gitee = giteeFromGithub(direct)?.let { UpdateSource("Gitee 直链", it) }
            return listOfNotNull(gitee) + githubLines(direct)
        }

        /** GitHub 直链 → 加速镜像 + 直连 */
        private fun githubLines(githubUrl: String): List<UpdateSource> {
            val mirrors = MY_DOWNLOAD_MIRRORS.map { prefix ->
                UpdateSource(
                    label = prefix.removePrefix("https://").removeSuffix("/"),
                    url = prefix + githubUrl
                )
            }
            return mirrors + UpdateSource("GitHub 直连", githubUrl)
        }

        /** 把 .../releases/download/{tag}/{file} 拆成 tag 与文件名 */
        private fun releasePath(url: String): Pair<String, String>? {
            val seg = url.substringAfter("/releases/download/", "")
            if (seg.isBlank()) return null
            val parts = seg.split('/')
            if (parts.size < 2) return null
            val tag = parts[0]
            val file = parts.drop(1).joinToString("/")
            if (tag.isBlank() || file.isBlank()) return null
            return tag to file
        }

        /** GitHub 上的本版本安装包 → Gitee 镜像上的同名资产；名字或 tag 对不上就不猜 */
        fun giteeFromGithub(githubUrl: String): String? {
            val (tag, file) = releasePath(githubUrl) ?: return null
            if (!file.lowercase().endsWith(".apk")) return null
            return "https://gitee.com/$MY_GITEE_REPO/releases/download/$tag/$file"
        }

        /** Gitee 上的安装包 → GitHub 同名资产 */
        fun githubFromGitee(giteeUrl: String): String? {
            val (tag, file) = releasePath(giteeUrl) ?: return null
            if (!file.lowercase().endsWith(".apk")) return null
            return "https://github.com/$MY_GITHUB_REPO/releases/download/$tag/$file"
        }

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
            // 本版本：先问 Gitee（国内直连，通常一秒内响应），拿不到再问 GitHub。
            // 两个仓库发的是同一份 release，Gitee 只是镜像，任一条能通就能正常更新。
            val apiUrls = when (platform) {
                UpdatePlatform.GITHUB -> listOf("https://api.github.com/repos/$GITHUB_REPO/releases/latest")
                UpdatePlatform.GITEE -> listOf("https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest")
                UpdatePlatform.MY_BUILD -> listOf(
                    "https://gitee.com/api/v5/repos/$MY_GITEE_REPO/releases/latest",
                    "https://api.github.com/repos/$MY_GITHUB_REPO/releases/latest"
                )
            }

            // V52：接口本身也可能是"连上了但一直不回"，加超时，避免检查按钮一直转圈。
            // 两条仓库地址并发问，最坏也只等一个超时周期，不会串行叠加成十几秒。
            val candidates = coroutineScope {
                apiUrls.map { apiUrl ->
                    async {
                        withTimeoutOrNull(API_TIMEOUT_MS) {
                            httpClient.get(apiUrl).body<ApiReleaseResponse>()
                        }
                    }
                }.awaitAll()
            }.filter { it != null && it.tagName.isNotBlank() }.map { it!! }

            if (candidates.isEmpty()) {
                return@withContext UpdateStatus.Error(errorText)
            }

            // Gitee 镜像可能比 GitHub 晚一两天：两边都答上来时取版本号更高的那份，
            // 否则镜像滞后会让已经落后一个版本的用户以为「已是最新」。
            val response = candidates.reduce { a, b ->
                if (isNewerVersion(plainVersion(b.tagName), plainVersion(a.tagName))) b else a
            }

            val latestVersion = plainVersion(response.tagName)
            val currentVersion = plainVersion(currentVersionName)

            if (!isNewerVersion(latestVersion, currentVersion)) {
                // 已是最新。本版本渠道顺手把当前版本安装包的直链带出去，
                // 用户想重装或换机时可以直接在应用内再下一次，不用去找浏览器。
                val reinstallUrl = if (platform == UpdatePlatform.MY_BUILD) {
                    PlatformUpdateStrategy.parseTargetUrl(response)
                } else {
                    null
                }
                return@withContext UpdateStatus.Latest(currentVersionName, reinstallUrl)
            }

            val downloadUrl = PlatformUpdateStrategy.parseTargetUrl(response)

            val (targetUrl, isDirectDownload) = if (!downloadUrl.isNullOrEmpty()) {
                Pair(downloadUrl, true)
            } else if (response.tagName.isNotEmpty()) {
                val fallbackTagUrl = when (platform) {
                    UpdatePlatform.GITHUB -> "https://github.com/$GITHUB_REPO/releases/tag/${response.tagName}"
                    UpdatePlatform.GITEE -> "https://gitee.com/$GITEE_REPO/releases/tag/${response.tagName}"
                    // 本版本没有可直链的 APK 时给 Gitee 的发布页（国内能打开）
                    UpdatePlatform.MY_BUILD -> "https://gitee.com/$MY_GITEE_REPO/releases/tag/${response.tagName}"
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

    /** 去掉 tag 前面的 v/V，只留纯版本号 */
    private fun plainVersion(tag: String): String =
        tag.removePrefix("v").removePrefix("V").trim()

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