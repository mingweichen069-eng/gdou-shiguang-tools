# 广海拾光工具箱（GDOU ShiGuang Tools）

> **为广东海洋大学学生打造的课表导入工具集**，围绕开源课程表应用 [拾光课程表（ShiGuangSchedule）](https://github.com/ShiGuangSchedule/shiguangschedule) 构建。
> 本项目**借用了拾光课程表的课表数据格式与导入模型**（Apache-2.0 许可证），在此向拾光课程表开源社区致谢。

## 项目说明

### 0. 现成的 APK 下载（release/）

**最新版：[广海拾光V45.apk](release/广海拾光V45.apk)**（约 6.0 MB，安卓 8.0+，arm64-v8a）

广海拾光定制版 V45：数据同步中心 + 全屏同步等待页 + GDOU 四 Tab（成绩 / 考试 / 公选学分 / 空教室）+
空教室区间缓存。源码见 [shiguang-src/](shiguang-src/)，改动记录见
[release/广海拾光V45-更新说明.md](release/广海拾光V45-更新说明.md)（V41~V44 说明在 `release/历史更新说明/`）。

> 签名与官方不同，需先卸载官方版再安装；覆盖安装本项目的旧版本可直接升级。

**[拾光课程表-广海增强版(arm64)-用户版.apk](release/拾光课程表-广海增强版(arm64)-用户版.apk)**（约 5.3 MB，安卓 8.0+）

基于拾光课程表官方 v2.1.0 制作：内置「广海·企业微信网关同步」适配器（支持阳江校区错峰作息）、
学校列表精简为仅广东海洋大学、应用名「广海拾光」。签名与官方不同，需先卸载官方版再安装。
想要纯官方版（含全部学校），请到 [拾光课程表官方发布页](https://github.com/ShiGuangSchedule/shiguangschedule/releases) 下载。

### 1. PC 课表导入工具（根目录）

把广东海洋大学教务课表转换为拾光课程表可直接导入的 JSON：

- **PDF 导入**：解析学校教务系统导出的课表 PDF（PyMuPDF 表格还原），自动处理周次、单双周、跨行等疑难格式
- **企业微信课表同步**：把企业微信里复制的选课记录 JSON（`xkmdcx` 接口，`sksj` 格式）粘贴进来，**纯本地脱敏解析**，不联网、不保存个人身份信息
- **格式体检**：19 项格式符合性检验（含扩展模式），自动发现 PDF 断行、字段缺失等问题
- **公选课计分**：按课程性质筛选公选/通识课，输出学分进度与绩点明细
- 极简网页界面 + 高级模式，双击 `启动.bat` 即用；缺 Python/依赖可一键安装

详见 [docs/PC工具详细说明.md](docs/PC工具详细说明.md) 与 [使用说明.md](使用说明.md)。

### 2. 广海增强版 APK 定制套件（gdou-adapter/）

不改一行官方代码，为拾光课程表官方 APK 注入「广东海洋大学 · 企业微信网关同步」学校适配器：

- `gdou_wecom.js`：学校适配器脚本，走学校 WebVPN 网关（wfw.gdou.edu.cn）读取选课记录接口，
  支持 `sksj` 多时段解析、片段级单双周、按学期导入、湛江主校区/阳江校区错峰作息选择
- `patch_apk.py`：手工编码 protobuf 更新学校索引、注入脚本、重打包并按 16KB 页对齐重新签名
- 制作方法与使用步骤见 [docs/广海增强版说明.md](docs/广海增强版说明.md)

### 3. 安卓同步 App 源码（android-app/）

独立的轻量安卓 App（Java + WebView）：企业微信扫码授权一次，会话存本机，之后复制链接即可自动取数并在本地解析为拾光课表 JSON 与公选课计分报告。已被「广海增强版」体验超越，保留作参考实现。

### 4. 学业概览 v2.0（成绩 / 考试 / 公选学分）

**[广海拾光(源码版,arm64)-三Tab学业概览v6.apk](release/广海拾光(源码版,arm64)-三Tab学业概览v6.apk)**（约 4.8 MB，可覆盖安装）

把应用内「学业概览」页拆成三个标签页：`gdou-adapter/gdou_overview.js` v2.0 抓取选课记录、
成绩与考试数据，在 WebView 内渲染三 Tab 查看器，同时经 `saveAcademicReport` 桥写入原生页。

- 成绩：已获得学分 / 平均绩点 / 所修学分 + 成绩明细
- 考试：考试安排状态与课程 / 时间 / 地点 / 座位
- 公选学分：进度条（已确认 / 方案要求 / 还差）+ 公选模块明细；培养方案规则见
  [培养方案差异化方案.md](docs/培养方案差异化方案.md)

完整改动与构建方式见 [docs/学业概览v2.0更新说明.md](docs/学业概览v2.0更新说明.md)。

### 5. 广海拾光定制源码（shiguang-src/）

基于拾光课程表官方源码（Kotlin Multiplatform + Compose Multiplatform）的广东海洋大学定制工程，
当前版本 **V45**，产物即上面的 `release/广海拾光V45.apk`。

主要定制点：

- **数据同步中心**：账号密码只在教务网页里输入一次，登录态保留；课程 / 成绩 / 考试 / 空教室按需勾选同步
- **全屏同步等待页**：导入时遮住教务网页的接口请求与页面跳转，任务清单与进度随所选模块自动变化，配色跟随主题
- **GDOU 四 Tab**：成绩 / 考试 / 公选学分 / 空教室，胶囊式 Tab、空态统一为「数据为空，请点击右上角导入」
- **空教室区间缓存**：一次导入所选日期前后 7 天，最多保留两段、重叠顺延、超限弹窗
- **学校适配脚本**：`shared/assets/offline_repo/schools/resources/GDOU/` 下的 `gdou_wecom.js`、
  `gdou_emptyroom.js`（动态读取教务节次、日期反查、批量并发）

构建（Windows，JDK 21）：

```bash
cd shiguang-src
./gradlew :shared:packSchoolsZip :androidApp:assembleRelease
# 产物：androidApp/build/outputs/apk/release/shiguangschedule-v2.1.0-arm64-v8a-release.apk
```

`local.properties`（SDK 路径）、`build/`、签名文件均未入库，需本地自行配置。

## 致谢与借用声明

本项目借用并依赖以下开源成果：

- **[拾光课程表 ShiGuangSchedule](https://github.com/ShiGuangSchedule/shiguangschedule)**（Apache-2.0）
  本工具的课表 JSON 格式、字段模型（`CourseTableImportModel`）、作息与周次约定均以其源码为准；
  「广海增强版 APK」基于其官方发行包制作，仅注入学校适配器，未修改任何官方代码。
- **拾光课程表社区学校适配器**（随官方离线仓库分发，Apache-2.0）：
  - GDOU_01「广东海洋大学教务」作者 **Mccurtain**
  - GDOUYJ「阳江校区教务」作者 **Yihe-ng**

  `gdou_wecom.js` 的解析思路、作息时间表与桥接用法参考自上述官方适配器。
- **[gdou-jwxt](https://github.com/farshore07/gdou-jwxt)**（GPL-3.0）：仅参考其公开的教务接口字段事实，未复制任何代码。

## 许可证

本项目以 [Apache-2.0](LICENSE) 发布。本项目与广东海洋大学、拾光课程表官方均无隶属关系；
「广海增强版 APK」仅供个人学习研究使用，请遵守拾光课程表的许可证条款。

## 安全与隐私

- 所有解析均在本地完成，不上传课表数据
- 解析时主动丢弃学号、姓名、证件号等学生身份字段（白名单机制）
- 请勿将含个人数据的 `输出/` 目录提交到任何公开仓库
