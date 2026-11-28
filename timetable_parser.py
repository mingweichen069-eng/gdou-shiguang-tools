"""星期、节次、作息时间解析。"""
from __future__ import annotations

import re
import unicodedata

# ---------------------------------------------------------------------------
# 星期
# ---------------------------------------------------------------------------

_DAY_WORDS: dict[str, int] = {}
for _i, _zh in enumerate(["一", "二", "三", "四", "五", "六", "日"], start=1):
    _DAY_WORDS[f"星期{_zh}"] = _i
    _DAY_WORDS[f"周{_zh}"] = _i
    _DAY_WORDS[f"礼拜{_zh}"] = _i
_DAY_WORDS.update({"星期一": 1, "Mon": 1, "MON": 1, "Monday": 1})
for _i, _en in enumerate(["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"], start=1):
    _DAY_WORDS[_en] = _i
    _DAY_WORDS[_en.upper()] = _i


def parse_day_header(text: str | None) -> int | None:
    """从表头文字中识别星期几，返回 1..7。"""
    if not text:
        return None
    s = unicodedata.normalize("NFKC", str(text)).strip()
    for k, v in _DAY_WORDS.items():
        if s == k or (len(k) >= 2 and k in s):
            # 「星期三」整体匹配优先，避免「星期一」被误配
            return v
    return None


# ---------------------------------------------------------------------------
# 节次
# ---------------------------------------------------------------------------

# (1-2节) / （5－8节） / (9-10节) / (3节)
_SECTION_RE = re.compile(
    r"[(（]\s*(\d+)\s*[-－—–~～]\s*(\d+)\s*节\s*[)）]?"
)
_SECTION_ONE_RE = re.compile(r"[(（]\s*(\d+)\s*节\s*[)）]?")


def parse_section_marker(text: str) -> tuple[int, int] | None:
    """从含 ``(a-b节)`` 的行里取出开始/结束节次。"""
    if not text:
        return None
    s = unicodedata.normalize("NFKC", str(text))
    m = _SECTION_RE.search(s)
    if m:
        return int(m.group(1)), int(m.group(2))
    m = _SECTION_ONE_RE.search(s)
    if m:
        return int(m.group(1)), int(m.group(1))
    return None


# ---------------------------------------------------------------------------
# 作息时间
# ---------------------------------------------------------------------------

# 与源码 CourseConversionRepository.kt 的 timeRegex 完全一致
_HHMM_RE = re.compile(r"^(0[0-9]|1[0-9]|2[0-3]):[0-5][0-9]$")


def is_hhmm(value: object) -> bool:
    return isinstance(value, str) and bool(_HHMM_RE.match(value))


def to_minutes(value: str) -> int:
    h, m = value.split(":")
    return int(h) * 60 + int(m)


def normalize_time_slots(raw: list | None) -> list[dict]:
    """归一化 timeSlots（number/startTime/endTime/alias），按 number 排序。"""
    if not raw:
        return []
    out = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        try:
            num = int(item["number"])
        except (KeyError, TypeError, ValueError):
            continue
        # 时间格式不在这里悄悄丢弃：保留原值，交给 validator 明确报错
        out.append(
            {
                "number": num,
                "startTime": item.get("startTime"),
                "endTime": item.get("endTime"),
                "alias": item.get("alias"),
            }
        )
    return sorted(out, key=lambda s: s["number"])


def detect_time_slots_from_text(text: str) -> list[dict]:
    """保守地从 PDF 文字中识别显式写出的作息表。

    只接受形如 ``1 08:00-08:55`` / ``第1节 08:10—08:55`` 的成对写法，
    且编号必须能从 1 连续递增；否则返回空数组（绝不编造）。
    """
    if not text:
        return []
    s = unicodedata.normalize("NFKC", text)
    pat = re.compile(
        r"第?\s*(\d{1,2})\s*节?\s*[：:]?\s*"
        r"(\d{2}:\d{2})\s*[-－—–~～至]\s*(\d{2}:\d{2})"
    )
    found: dict[int, tuple[str, str]] = {}
    for m in pat.finditer(s):
        n, a, b = int(m.group(1)), m.group(2), m.group(3)
        if is_hhmm(a) and is_hhmm(b) and to_minutes(a) < to_minutes(b):
            found.setdefault(n, (a, b))
    if not found:
        return []
    nums = sorted(found)
    if nums != list(range(1, len(nums) + 1)):
        return []  # 编号不连续 -> 不可靠，宁可不生成
    return [
        {"number": n, "startTime": found[n][0], "endTime": found[n][1], "alias": None}
        for n in nums
    ]


def format_weeks(weeks: list[int]) -> str:
    """把周次数组压缩成易读文本，仅用于预览/报错，不参与导出。"""
    if not weeks:
        return "（空）"
    groups: list[str] = []
    start = prev = weeks[0]
    for w in weeks[1:]:
        if w == prev + 1:
            prev = w
            continue
        groups.append(str(start) if start == prev else f"{start}-{prev}")
        start = prev = w
    groups.append(str(start) if start == prev else f"{start}-{prev}")
    return ",".join(groups)
