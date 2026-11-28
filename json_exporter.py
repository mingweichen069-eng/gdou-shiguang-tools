"""生成拾光课程表可直接导入的单课表 JSON。

格式严格取自真实源码（main 分支）：
    shared/.../data/model/CourseImportExport.kt  -> CourseTableImportModel
    shared/.../ui/settings/conversion/CourseTableConversionViewModel.kt
        handleFileImport(): json.decodeFromString<CourseTableImportModel>(...)

因此顶层为 courses / timeSlots / config / comboSchedule；
课程字段与 ImportCourseJsonModel 一一对应（id 不是导入模型字段，
源码 ignoreUnknownKeys=true 会忽略它，故这里不生成）。
"""
from __future__ import annotations

import json
from pathlib import Path

from config import CONFIG_KEYS
from course_parser import CourseRecord
from timetable_parser import normalize_time_slots

# 导入模型的全部课程字段（顺序与 Kotlin 声明一致）
COURSE_FIELDS = (
    "name", "teacher", "position", "day",
    "startSection", "endSection", "weeks",
    "isCustomTime", "customStartTime", "customEndTime",
    "color", "remark", "credit",
)


def _assign_colors(records: list[CourseRecord]) -> dict[str, int]:
    """按课程名分配稳定颜色索引。

    源码 importCourses() 的 getOrAssignColorByName() 本身就是按课程名复用颜色；
    这里给出 0..11 的显式值，越界时软件会自动回退到自动分配。
    """
    mapping: dict[str, int] = {}
    for r in records:
        key = r.name.strip()
        if key and key not in mapping:
            mapping[key] = len(mapping) % 12
    return mapping


def build_document(
    records: list[CourseRecord],
    config: dict,
    time_slots: list | None = None,
    combo_schedule: dict | None = None,
    assign_colors: bool = True,
) -> dict:
    colors = _assign_colors(records) if assign_colors else {}
    courses = []
    for r in records:
        d = r.as_dict()
        d["color"] = colors.get(r.name.strip()) if assign_colors else None
        d["remark"] = r.remark          # 保留 remark（如实践课占位说明）；解析记录默认为 None
        d["credit"] = None
        courses.append({k: d[k] for k in COURSE_FIELDS})

    cfg = {}
    for k in CONFIG_KEYS:
        cfg[k] = config.get(k)

    return {
        "courses": courses,
        "timeSlots": normalize_time_slots(time_slots if time_slots is not None else config.get("timeSlots")),
        "config": cfg,
        "comboSchedule": combo_schedule,  # 普通课表恒为 null
    }


def apply_overrides(doc: dict, overrides: dict) -> dict:
    """把人工纠错补丁应用到文档上（不需要重新解析 PDF）。

    overrides.json 结构::

        {
          "config": {"semesterStartDate": "2026-08-31"},   // 局部覆盖
          "timeSlots": [...],                               // 整体替换（可选）
          "set": {"3": {"teacher": "张三", "weeks": [1,2]}}, // 序号(1-based) -> 局部字段
          "add": [ {完整课程对象} ],                          // 追加课程
          "drop": [5, 9]                                     // 删除序号(1-based)
        }
    """
    doc = json.loads(json.dumps(doc, ensure_ascii=False))  # 深拷贝

    if isinstance(overrides.get("config"), dict):
        for k, v in overrides["config"].items():
            if k in CONFIG_KEYS:
                doc["config"][k] = v
    if isinstance(overrides.get("timeSlots"), list):
        doc["timeSlots"] = normalize_time_slots(overrides["timeSlots"])

    courses = doc["courses"]

    # set 用原始序号，先处理修改
    for key, patch in (overrides.get("set") or {}).items():
        try:
            idx = int(key) - 1
        except (TypeError, ValueError):
            continue
        if 0 <= idx < len(courses) and isinstance(patch, dict):
            for k, v in patch.items():
                if k in COURSE_FIELDS:
                    courses[idx][k] = v

    # drop 从大到小删除，避免序号漂移
    for key in sorted((overrides.get("drop") or []), reverse=True):
        try:
            idx = int(key) - 1
        except (TypeError, ValueError):
            continue
        if 0 <= idx < len(courses):
            courses.pop(idx)

    for item in overrides.get("add") or []:
        if not isinstance(item, dict):
            continue
        course = {k: item.get(k) for k in COURSE_FIELDS}
        course["weeks"] = [int(w) for w in (course.get("weeks") or [])]
        course["isCustomTime"] = bool(course.get("isCustomTime"))
        courses.append(course)

    return doc


def write_json(path: str | Path, doc: dict) -> None:
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    with p.open("w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=2)
        f.write("\n")


def dump_json(doc: dict) -> str:
    return json.dumps(doc, ensure_ascii=False, indent=2)
