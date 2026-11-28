# PDF 大学课表 → 拾光课程表 JSON 导入工具

把学校教务系统导出的 PDF 课表（矩阵式：横向星期 / 纵向节次）转换成
[ShiGuangSchedule](https://github.com/ShiGuangSchedule/shiguangschedule)
**可以直接导入的单课表 JSON**。轻量、离线、无付费 API。

---

## 1. 格式依据（不是自己设计的）

以仓库 `main` 分支真实源码为准：

| 文件 | 作用 |
|---|---|
| `shared/.../data/model/CourseImportExport.kt` | `CourseTableImportModel` / `ImportCourseJsonModel` / `TimeSlotJsonModel` / `CourseConfigJsonModel` |
| `shared/.../data/repository/CourseConversionRepository.kt` | `importCourseTableFromJson()` + `validateTimeSlotsOrThrow()` 校验规则 |
| `shared/.../ui/settings/conversion/CourseTableConversionViewModel.kt` | `handleFileImport()`：`json.decodeFromString<CourseTableImportModel>(...)` |

因此导入文件顶层是：

```json
{
  "courses": [],
  "timeSlots": [],
  "config": {},
  "comboSchedule": null
}
```

课程字段严格是 `ImportCourseJsonModel` 的 13 个字段：
`name, teacher, position, day, startSection, endSection, weeks, isCustomTime,
customStartTime, customEndTime, color, remark, credit`。

**和示例文件的差异（都是源码层面的正确选择）：**

* 示例 JSON 里每条课程有 `id`（UUID）。`ImportCourseJsonModel` **没有** `id` 字段，
  源码 `Json { ignoreUnknownKeys = true }` 会直接忽略它，所以本工具不生成 `id`。
* 示例 JSON 顶层没有 `comboSchedule`。源码里它是 `ComboScheduleJsonModel? = null` 可选项，
  普通课表按要求显式写 `null`（软件能正常解析）。
* 示例里 `color` 是具体整数。源码 `getOrAssignColorByName()` 本来就按课程名复用颜色，
  本工具按课程名分配 0..11 的稳定索引；越界时软件会自动回退到自动配色。
* 示例里没有 `remark` / `credit`，但源码支持二者（`String?` / `Float?`），本工具写 `null`。
* `config.semesterStartDate` 在源码里是 `String? = null`，**允许为空**；PDF 里没有开学日期，
  工具绝不猜测，默认输出 `null`（软件仍可导入，只是周次日期显示需要在软件里设置）。

> 示例文件 `shiguangschedule_1788876157762.json` 里的 `semesterStartDate=2026-08-31`、
> `semesterTotalWeeks=20` 和 10 段 `timeSlots` 属于**另一个课表**的配置。
> 本工具通过 `--template` 显式继承它们（见第 4 节），这是「用户提供的数据」而不是编造，
> 但仍请在使用前确认这些值是否适用于你的学期。

---

## 2. 安装

Python 3.9+，只用本地库。

```bash
cd shiguang_pdf_importer
pip install -r requirements.txt
```

必需依赖只有一个（WorkBuddy 内置 Python 已带）：

```
PyMuPDF>=1.23.0
```

可选增强（按需安装，不装也能跑）：

```bash
pip install pdfplumber pytesseract Pillow
# 扫描件 OCR 还需要本机安装 Tesseract-OCR 程序 + 中文语言包 chi_sim
```

没有联网、没有 OCR、没有视觉模型也能完成本类 PDF 的转换。

---

## 3. 目录结构

```
main.py                 命令行入口 / 批量调度 / 人工纠错
pdf_reader.py           PDF 类型检测、表格提取、坐标回退、可选 OCR
course_parser.py        课程信息识别、跨页续接、字段抽取、合并、异常保留
week_parser.py          周次表达式展开
timetable_parser.py     星期 / 节次 / HH:mm 时间解析
json_exporter.py        按 CourseTableImportModel 生成 JSON + 纠错补丁
validator.py            格式 + 业务规则 + 冲突检测
preview.py              preview.csv / 文本网格 / errors.txt
config.py               config.json 读写、模板继承、交互补充
config.json             默认学期与作息配置（可直接编辑）
overrides.example.json  人工纠错补丁样例
tests/                  61 个单元测试
output/                 生成产物
```

---

## 4. 运行

### 最小可用（非交互）

```bash
python main.py --pdf "D:\DestTop\KEBIAO.pdf" --yes
```

此时 `config.json` 的 `semesterStartDate=null`、`timeSlots=[]`，
会输出**合法但缺少学期日期与作息**的 JSON（软件可导入）。

### 推荐：从已有的拾光导出文件继承学期与作息

```bash
python main.py \
  --pdf "D:\DestTop\KEBIAO.pdf" \
  --template "D:\DestTop\shiguangschedule_1788876157762.json" \
  --yes
```

`--template` 只借用 `config` 与 `timeSlots`，**不会**把模板里的 `courses` 带进来。

### 直接指定学期

```bash
python main.py --pdf KEBIAO.pdf --start-date 2026-08-31 --total-weeks 20 --yes
```

### 批量（目录或多个文件）

```bash
python main.py --pdf ./pdfs --yes
python main.py --pdf a.pdf b.pdf c.pdf --yes
```

单个 PDF 输出到 `output/`；批量时每个 PDF 输出到 `output/<文件名>/`，
并额外生成 `output/summary.json` 汇总。

### 交互式确认与逐条纠错

```bash
python main.py --pdf KEBIAO.pdf --template template.json --edit
```

先确认学期配置，然后打印文本网格与带序号的课程表，输入
`<序号> <字段>=<值>` 即可改单条（例如 `3 teacher=张三`、`5 weeks=1,2,3`、`7 drop`），
回车结束。修改会保存到 `output/edits.json`，下次用 `--overrides` 传入即可复现，
**不需要为了改一门课重新处理整个 PDF**。

全部参数：

```
--pdf             PDF 文件或目录（可多个）          必填
--out             输出目录，默认 ./output
--config          配置 JSON，默认 ./config.json
--template        已有拾光导出 JSON，只继承 config/timeSlots
--overrides       人工纠错补丁 JSON
--start-date      覆盖学期开始日期 YYYY-MM-DD
--total-weeks     覆盖学期总周数
--yes             非交互，跳过所有提问
--edit            交互式逐条修改课程
--no-merge        不合并同名/同教师/同地点/同时间的周次
--no-ocr          禁用扫描页 OCR 兜底
```

---

## 5. 产物

| 文件 | 内容 |
|---|---|
| `schedule.json` | 可直接导入拾光课程表的单课表 JSON |
| `preview.csv` | 每条课程的名称/教师/地点/星期/节次/展开周次/周次原文/异常标记（UTF-8 BOM，Excel 直接打开） |
| `errors.txt` | 识别失败、歧义、字段缺失、冲突、统计、JSON 校验结果 |
| `edits.json` | 交互纠错补丁（仅 `--edit` 时生成） |

同时打印统计：PDF 总页数、课程记录数、课程名称数、失败/待确认数、
冲突课程数、JSON 校验结果。**原始 PDF 不会被修改。**

---

## 6. 配置（哪些必须人工补）

`config.json`：

```json
{
  "semesterStartDate": null,
  "semesterTotalWeeks": 20,
  "defaultClassDuration": 45,
  "defaultBreakDuration": 10,
  "firstDayOfWeek": 1,
  "timeSlots": [],
  "assignColors": true
}
```

* `semesterStartDate`：PDF 里没有 → 保持 `null`，**不猜测**。可用 `--start-date` / 交互 / `--template` 补充。
* `semesterTotalWeeks`：`20` 是源码 `CourseConfigJsonModel` 的默认值，请确认后再用；
  它决定周次上界（超范围周次会被裁剪并写入 `errors.txt`）。
* `timeSlots`：PDF 没给出可靠作息 → 保持 `[]`（源码允许空数组，软件沿用已有作息）。
  只用 `--template`、`config.json` 或 `--overrides` 里**用户提供**的时间填充。
  格式 `{"number":1,"startTime":"08:10","endTime":"08:55","alias":null}`，编号必须从 1 连续、时间 HH:mm、不得重叠。

---

## 7. 周次解析

支持并把以下写法全部展开为整数数组：

```
1-16周 / 第1-16周 / 1至16周 / 1-8周 / 1-8、10-16周
1-4周,6-15周,17周 / 1-6周,8周 / 5周,9-11周 / 第14周
单周 / 双周
1-16周（单周） / 1-16周（双周） / 7-13周(单) / 2-4周(双)
1-16周（第8周停课）
```

* `(单)/(双)` 只作用于它所在的那个片段，不会误伤片段外的独立周次（如 `2周,7-13周(单)`）。
* 独立的「单周/双周」需要 `semesterTotalWeeks` 才能展开，否则标记为**歧义待确认**。
* 停课周从结果里剔除；超出 `semesterTotalWeeks` 的周次被裁剪并告警。
* 无法可靠解析的表达式 → `weeks=[]` + 写入 `errors.txt`，**绝不自行决定**，课程记录仍然保留。

---

## 8. PDF 解析策略

1. `detect_pdf_type()` 先分类：`table` / `text` / `scanned` / `mixed`。
2. 有明确表格结构 → PyMuPDF `find_tables().extract()`（本项目真实 PDF 走这条，
   页面 `rotation=90`，`find_tables` 已正确处理旋转，还原出 9 列：时间段 / 节次 / 星期一..星期日）。
3. 有文字但无表格线 → 按星期表头文字的坐标分布自动判断「星期列」方向，
   逐行重建每天的文本流（兼容横版/竖版）。
4. PyMuPDF 表格失败 → 可选 `pdfplumber` 兜底。
5. 扫描图片且无文字 → 可选 `pytesseract` OCR；不可用时明确写进 `errors.txt` 并保留原文，
   输出合法的空课表 JSON，不崩、不编造。

**单元格还原的关键做法**：把同一星期几的单元格按「页序 + 行序」拼成一条文本流。
这样跨页被切断的单元格内容能自然接回去；合并单元格、空白单元格不会把相邻列的
教师/教室/周次错误拼接。课程以 `(a-b节)` 为锚点切分：

* 锚点前连续的名称行 → 课程名（支持跨行，如「习近平新时代中国特色 / 社会主义思想概论*」）；
* 锚点本身 → `startSection` / `endSection`，不会和自定义时间混淆；
* 锚点后的 `/场地:…/教师:…` → `position` / `teacher`（字段值跨行也能正确拼接）；
* 一个单元格里出现多门课、同一课程在不同星期重复、连续多节次，均自然覆盖。

课程名末尾的 `*`/`$`/`&`（理论/实验/实践图例）会被去掉，`(网络课)` 前缀保留。

合并规则：仅当 `名称 + 教师 + 地点 + 星期 + 起止节次` 完全一致才合并周次；
不同教师 / 不同地点 / 不同时间的同名课绝不合并。

---

## 9. 数据校验（生成文件前强制）

对齐 `CourseConversionRepository.kt`：

1. 标准 `json` 模块可解析；
2. 顶层含 `courses / timeSlots / config / comboSchedule`；
3. 每条课程含 `name / teacher / position / day`；
4. `day` ∈ 1..7；
5. `weeks` 为整数数组且在 `1..semesterTotalWeeks`；
6. `startSection / endSection` 合理（1 ≤ start ≤ end ≤ 节次总数）；
7. 自定义时间符合 `HH:mm` 且开始 < 结束；
8. `timeSlots` 编号从 1 连续、`HH:mm`、开始 < 结束、**不得重叠**；
9. 识别到的节次锚点数与生成记录数不符 → 报「无法解释的数据丢失」；
10. 相同时间段 + 相同周次的课程重叠 → **只提示、记录到 `errors.txt`，绝不自动去重**
    （真实选课可能确实存在冲突）。

---

## 10. 人工纠错

两种方式，都只针对单条课程，不需要重跑整个识别流程：

* `--edit`：终端里按序号改字段，自动存 `edits.json`；
* `overrides.json`（`--overrides`）：参考 `overrides.example.json`，
  支持 `config` 局部覆盖、`timeSlots` 整体替换、`set`（按 1-based 序号改字段）、
  `drop`（删除序号）、`add`（追加完整课程，用于补录「其他课程」）。

---

## 11. 测试

```bash
cd shiguang_pdf_importer
python -m unittest discover -s tests -v
```

**61 个测试全部通过**，覆盖：普通课程、连续节次、单周、双周、不连续周次、
同一课程不同星期、教师/教室缺失、课程信息跨行、单元格内多门课、跨页续接、
时间段缺失、PDF 无法提取文字、扫描页空课表、周次歧义、周次越界、合并规则、
相邻单元格不串列、JSON 结构、模板继承、纠错补丁、全部校验规则、课程冲突、
批量处理、真实 PDF 端到端生成。

---

## 12. 本次真实 PDF 的转换结果

对 `KEBIAO.pdf`（广东海洋大学 2026-2027 学年第 1 学期，3 页 A4 横向旋转课表）：

| 指标 | 结果 |
|---|---|
| PDF 总页数 | 3 |
| 识别出的课程记录 | **38** |
| 识别出的课程名称 | 19 |
| 识别失败 / 待确认 | 5（全部是 PDF 末尾「其他课程」段落） |
| 时间冲突课程 | 0 |
| JSON 校验 | **PASS** |

那 5 条「其他课程」（如 `创新创业基础教育*蔡静俏(共16周)/1-16周/无`）在 PDF 里
**没有星期、也没有节次**，无法放进课表网格。工具保留原文写入 `errors.txt`，
不编造 `day` / `startSection`，如需导入请用 `overrides.json` 的 `add` 人工补录。

`output/schedule.json` 已生成，可直接在拾光课程表
「设置 → 课表导入/导出 → 导入课表」中选择该文件导入。

---

## 13. 交互版（桌面封装文件夹）

本文件夹已封装为**双击即用**的交互版，见 `使用说明.md`。

```
拾光课表导入工具/
├─ 启动.bat            ← 双击这里，自动打开浏览器
├─ 检测依赖.bat         ← 双击：只检测依赖，不改动环境
├─ 一键安装依赖.bat     ← 双击：检测 + 自动 pip 安装缺失包 + 复检
├─ dependency_tool.py   ← 上面两个快捷键的检测/安装逻辑（中文报告）
├─ 依赖检测报告.txt     ← 每次检测后自动更新
├─ 使用说明.md          ← 界面版快速上手
├─ server.py            ← 本地 127.0.0.1 服务（仅标准库 + PyMuPDF）
├─ web/index.html       ← 浏览 / 拖拽上传、设定、逐项校验、下载
├─ format_check.py      ← 新增：PDF 格式符合性体检
├─ settings.json        ← 默认设定（学期配置 / 作息 / 体检开关）
├─ 输出/                ← schedule.json / preview.csv / errors.txt / format_check.*
└─ (原有 9 个模块、tests/、README.md 等)
```

**为什么用本地网页而不是桌面窗口**：本机带 `tkinter` 的 Python 没有 PyMuPDF，
带 PyMuPDF 的解释器没有 `tkinter`。本地 Web UI 只用标准库 `http.server`，
零额外依赖、拷走即可运行，且浏览器原生提供「浏览选择文件 / 拖拽 / 下载」。

### 新增：PDF 格式符合性体检（可配置关卡）

`format_check.py` 在解析前判断「传入的 PDF 是不是符合可可靠解析的课表版式」，
与 `validator.py`（校验生成的 JSON）是两道独立的关卡：

| 关卡 | 对象 | 不通过时 |
|---|---|---|
| `format_check.py` | 传入 PDF 的版式 | 严格模式 → 阻止生成；可「强制继续」 |
| `validator.py` | 生成的 JSON | 仍生成但标红提示请勿导入，并列出全部错误 |

16 项检查：PDF 可读性 / 文字层（扫描件）/ 矩阵表格网格 / 星期列覆盖 /
`(a-b节)` 节次锚点 / 周次表达 / `场地:·教师:` 字段标记 / 本校版式特征 /
课程记录数 / 字段结构 / 周次边界 / 空周次 / 未定位「其他课程」 / 解析期 ERROR /
星期分布 / 读取备注。结论为 `PASS / WARN / FAIL`，逐项写入
`format_check.txt` 与 `format_check.json`，并在界面上列出明细与建议。

三档版式设定：

* `gdou_matrix`（默认）：广东海洋大学矩阵式课表，要求 ≥5 个星期列 + 表格网格 + 节次锚点；
* `generic_matrix`：通用矩阵课表，星期列阈值降为 3，不校验学校标识；
* `basic`：仅基础可读性，不要求表格与星期列。

`can_proceed(strict, allow_warn)`：`FAIL` 在严格模式下拦截，`WARN` 由
`allowWarn` 决定，`strict=false`（强制生成）一律放行但报告照常输出。

### API（供二次开发）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/status` | 环境、默认设定、版式档位列表 |
| POST | `/api/check` | 仅体检（不生成 JSON） |
| POST | `/api/generate` | 体检 + 生成 + 最终 JSON 校验 |
| POST | `/api/settings` | 把当前界面设定保存为默认 |
| GET | `/api/download?path=` | 下载输出目录内的产物（白名单 + 路径穿越防护） |
| GET | `/api/open-folder` | 打开输出文件夹 |
| POST | `/api/shutdown` | 停止服务 |

上传采用 base64 JSON（避免 Python 3.13 已移除的 `cgi` 模块），
文件写入临时目录处理后即删除，原始 PDF 不会被修改。

### 依赖自检与一键安装

`检测依赖.bat`（只读）与 `一键安装依赖.bat`（检测 + 安装）都调用 `dependency_tool.py`，
结果写入 `依赖检测报告.txt`。检测项：Python ≥3.10、pip、**必需** PyMuPDF、
**可选** pdfplumber / Pillow / pytesseract、工具自身 11 个模块是否齐全、
系统级 Tesseract-OCR 与 `chi_sim` 语言包。

安装策略：逐包安装（一个失败不影响其它）、清华镜像优先 → PyPI 默认源回退、
先做 6 秒网络探测以免断网时干等；Tesseract 属系统组件，只提示不自动装。
**只有必需依赖失败才会判定「不可启动」**；可选包没装上只提示，结论仍是
「可以双击 启动.bat」。`--dry-run` 或环境变量 `SGS_DRY_RUN=1` 可模拟安装流程，
便于无网络时验证入口。
