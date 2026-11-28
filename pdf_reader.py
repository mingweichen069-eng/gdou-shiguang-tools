"""PDF 类型检测、表格/文字提取。

优先级（不默认上 OCR）：
    1. 有明确表格线/结构 -> PyMuPDF find_tables()（本类教务课表走这条）
    2. 有文字但无表格     -> 文字坐标回退（按星期表头切列，保留行列关系）
    3. 有表格但 PyMuPDF 失败 -> 可选 pdfplumber 兜底
    4. 扫描图片、无文字   -> 可选 pytesseract OCR（备用）；不可用时明确报错并保留原文

页面可能是旋转的（本项目真实 PDF rotation=90）。PyMuPDF 的 find_tables()
已经处理好旋转，extract() 返回的是阅读顺序的二维表；坐标回退则按
「星期表头文字的坐标分布」自动判断日轴方向，兼容横竖两种版式。
"""
from __future__ import annotations

import io
import re
from collections import OrderedDict
from dataclasses import dataclass, field
from pathlib import Path

import fitz

from timetable_parser import parse_day_header

# 默认 9 列课表：时间段 / 节次 / 星期一..星期日
DEFAULT_DAY_BY_COL = {2: 1, 3: 2, 4: 3, 5: 4, 6: 5, 7: 6, 8: 7}

_FOOTER_RE = re.compile(r"其他课程\s*[：:]\s*(.+?)(?=\n\s*\*\s*[:：]|\Z)", re.S)
_SKIP_LINES = {"时间段", "节次", "上午", "下午", "晚上", "中午", "时间", "节次\\序号"}


@dataclass
class Cell:
    """一个课程单元格（已归属到星期几）。"""

    page: int
    row: int
    col: int
    day: int
    text: str
    source: str = "fitz-table"


@dataclass
class PdfInfo:
    path: str
    page_count: int
    kind: str
    cells: list[Cell] = field(default_factory=list)
    raw_text: str = ""
    footer_text: str = ""
    day_by_col: dict = field(default_factory=lambda: dict(DEFAULT_DAY_BY_COL))
    notes: list[str] = field(default_factory=list)


# ---------------------------------------------------------------------------
# 类型检测
# ---------------------------------------------------------------------------

def detect_pdf_type(path: str | Path) -> str:
    """返回 scanned / text / table / mixed。"""
    doc = fitz.open(str(path))
    text_pages = 0
    table_pages = 0
    other_pages = 0
    try:
        for page in doc:
            txt = (page.get_text("text") or "").strip()
            if len(txt) >= 20:
                text_pages += 1
            else:
                other_pages += 1
            try:
                if page.find_tables().tables:
                    table_pages += 1
            except Exception:
                pass
    finally:
        doc.close()

    if text_pages == 0:
        return "scanned"
    if other_pages and text_pages:
        return "mixed"
    if table_pages:
        return "table"
    return "text"


# ---------------------------------------------------------------------------
# OCR（备用）
# ---------------------------------------------------------------------------

def _ocr_page(page: "fitz.Page", notes: list[str]) -> str:
    try:
        import pytesseract
        from PIL import Image
    except ImportError:
        notes.append("未安装 pytesseract / Pillow，扫描页 OCR 已跳过")
        return ""
    try:
        pix = page.get_pixmap(matrix=fitz.Matrix(2, 2), alpha=False)
        img = Image.open(io.BytesIO(pix.tobytes("png")))
        return pytesseract.image_to_string(img, lang="chi_sim+eng") or ""
    except Exception as exc:  # Tesseract 未安装 / 缺语言包等
        notes.append(f"OCR 失败（{type(exc).__name__}: {exc}）")
        return ""


def _try_pdfplumber(page: "fitz.Page", path: str, page_no: int) -> list[list[str]] | None:
    try:
        import pdfplumber
    except ImportError:
        return None
    try:
        with pdfplumber.open(path) as pdf:
            p = pdf.pages[page_no]
            tables = p.extract_tables()
            return tables[0] if tables else None
    except Exception:
        return None


# ---------------------------------------------------------------------------
# 坐标回退：按星期表头切列，逐行重建每个星期几的文本流
# ---------------------------------------------------------------------------

