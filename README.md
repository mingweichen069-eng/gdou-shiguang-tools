# 广海拾光（GDOU ShiGuang）

> 广东海洋大学定制版 [拾光课程表](https://github.com/ShiGuangSchedule/shiguangschedule)（Kotlin Multiplatform + Compose Multiplatform）。
> 在官方源码基础上加装广海教务适配与同步中心，**非原作者发布**。

## 下载

**[广海拾光 V52（arm64-v8a，Android 8.0+）](release/广海拾光V52-arm64-v8a.apk)** · 6,310,826 字节 · 版本 2.1.5

```
SHA-256  461331e573835f5af32db3ed9ada86bc2542ac0cd1529c348d0264e6c3adc03a
MD5      5809cd089ac87faab9e73b3f0adb7fa8
```

- 从官方拾光课程表迁移：签名不同，**必须先卸载官方版**。
- 覆盖本项目旧版本：直接升级，课表数据保留。
- 历史版本安装包见 [Releases](../../releases) 页面。
- 详细说明见 [release/说明.md](release/说明.md)，改动记录见 [release/广海拾光V52-更新说明.md](release/广海拾光V52-更新说明.md)。

## 这个版本做了什么

| 版本 | 主要内容 |
| --- | --- |
| V52 | 更新下载走国内加速：四个公益镜像并发探测（2.5s 上限）取第一个可用的，全不通回退 GitHub 原链；检查更新接口加 8 秒超时；版本号 2.1.5 |
| V51 | 成绩统计口径重做：获得学分只算已通过（35.3→32.3）、GPA 用口径 B（剔除缺考/不及格/辅修，2.54→2.39）、平均成绩改百分制学分加权（75.4→73.9）、单门绩点严格查表、概览卡标注口径；版本号 2.1.4 |
| V50 | GPA 改正为学分加权（Σ绩点×学分 / Σ学分）；课表空态页指向数据中心；适配器更名「导入各学期课表」并只导课表；版本号 2.1.3 |
| V49 | 同步中心：「一键同步全部数据」改名「开始同步选中数据」；同步内容改为弹窗选择；新增检查版本更新按钮；版本号 2.1.2 |
| V48 | 关于页拆开「本版本更新」与「官方原软件更新」两个通道；版本号 2.1.1 |
| V47 | 连接状态改读 WebView 真实 Cookie；「清除登录状态」真正生效；恢复 V45 顶栏布局 |
| V46 | 识别网关错误页（`gateway_error`）不再静默失败；UA 改普通浏览器；报错恢复卡片 + netcheck 备用入口 |
| V45 | 课表页右上恢复刷新入口进同步中心；GDOU 四 Tab 空态统一；空教室空态精简 |
| V44 | 默认显示周末课程、动态取色默认关闭；四 Tab 改胶囊 |
| V43 | 全屏同步等待页，遮住接口请求与页面跳转 |

完整说明见 [release/广海拾光V52-更新说明.md](release/广海拾光V52-更新说明.md)，
V46~V51 见 `release/历史更新说明/`。

## 仓库结构

```
shiguang-src/     定制版完整源码（可直接构建 APK）
gdou-adapter/     广海适配脚本与 APK 注入工具（官方包定制套件）
android-app/      早期独立同步 App 源码（Java + WebView，保留作参考实现）
docs/             适配器说明、培养方案规则、学业概览说明
release/          当前版本安装包与更新说明
```

早期的 PC 课表导入工具（PDF 解析 / 企业微信文本转 JSON）**已下架**——相关能力已由 App 内
同步中心取代。需要旧版请从 git 历史中检出。

## 源码与构建

`shiguang-src/` 即当前 V52 源码，主要定制点：

- **数据同步中心**：账号密码只在教务网页输入一次，登录态经 Cookie 保留；课程 / 成绩 / 考试 / 空教室按需勾选同步
- **全屏同步等待页**：导入时遮住网页接口与跳转，任务清单随所选模块变化，配色跟随主题
- **GDOU 四 Tab**：成绩 / 考试 / 公选学分 / 空教室，胶囊式 Tab，空态统一为「数据为空，请点击右上角导入」
- **空教室区间缓存**：一次导入所选日期前后 7 天，最多保留两段、重叠顺延、超限弹窗
- **会话与错误处理**：读真实 Cookie 判连接状态；网关错误页识别；重试 / 备用入口 / 清除登录状态三级恢复
- **学校适配脚本**：`shared/assets/offline_repo/schools/resources/GDOU/` 下的 `gdou_wecom.js`、`gdou_emptyroom.js`

构建（Windows，JDK 21）：

```bash
cd shiguang-src
./gradlew :shared:packSchoolsZip :androidApp:assembleRelease
# 产物：androidApp/build/outputs/apk/release/shiguangschedule-v2.1.5-arm64-v8a-release.apk
```

`local.properties`（SDK 路径）、`build/`、签名文件均未入库，需本地自行配置。

## 更新通道说明

应用内「更多」页有两个更新入口，二者互不影响：

- **检查本版本更新** → 查本仓库的 Release（要装本项目的新版走这个）
- **官方原软件更新** → 仍查原作者 Gitee / GitHub 渠道（保留不动）

之所以没有把官方入口改成自己的：原项目为 Apache-2.0，允许修改与再分发，但 §4(c) 要求保留
版权与归属声明，§6 明确不授权商标。**官方通道原样保留、只新增本项目自己的入口**，
是 fork 分发场景下最规范的做法。相关声明见 [NOTICE](NOTICE)。

## 致谢与借用声明

- **[拾光课程表 ShiGuangSchedule](https://github.com/ShiGuangSchedule/shiguangschedule)**（Apache-2.0）
  课表 JSON 格式、字段模型（`CourseTableImportModel`）、作息与周次约定均以其源码为准；
  `shiguang-src/` 为其派生作品，`gdou-adapter/` 基于其官方发行包制作。
- **拾光课程表社区学校适配器**（随官方离线仓库分发，Apache-2.0）：
  - GDOU_01「广东海洋大学教务」作者 **Mccurtain**
  - GDOUYJ「阳江校区教务」作者 **Yihe-ng**

  `gdou_wecom.js` 的解析思路、作息时间表与桥接用法参考自上述官方适配器。
- **[gdou-jwxt](https://github.com/farshore07/gdou-jwxt)**（GPL-3.0）：仅参考其公开的教务接口字段事实，未复制任何代码。

## 许可证

本项目以 [Apache-2.0](LICENSE) 发布。本项目与广东海洋大学、拾光课程表官方均**无隶属关系**，
不代表学校或原作者；仅供个人学习研究使用，请遵守原项目许可证条款。

## 安全与隐私

- 教务登录态以 Cookie 形式保存在本机 WebView 内，不上传第三方服务器
- 课表、成绩、考试等数据仅存于本地数据库
- 本仓库不含任何学生个人数据；`release/` 下的安装包为通用包，不含账号信息
