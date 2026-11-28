"""周次表达式解析。

把教务系统课表里形形色色的周次写法展开成明确的整数数组。
设计原则：能确定才展开；有任何歧义就返回 ambiguous=True，绝不自行决定。

支持示例：
    1-16周 / 第1-16周 / 1至16周 / 1-8、10-16周
    1-4周,6-15周,17周 / 1-6周,8周 / 5周,9-11周
    单周 / 双周
    1-16周（单周） / 1-16周（双周） / 7-13周(单) / 2-4周(双)
    1-16周（第8周停课）
"""
from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field

# ---------------------------------------------------------------------------
# 归一化
# ---------------------------------------------------------------------------

_RANGE_DASHES = "－﹣—–~～"
_SEPARATORS = "、，；;"


def normalize(expr: str) -> str:
    """全角/异体标点归一化，保留中文『周/第/停课/单/双』语义。"""
    s = unicodedata.normalize("NFKC", expr or "")
    s = s.replace("週", "周").replace("～", "-")
    # 「1至16周」中的 至 只在两个数字之间才当连字符
    s = re.sub(r"(?<=\d)至(?=\d)", "-", s)
    # 各种破折号 -> 半角连字符
    s = re.sub(f"[{re.escape(_RANGE_DASHES)}]", "-", s)
    # 顿号/分号 -> 逗号
    s = re.sub(f"[{re.escape(_SEPARATORS)}]", ",", s)
    # 去掉所有空白
    s = re.sub(r"\s+", "", s)
    return s


# 停课表达：第8周停课 / 8周停课 / 8-10周停课
_EXCLUDE_RE = re.compile(r"(?:第)?(\d+)(?:-(\d+))?周停课")
# 单双周修饰： (单) / (单周) / （双周） / (单  （允许右括号被换行切断）
_PARITY_RE = re.compile(r"[(（]\s*(单|双)周?\s*[)）]?")


@dataclass
class WeekParseResult:
    """解析结果。ambiguous=True 时 weeks 不可信（为空列表）。"""

    weeks: list[int] = field(default_factory=list)
    ambiguous: bool = False
    reason: str = ""
    raw: str = ""
    excluded: list[int] = field(default_factory=list)
    out_of_range: list[int] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not self.ambiguous and bool(self.weeks)


def _parse_token(token: str, total_weeks: int | None) -> tuple[list[int] | None, str]:
    """解析单个周次片段，返回 (周次列表, 错误原因)。"""
    token = token.strip()
    if not token:
        return [], ""

    parity: str | None = None
    weeks: list[int] | None = None

    # 独立的「单周 / 双周」：需要知道学期总周数才有意义
    if token in ("单周", "双周", "单", "双"):
        if not total_weeks or total_weeks <= 0:
            return None, "『单周/双周』需要学期总周数才能展开"
        parity = token[0]
        weeks = list(range(1, total_weeks + 1))
        token = ""
    else:
        m = _PARITY_RE.search(token)
        if m:
            parity = m.group(1)
            token = token[: m.start()] + token[m.end():]
        elif token.endswith(("单周", "双周")):
            # 没写括号的写法，例如「1-16周单周」
            parity = token[-2]
            token = token[:-2]
        elif token.endswith(("单", "双")):
            parity = token[-1]
            token = token[:-1]

        t = token.replace("周", "").replace("第", "")
        t = t.strip("()（）,")
        rng = re.fullmatch(r"(\d+)\s*-\s*(\d+)", t)
        one = re.fullmatch(r"(\d+)", t)
        if rng:
            a, b = int(rng.group(1)), int(rng.group(2))
            if a < 1 or b < a:
                return None, f"非法周次区间 {token!r}"
            weeks = list(range(a, b + 1))
        elif one:
            weeks = [int(one.group(1))]
            if weeks[0] < 1:
                return None, f"非法周次 {token!r}"
        else:
            return None, f"无法识别的周次片段 {token!r}"

    if weeks is None:
        return None, "空的周次片段"
    if parity == "单":
        weeks = [w for w in weeks if w % 2 == 1]
    elif parity == "双":
        weeks = [w for w in weeks if w % 2 == 0]

    return weeks, ""


def parse_weeks(expr: str, total_weeks: int | None = None) -> WeekParseResult:
    """把周次表达式展开为整数数组。

    :param expr: 原始周次文本，如 ``1-4周,6-15周,17周``
    :param total_weeks: 学期总周数；提供时会裁掉超出范围的周次（并记入 out_of_range）
    """
    raw = expr or ""
    result = WeekParseResult(raw=raw)
    s = normalize(raw)
    if not s:
        result.ambiguous = True
        result.reason = "周次表达式为空"
        return result

    # 1) 抽取停课周
    excluded: set[int] = set()
    for m in _EXCLUDE_RE.finditer(s):
        a = int(m.group(1))
        b = int(m.group(2)) if m.group(2) else a
        if b < a:
            result.ambiguous = True
            result.reason = f"停课周区间非法: {m.group(0)!r}"
            return result
        excluded.update(range(a, b + 1))
    s = _EXCLUDE_RE.sub("", s)
    s = re.sub(r"[(（]\s*[)）]", "", s)  # 清掉因删除留下的空括号
    result.excluded = sorted(excluded)

    # 2) 逐片段解析
    weeks: set[int] = set()
    for token in s.split(","):
        token = token.strip().strip("()（）")
        if not token:
            continue
        got, err = _parse_token(token, total_weeks)
        if got is None:
            result.ambiguous = True
            result.reason = err
            result.weeks = []
            return result
        weeks.update(got)

    weeks -= excluded

    # 3) 学期范围限制
    if total_weeks and total_weeks > 0:
        clipped = sorted(w for w in weeks if 1 <= w <= total_weeks)
        result.out_of_range = sorted(w for w in weeks if w > total_weeks)
        weeks = set(clipped)
    else:
        # 没有可靠总周数时，至少不允许 0/负数
        weeks = {w for w in weeks if w >= 1}

    result.weeks = sorted(weeks)
    if not result.weeks:
        result.ambiguous = True
        result.reason = "展开后没有任何有效周次"
    return result


def expand(expr: str, total_weeks: int | None = None) -> list[int]:
    """便捷函数：返回周次数组；歧义时抛出 ValueError。"""
    r = parse_weeks(expr, total_weeks)
    if not r.ok:
        raise ValueError(f"周次解析失败: {r.reason} (原始: {expr!r})")
    return r.weeks
