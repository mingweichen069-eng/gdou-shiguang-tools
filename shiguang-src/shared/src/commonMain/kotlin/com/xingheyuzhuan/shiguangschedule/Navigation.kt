package com.xingheyuzhuan.shiguangschedule

import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.NavMetadataKey
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

/**
 * 导航元数据 Key 定义
 */
object ShiguangNavMetadata {
    object IsMainScreenKey : NavMetadataKey<Boolean>
}

/**
 * 应用所有目的地（页面）的定义
 */
@Serializable
sealed interface Destination : NavKey {

    /** 标记一级主界面的子接口 */
    sealed interface MainDestination : Destination

    // --- 平台专属页面标记接口 ---
    sealed interface AndroidDestination : Destination
    sealed interface IosDestination : Destination
    sealed interface DesktopDestination : Destination

    // --- 一级导航页面（底栏对应页面） ---
    @Serializable data object CourseSchedule : MainDestination
    @Serializable data object Settings : MainDestination
    @Serializable data object TodaySchedule : MainDestination

    /** 日程：重要事项 / 近期任务 / 当天课程（原「我的」槽位） */
    @Serializable data object Agenda : MainDestination

    // --- 二级功能页面 ---
    @Serializable data object TimeScheduleManagement : Destination
    @Serializable data object ManageCourseTables : Destination
    @Serializable data object SchoolSelectionListScreen : Destination
    @Serializable data object CourseTableConversion : Destination
    @Serializable data object MoreOptions : Destination
    @Serializable data object OpenSourceLicenses : Destination
    @Serializable data object UpdateRepo : Destination
    @Serializable data object QuickActions : Destination
    @Serializable data object TweakSchedule : Destination
    @Serializable data object QuickDelete : Destination
    @Serializable data object ContributionList : Destination
    @Serializable data object CourseManagementList : Destination
    @Serializable data object StyleSettings : Destination
    @Serializable data object ThemeSettings : Destination
    @Serializable data object BackupAndRestore : Destination
    @Serializable data object LanguageSettings : Destination
    @Serializable data object WidgetStyleSettings : Destination
    @Serializable data object HolidayManagement : Destination

    /** 数据同步中心：统一的导入 / 授权入口 */
    @Serializable data object SyncCenter : Destination

    // --- 动态传参页面 ---
    @Serializable
    data class AdapterSelection(
        val schoolId: String,
        val schoolName: String,
        val categoryNumber: Int,
        val resourceFolder: String
    ) : Destination

    @Serializable
    data class WebView(
        val initialUrl: String? = "about:blank",
        val assetJsPath: String? = null,
        /** 是否显示底部「执行导入」栏；纯网页浏览入口传 false */
        val showImportBar: Boolean = true,
        /** 空教室查询的选定日期（yyyy-MM-dd）；适配器据此换算周次/星期，null 表示用当天 */
        val queryDate: String? = null,
        /** 空教室缓存策略：auto / keepAll / drop:yyyy-MM-dd */
        val cachePolicy: String? = null,
        /** 全量导入时是否顺带导入当天区间空教室 */
        val combineEmptyRoom: Boolean = false,
        /** 今天是否已有空教室缓存（用于一体化导入前询问） */
        val emptyRoomTodayExists: Boolean = false,
        /** 数据同步中心驱动的自动同步：自动登录、读条、课程 + 空教室两段导入 */
        val syncMode: Boolean = false
    ) : Destination

    @Serializable
    data class AddEditCourse(
        val courseId: String? = null
    ) : Destination

    @Serializable
    data class CourseManagementDetail(
        val courseName: String
    ) : Destination

    @Serializable
    data class SingleScheduleEdit(
        val tableId: String? = null,
        val isPublic: Boolean = false,
        val copyFromId: String? = null
    ) : Destination

    @Serializable
    data class ComboScheduleEdit(
        val comboId: String? = null,
        val copyFromId: String? = null
    ) : Destination

    // Android 平台专属页面
    @Serializable data object AndroidNotificationSettings : AndroidDestination

    // Ios 平台专属页面
    @Serializable data object IosNotificationSettings : IosDestination

    // Desktop 平台专属页面
    @Serializable data object DesktopNotificationSettings : DesktopDestination
}

val Destination.isMainScreen: Boolean
    get() = this is Destination.MainDestination

/**
 * 配置并生成包含所有 Destination 派生类的 SerializersModule
 */
val navSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        // 一级主界面
        subclass(Destination.CourseSchedule::class)
        subclass(Destination.Settings::class)
        subclass(Destination.TodaySchedule::class)
        subclass(Destination.Agenda::class)

        // 普通功能页面
        subclass(Destination.TimeScheduleManagement::class)
        subclass(Destination.ManageCourseTables::class)
        subclass(Destination.SchoolSelectionListScreen::class)
        subclass(Destination.CourseTableConversion::class)
        subclass(Destination.MoreOptions::class)
        subclass(Destination.OpenSourceLicenses::class)
        subclass(Destination.UpdateRepo::class)
        subclass(Destination.QuickActions::class)
        subclass(Destination.TweakSchedule::class)
        subclass(Destination.QuickDelete::class)
        subclass(Destination.ContributionList::class)
        subclass(Destination.CourseManagementList::class)
        subclass(Destination.StyleSettings::class)
        subclass(Destination.ThemeSettings::class)
        subclass(Destination.BackupAndRestore::class)
        subclass(Destination.LanguageSettings::class)
        subclass(Destination.WidgetStyleSettings::class)
        subclass(Destination.HolidayManagement::class)
        subclass(Destination.SyncCenter::class)

        // 带参数据类
        subclass(Destination.AdapterSelection::class)
        subclass(Destination.WebView::class)
        subclass(Destination.AddEditCourse::class)
        subclass(Destination.CourseManagementDetail::class)
        subclass(Destination.SingleScheduleEdit::class)
        subclass(Destination.ComboScheduleEdit::class)

        // Android 平台专属页面
        subclass(Destination.AndroidNotificationSettings::class)

        // Ios 平台专属页面
        subclass(Destination.IosNotificationSettings::class)

        // Desktop 平台专属页面
        subclass(Destination.DesktopNotificationSettings::class)
    }
}

/**
 * 使用官方 DSL 构建器创建 SavedStateConfiguration
 */
val navSavedStateConfig = SavedStateConfiguration {
    serializersModule = navSerializersModule
}