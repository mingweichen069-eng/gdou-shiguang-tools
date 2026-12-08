package com.xingheyuzhuan.shiguangschedule.tool

/**
 * 桌面端暂未集成 PDF 解析库，返回 null；调用方回退到粘贴文本方式。
 */
actual fun extractPdfText(bytes: ByteArray): String? = null
