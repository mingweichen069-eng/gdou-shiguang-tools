package com.xingheyuzhuan.shiguangschedule.tool

/**
 * Android 端 PDF 文本提取。
 *
 * 注意：系统 [android.graphics.pdf.PdfRenderer] 只能把页面渲染为位图，不提供文本层抽取，
 * 因此暂未在此端接入文本解析库，先返回 null；调用方回退到手动粘贴培养方案文本。
 * TODO: 后续接入 PdfBox-Android 等库后在此实现逐页文本抽取。
 */
actual fun extractPdfText(bytes: ByteArray): String? = null