def _coordinate_cells(page: "fitz.Page", page_no: int, notes: list[str]) -> list[Cell]:
    words = page.get_text("words")
    if not words:
        return []
    headers: list[tuple[tuple, int]] = []
    for w in words:
        d = parse_day_header(w[4])
        if d:
            headers.append((w, d))
    if len(set(d for _, d in headers)) < 5:
        notes.append(f"第 {page_no + 1} 页未找到 ≥5 个星期表头，无法用坐标回退")
        return []

    xs = [(w[0] + w[2]) / 2 for w, _ in headers]
    ys = [(w[1] + w[3]) / 2 for w, _ in headers]
    # 表头分布更分散的那个轴就是「星期列」方向
    axis = "x" if (max(xs) - min(xs)) >= (max(ys) - min(ys)) else "y"
    centers = xs if axis == "x" else ys

    order = sorted(range(len(headers)), key=lambda i: centers[i])
    bounds = [(centers[i], headers[i][1]) for i in order]
    step = (bounds[1][0] - bounds[0][0]) if len(bounds) > 1 else 100.0
    edges: list[tuple[float, float, int]] = []
    for k, (c, day) in enumerate(bounds):
        lo = (bounds[k - 1][0] + c) / 2 if k > 0 else c - step
        hi = (c + bounds[k + 1][0]) / 2 if k + 1 < len(bounds) else c + step
        edges.append((lo, hi, day))

    lines: "OrderedDict[tuple, list]" = OrderedDict()
    for w in words:
        lines.setdefault((w[5], w[6]), []).append(w)

    day_lines: dict[int, list[str]] = {d: [] for d in range(1, 8)}
    for ws in lines.values():
        line_text = "".join(w[4] for w in ws).strip()
        if not line_text or line_text in _SKIP_LINES:
            continue
        if parse_day_header(line_text) or re.fullmatch(r"\d{1,2}", line_text):
            continue
        c = sum(((w[0] + w[2]) / 2) if axis == "x" else ((w[1] + w[3]) / 2) for w in ws) / len(ws)
        day = next((d for lo, hi, d in edges if lo <= c < hi), None)
        if day is None:
            continue
        day_lines[day].append(line_text)

    return [
        Cell(page_no, 0, 0, day, "\n".join(ls), "coordinates")
        for day, ls in day_lines.items()
        if ls
    ]


# ---------------------------------------------------------------------------
# 主入口
# ---------------------------------------------------------------------------

def read_pdf(path: str | Path, ocr: bool = True) -> PdfInfo:
    path = str(path)
    kind = detect_pdf_type(path)
    doc = fitz.open(path)
    info = PdfInfo(path=path, page_count=doc.page_count, kind=kind)

    text_parts: list[str] = []
    global_day_by_col: dict | None = None
    try:
        for pi, page in enumerate(doc):
            txt = page.get_text("text") or ""
            has_text = len(txt.strip()) >= 20

            tables: list = []
            try:
                tables = list(page.find_tables().tables)
            except Exception as exc:
                info.notes.append(f"第 {pi + 1} 页 PyMuPDF 表格识别异常: {exc}")

            if not tables and has_text:
                info.notes.append(f"第 {pi + 1} 页无表格结构，尝试坐标/文字回退")
                info.cells.extend(_coordinate_cells(page, pi, info.notes))
                text_parts.append(txt)
                continue

            if not tables and not has_text:
                ocr_txt = _ocr_page(page, info.notes) if ocr else ""
                if ocr_txt:
                    text_parts.append(ocr_txt)
                    info.notes.append(f"第 {pi + 1} 页为扫描图片，已 OCR；仅保留原文待人工确认")
                else:
                    info.notes.append(
                        f"第 {pi + 1} 页无可提取文字且 OCR 不可用 —— 该页内容未解析（原文已保留）"
                    )
                text_parts.append(txt)
                continue

            for t in tables:
                data = t.extract()
                # 本页表头 -> 列号到星期的映射
                page_map: dict[int, int] = {}
                header_rows: set[int] = set()
                for ri, row in enumerate(data):
                    m = {}
                    for ci, c in enumerate(row):
                        d = parse_day_header(c)
                        if d:
                            m[ci] = d
                    if len(m) >= 5:
                        page_map = m
                        header_rows.add(ri)
                if not page_map:
                    page_map = dict(global_day_by_col or DEFAULT_DAY_BY_COL)
                elif global_day_by_col is None:
                    global_day_by_col = dict(page_map)
                    info.day_by_col = dict(page_map)
                else:
                    info.day_by_col = dict(global_day_by_col)

                # pdfplumber 兜底：PyMuPDF 列数不足时
                if t.col_count < 3 and has_text:
                    alt = _try_pdfplumber(page, path, pi)
                    if alt and len(alt[0]) >= 3:
                        data = alt
                        info.notes.append(f"第 {pi + 1} 页改用 pdfplumber 表格")

                for ri, row in enumerate(data):
                    if ri in header_rows:
                        continue
                    for ci, c in enumerate(row):
                        if not c or ci not in page_map:
                            continue
                        cleaned = str(c).strip()
                        if not cleaned or cleaned == "None":
                            continue
                        info.cells.append(Cell(pi, ri, ci, page_map[ci], cleaned, "fitz-table"))
            text_parts.append(txt)
    finally:
        doc.close()

    info.raw_text = "\n".join(text_parts)
    m = _FOOTER_RE.search(info.raw_text)
    if m:
        info.footer_text = m.group(1).strip()
    return info
