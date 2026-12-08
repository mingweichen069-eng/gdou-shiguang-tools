package com.xingheyuzhuan.shiguangschedule.tool

/**
 * 从 PDF 二进制内容提取纯文本。
 * 各平台按需实现；不支持的平台返回 null，由调用方回退到粘贴文本。
 *
 * @param bytes PDF 文件字节
 * @return 提取出的文本；无法提取或解析为空时返回 null
 */
expect fun extractPdfText(bytes: ByteArray): String?
