package com.xingheyuzhuan.shiguangschedule.ui.settings.additional

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xingheyuzhuan.shiguangschedule.tool.PlatformUpdateStrategy
import com.xingheyuzhuan.shiguangschedule.tool.PlatformUpdateDownloader
import com.xingheyuzhuan.shiguangschedule.tool.UpdateDownloadMode
import com.xingheyuzhuan.shiguangschedule.tool.UpdateDownloader

/** 字节数转成人看的单位（commonMain 里没有 String.format，手写） */
private fun humanSize(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val kb = bytes / 1024.0
    return when {
        kb >= 1024.0 -> {
            val mb = kb / 1024.0
            val tenths = (mb * 10).toInt()
            "${tenths / 10}.${tenths % 10} MB"
        }
        kb >= 1.0 -> "${kb.toInt()} KB"
        else -> "$bytes B"
    }
}

private fun humanSpeed(bps: Long): String {
    if (bps <= 0L) return "—"
    val kb = bps / 1024.0
    return if (kb >= 1024.0) {
        val mb = kb / 1024.0
        val tenths = (mb * 10).toInt()
        "${tenths / 10}.${tenths % 10} MB/s"
    } else {
        "${kb.toInt()} KB/s"
    }
}

/**
 * 下载方式选择弹窗：和官方更新那个「选择更新渠道」一个位置、一个形态，
 * 只不过这里选的是「走加速线路还是走直连」。
 */
@Composable
fun DownloadChannelDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (UpdateDownloadMode) -> Unit
) {
    if (!show) return

    var mode by remember { mutableStateOf(UpdateDownloadMode.AUTO) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择下载方式") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                ChannelRow(
                    title = "国内线路（推荐）",
                    subtitle = "先走 Gitee 镜像直链，失败自动换公益加速线路，最后回退 GitHub 直连",
                    selected = mode == UpdateDownloadMode.AUTO,
                    onClick = { mode = UpdateDownloadMode.AUTO }
                )
                ChannelRow(
                    title = "GitHub 直连",
                    subtitle = "不经过任何代理，网络通畅时最快；被墙时可能一直是 0 KB/s",
                    selected = mode == UpdateDownloadMode.DIRECT,
                    onClick = { mode = UpdateDownloadMode.DIRECT }
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(mode) }) { Text("开始下载") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun ChannelRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        headlineContent = { Text(title) },
        supportingContent = {
            Text(
                subtitle,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 15.sp
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            RadioButton(selected = selected, onClick = onClick)
        }
    )
}

/**
 * 应用内下载进度弹窗，挂在根布局上，所以切到别的页面也会继续下载。
 */
@Composable
fun UpdateDownloadHost() {
    if (!UpdateDownloader.visible) return

    val st = UpdateDownloader.state
    val cs = MaterialTheme.colorScheme
    // 拿不到总长度时不要一直显示 0%，改成「已下载 1.8 MB」这种更诚实的形式
    val percentText = if (st.total > 0L) {
        "${(st.percent * 100f).toInt().coerceIn(0, 100)}%"
    } else {
        if (st.transferred > 0L) humanSize(st.transferred) else "0 KB"
    }

    AlertDialog(
        onDismissRequest = { if (!st.running) UpdateDownloader.dismiss() },
        title = {
            Text(
                when {
                    st.running -> "正在下载新版本"
                    st.finished && st.installed -> "下载完成"
                    st.finished -> "安装包已就绪"
                    else -> "下载未完成"
                }
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (st.running) {
                    if (st.total > 0L) {
                        LinearProgressIndicator(
                            progress = { st.percent },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            percentText,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            humanSpeed(st.speedBps),
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (st.total > 0L) {
                                "${humanSize(st.transferred)} / ${humanSize(st.total)}"
                            } else {
                                humanSize(st.transferred)
                            },
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (st.attemptTotal > 1) {
                            "线路 ${st.attempt}/${st.attemptTotal} · ${st.sourceLabel.ifBlank { "—" }}"
                        } else {
                            "线路：${st.sourceLabel.ifBlank { "—" }}"
                        },
                        fontSize = 11.sp,
                        color = cs.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "下载中可以切到别的页面，进度不会中断。",
                        fontSize = 10.sp,
                        color = cs.outline,
                        lineHeight = 14.sp
                    )
                } else if (st.finished && st.installed) {
                    Text(
                        "安装器已经打开，按系统提示完成覆盖安装即可。",
                        fontSize = 13.sp,
                        color = cs.onSurface,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "如果没看到安装界面，可能被系统的「安装未知应用」限制拦住了。",
                        fontSize = 11.sp,
                        color = cs.outline,
                        lineHeight = 15.sp
                    )
                } else if (st.finished) {
                    Text(
                        st.error ?: "安装包已下载完成，但系统没有拉起安装器。",
                        fontSize = 12.sp,
                        color = cs.error,
                        lineHeight = 17.sp
                    )
                } else {
                    Text(
                        st.error ?: "没有可用的下载线路。",
                        fontSize = 12.sp,
                        color = cs.error,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "可以点「重试」再走一遍，或者改用浏览器下载。",
                        fontSize = 11.sp,
                        color = cs.outline,
                        lineHeight = 15.sp
                    )
                }
            }
        },
        confirmButton = {
            when {
                st.running -> TextButton(onClick = { UpdateDownloader.cancel() }) { Text("取消下载") }
                st.finished && st.installed -> TextButton(onClick = { UpdateDownloader.dismiss() }) { Text("关闭") }
                st.finished -> TextButton(onClick = {
                    PlatformUpdateDownloader.openInstallPermissionSettings()
                }) { Text("去授权安装") }
                else -> TextButton(onClick = { UpdateDownloader.retry() }) { Text("重试") }
            }
        },
        dismissButton = {
            if (!st.running && UpdateDownloader.fallbackUrl.isNotBlank()) {
                TextButton(onClick = {
                    PlatformUpdateStrategy.openUrl(UpdateDownloader.fallbackUrl)
                    UpdateDownloader.dismiss()
                }) { Text("浏览器下载") }
            }
        }
    )
}
