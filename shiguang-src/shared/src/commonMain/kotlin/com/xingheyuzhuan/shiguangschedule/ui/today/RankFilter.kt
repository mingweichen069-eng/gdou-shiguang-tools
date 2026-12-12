package com.xingheyuzhuan.shiguangschedule.ui.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * V54：教务「平均学分绩点排名查询」的筛选条件。
 *
 * 这几个值不是拿来本地算的 —— App 不算 GPA。它们会被原样带进教务排名页，
 * 由 gdou_rank.js 把页面上的单选/复选/下拉框调成这个样子，再点「查询」，
 * 这样 App 里看到的名次和教务评优时看到的是同一份数据。
 */
data class RankFilter(
    /** 统计范围：年级专业 / 班级 */
    val scope: String = "年级专业",
    /** 起始学年学期（教务下拉框的文字，默认「全部」） */
    val startTerm: String = "全部",
    /** 终止学年学期 */
    val endTerm: String = "全部",
    /** 课程范围，与教务一致但有且只有两种口径：只主修 / 全部课程（六个都勾） */
    val courseScopes: Set<String> = setOf("主修"),
    /** 成绩统计方式：正考 / 最大值 / 首次通过 */
    val statMode: String = "最大值"
) {
    /** 界面展示用的学期范围文本 */
    val termText: String
        get() = if (startTerm == endTerm) startTerm else "$startTerm ~ $endTerm"

    companion object {
        val SCOPE_OPTIONS = listOf("年级专业", "班级")
        /** 教务「平均学分绩点排名查询」只统计主修，页面本身不含第二专业成绩 */
        const val MAIN_COURSE = "主修"
        val STAT_OPTIONS = listOf("正考", "最大值", "首次通过")
    }
}

/**
 * 全局暂存：弹窗里点「查询排名」时写入，WebViewScreen 拼注入脚本时读取。
 * 用 object 是为了不把这一路参数层层往下传（跟 SyncSession 的做法一致）。
 */
object RankFilterStore {
    var current by mutableStateOf(RankFilter())
    /** 成绩里真实存在过的学期，排名导入时按这些学期抓，而不是教务下拉里的未来学期 */
    var importTerms by mutableStateOf<List<String>>(emptyList())
}
