package com.xingheyuzhuan.shiguangschedule.tool

/**
 * iOS 端暂未集成 PDF 解析，返回 null；调用方回退到粘贴文本方式。
 */
actual fun extractPdfText(bytes: ByteArray): String? = null
