#!/usr/bin/env python3
"""依赖检测 + 一键安装（供 检测依赖.bat / 一键安装依赖.bat 调用）。

做四件事：
    1. 检查 Python 版本、pip 是否可用；
    2. 检查必需 / 可选 Python 包是否可 import；
    3. 检查工具自身的模块是否齐全（拷走文件夹后有没有漏文件）；
    4. 检查 Tesseract-OCR 程序与中文语言包（只影响扫描件 OCR）。

--install 模式会自动用 pip 安装所有「可 pip 安装」的缺失包；
默认源失败时自动回退清华镜像；系统级 Tesseract 不会自动安装，只提示。
结果同时打印到控制台并写入「依赖检测报告.txt」。
"""
from __future__ import annotations

import argparse
import importlib
import os
import platform
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPORT_PATH = ROOT / "依赖检测报告.txt"
TSINGHUA_MIRROR = "https://pypi.tuna.tsinghua.edu.cn/simple"

# (显示名, import 名, pip 包名)
REQUIRED_PACKAGES = [
    ("PyMuPDF (fitz)", "fitz", "PyMuPDF>=1.23.0"),
]
OPTIONAL_PACKAGES = [
    ("pdfplumber（表格兜底）", "pdfplumber", "pdfplumber>=0.11.0"),
    ("Pillow（OCR 图像处理）", "PIL", "Pillow>=10.0.0"),
    ("pytesseract（OCR 封装）", "pytesseract", "pytesseract>=0.3.10"),
]
LOCAL_MODULES = [
    "config", "week_parser", "timetable_parser", "pdf_reader",
    "course_parser", "json_exporter", "validator", "preview",
    "format_check", "server", "main",
]

if hasattr(sys.stdout, "reconfigure"):
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass


# ---------------------------------------------------------------------------
# 检测
# ---------------------------------------------------------------------------

def module_status(import_name: str) -> tuple[bool, str]:
    try:
        m = importlib.import_module(import_name)
    except Exception as exc:
        return False, f"{type(exc).__name__}: {exc}"
    ver = (getattr(m, "__version__", None)
           or getattr(m, "VersionBind", None)
           or getattr(m, "version", None))
    if isinstance(ver, (tuple, list)):
        ver = ".".join(map(str, ver))
    return True, str(ver) if ver else "已安装"


def pip_status() -> tuple[bool, str]:
    code, out = run_cmd([sys.executable, "-m", "pip", "--version"], timeout=60)
    return code == 0, (out.strip().splitlines()[0] if code == 0 and out.strip() else out.strip()[:200])


def tesseract_status() -> tuple[str, str]:
    """返回 (level, detail)：OK / WARN / MISSING。"""
    exe = shutil.which("tesseract")
    if not exe:
        return "MISSING", "未找到 tesseract 可执行程序（仅影响扫描件 OCR，文字版课表不受影响）"
    try:
        r = subprocess.run([exe, "--list-langs"], capture_output=True, text=True,
                           encoding="utf-8", errors="replace", timeout=20)
        langs = [x.strip() for x in (r.stdout or "").splitlines()
                 if x.strip() and x.strip().lower() != "list of available languages"]
        if "chi_sim" not in langs:
            return "WARN", f"已找到 {exe}，但缺少中文语言包 chi_sim（当前语言: {', '.join(langs[:8]) or '未知'}）"
        return "OK", f"{exe} | 中文语言包 chi_sim 可用（共 {len(langs)} 种语言）"
    except Exception as exc:
        return "WARN", f"已找到 {exe}，但无法读取语言列表：{type(exc).__name__}: {exc}"


def local_modules_status() -> tuple[list[str], list[str]]:
    ok, bad = [], []
    for name in LOCAL_MODULES:
        try:
            importlib.import_module(name)
            ok.append(name)
        except Exception as exc:
            bad.append(f"{name} ({type(exc).__name__}: {exc})")
    return ok, bad


def run_cmd(cmd: list[str], timeout: int = 120) -> tuple[int, str]:
    try:
        r = subprocess.run(cmd, capture_output=True, text=True,
                           encoding="utf-8", errors="replace", timeout=timeout)
        return r.returncode, ((r.stdout or "") + (r.stderr or "")).strip()
    except subprocess.TimeoutExpired:
        return -1, f"命令超时（>{timeout}s）"
    except Exception as exc:
        return -2, f"{type(exc).__name__}: {exc}"


# ---------------------------------------------------------------------------
# 安装
# ---------------------------------------------------------------------------

def network_probe(timeout: int = 6) -> tuple[bool, str]:
    """快速探测包索引是否可达，避免断网时让用户干等好几分钟。"""
    last = ""
    for url in ("https://pypi.tuna.tsinghua.edu.cn/simple/", "https://pypi.org/simple/"):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=timeout) as r:
                if r.status < 500:
                    return True, url
                last = f"HTTP {r.status} @ {url}"
        except Exception as exc:
            last = f"{type(exc).__name__}: {exc} @ {url}"
    return False, last


def install_packages(pkgs: list[str], dry_run: bool = False) -> dict[str, tuple[bool, str]]:
    """逐包安装：一个包失败不影响其它包。返回 {包名: (是否成功, 日志)}。"""
    results: dict[str, tuple[bool, str]] = {}
    common = [sys.executable, "-m", "pip", "install", "--disable-pip-version-check",
              "--retries", "1", "--timeout", "15"]

    if not dry_run:
        net_ok, net_detail = network_probe()
        if not net_ok:
            for pkg in pkgs:
                cmd = common + [pkg]
                results[pkg] = (False, "\n".join([
                    "网络探测失败：PyPI 与清华镜像均不可达，已跳过实际安装以免长时间等待。",
                    "  " + net_detail,
                    "联网后重新双击『一键安装依赖.bat』，或手动执行：",
                    "  " + " ".join(cmd),
                    "  " + " ".join(cmd + ["-i", TSINGHUA_MIRROR]),
                ]))
            return results

    for pkg in pkgs:
        cmd = common + [pkg]
        log: list[str] = []
        if dry_run:
            results[pkg] = (True, "\n".join(["$ " + " ".join(cmd), "[DRY-RUN] 未真正执行"]))
            continue

        # 国内镜像优先，失败再回退默认源
        attempts = [cmd + ["-i", TSINGHUA_MIRROR], cmd]
        done = False
        for i, attempt in enumerate(attempts):
            code, out = run_cmd(attempt, timeout=25)
            log.append("$ " + " ".join(attempt))
            log.append(out[-800:] if out else "(无输出)")
            if code == 0:
                importlib.invalidate_caches()   # 让同进程的后续复检能找到新包
                results[pkg] = (True, "\n".join(log))
                done = True
                break
            if i == 0:
                log.append("镜像源失败，尝试默认源…")
        if done:
            continue
        log.append("自动安装失败，可手动执行（或在管理员权限下重试）：")
        log.append("  " + " ".join(cmd))
        log.append("  " + " ".join(cmd + ["--user"]))
        results[pkg] = (False, "\n".join(log))
    return results


# ---------------------------------------------------------------------------
# 报告
# ---------------------------------------------------------------------------

def build_report(mode: str) -> tuple[list[str], list[str], list[str]]:
    """返回 (报告行, 缺失的 pip 包名, 致命问题列表)。"""
    lines: list[str] = []
    lines.append("=" * 68)
    lines.append("  拾光课表导入工具 · 依赖检测报告")
    lines.append("=" * 68)
    lines.append(f"模式       : {'仅检测' if mode == 'check' else '检测并一键安装'}")
    lines.append(f"Python     : {platform.python_version()}  ({sys.executable})")
    lines.append(f"操作系统   : {platform.system()} {platform.release()}")
    py_ok = sys.version_info >= (3, 10)
    lines.append(f"Python版本 : {'OK（≥3.10）' if py_ok else '过低（需要 3.10+，当前代码用了新语法）'}")

    pip_ok, pip_detail = pip_status()
    lines.append(f"pip        : {'可用' if pip_ok else '不可用'}  {pip_detail}")
    lines.append("")

    fatal: list[str] = []
    missing: list[str] = []
    if not py_ok:
        fatal.append("Python 版本低于 3.10")
    if not pip_ok:
        fatal.append("pip 不可用（无法自动安装）")

    lines.append("-" * 68)
    lines.append("【必需依赖】（缺失会导致工具无法启动）")
    for label, imp, pkg in REQUIRED_PACKAGES:
        ok, detail = module_status(imp)
        lines.append(f"  [{'OK ' if ok else '缺失'}] {label:<26} {detail}")
        if not ok:
            missing.append(pkg)
            fatal.append(f"缺少必需依赖 {label}")

    lines.append("")
    lines.append("【可选依赖】（不装也能处理文字版课表；装了可增强兜底能力）")
    for label, imp, pkg in OPTIONAL_PACKAGES:
        ok, detail = module_status(imp)
        lines.append(f"  [{'OK ' if ok else '缺失'}] {label:<26} {detail}")
        if not ok:
            missing.append(pkg)

    lines.append("")
    lines.append("【工具自身模块完整性】")
    ok_mods, bad_mods = local_modules_status()
    lines.append(f"  可导入 {len(ok_mods)}/{len(LOCAL_MODULES)} 个模块")
    if bad_mods:
        for b in bad_mods:
            lines.append(f"  [缺失] {b}")
        fatal.append("工具模块不完整（可能拷贝文件夹时漏了文件）")
    else:
        lines.append("  " + ", ".join(ok_mods))

    lines.append("")
    lines.append("【系统级 OCR 组件】（无法用 pip 安装，只提示）")
    lv, detail = tesseract_status()
    tag = {"OK": "OK ", "WARN": "注意", "MISSING": "未装"}[lv]
    lines.append(f"  [{tag}] Tesseract-OCR : {detail}")
    if lv != "OK":
        lines.append("        如需 OCR 扫描件：安装 Tesseract-OCR 并勾选 chi_sim 中文语言包，")
        lines.append("        安装后把 tesseract.exe 加入 PATH，再重新运行本检测。")

    lines.append("")
    lines.append("-" * 68)
    req_file = ROOT / "requirements.txt"
    lines.append(f"requirements.txt : {'存在' if req_file.exists() else '缺失'}")
    if not req_file.exists():
        fatal.append("requirements.txt 缺失")
    return lines, missing, fatal


def main() -> int:
    ap = argparse.ArgumentParser(description="拾光课表导入工具：依赖检测与一键安装")
    g = ap.add_mutually_exclusive_group()
    g.add_argument("--check", action="store_true", help="仅检测，不安装（默认）")
    g.add_argument("--install", action="store_true", help="检测并自动安装缺失的 pip 包")
    ap.add_argument("--dry-run", action="store_true", help="只打印将执行的安装命令，不真正安装")
    args = ap.parse_args()
    mode = "install" if args.install else "check"
    # 便于自动化测试双击入口时不真的联网安装
    dry = bool(args.dry_run) or os.environ.get("SGS_DRY_RUN") == "1"

    lines, missing, fatal = build_report(mode)
    if dry:
        lines.insert(3, "模拟运行   : 是（--dry-run / SGS_DRY_RUN，不会真正安装）")

    install_ok = True           # 只表示「必需依赖」是否安装成功
    optional_failed: list[str] = []
    if mode == "install":
        lines.append("")
        lines.append("=" * 68)
        lines.append("  一键安装")
        lines.append("=" * 68)
        if fatal and not missing:
            lines.append("存在非依赖类问题，跳过安装：")
            for f in fatal:
                lines.append("  - " + f)
        elif not missing:
            lines.append("所有 pip 可安装的依赖都已齐全，无需安装。")
        else:
            lines.append("将安装以下缺失包：")
            for p in missing:
                lines.append("  - " + p)
            if fatal:
                lines.append("（注意：还存在非依赖类问题，见下方结论）")
            results = install_packages(missing, dry_run=dry)
            required_names = {pkg for _, _, pkg in REQUIRED_PACKAGES}
            for pkg, (ok, detail) in results.items():
                tag = "必需" if pkg in required_names else "可选"
                lines.append("")
                lines.append(f"[{tag}] {pkg} -> {'安装成功' if ok else '安装失败'}")
                lines.append(detail)
                if not ok and pkg in required_names:
                    install_ok = False
                elif not ok:
                    optional_failed.append(pkg)
            if not dry:
                lines.append("")
                lines.append("安装后复检：")
                for label, imp, pkg in REQUIRED_PACKAGES + OPTIONAL_PACKAGES:
                    good, ver = module_status(imp)
                    lines.append(f"  [{'OK ' if good else '缺失'}] {label:<26} {ver}")

    # 最终结论：非依赖类问题不会因安装而消失；必需依赖安装后需要复检
    non_dep_fatal = [f for f in fatal if not f.startswith("缺少必需依赖")]
    req_missing_after = [label for label, imp, _ in REQUIRED_PACKAGES
                         if not module_status(imp)[0]]
    ready = install_ok and not non_dep_fatal and (not req_missing_after or dry)
    lines.append("")
    lines.append("=" * 68)
    if ready and not dry:
        lines.append("  结论：必需依赖齐全 ✔  可以双击『启动.bat』使用")
    elif ready and dry:
        lines.append("  结论：模拟运行完成 ✔（未真正安装，实际使用请双击『一键安装依赖.bat』）")
    else:
        lines.append("  结论：仍有未解决的问题 ✘  暂不建议启动")
        for f in non_dep_fatal:
            lines.append("    - " + f)
        for label in req_missing_after:
            lines.append(f"    - 缺少必需依赖 {label}")
        if not install_ok:
            lines.append("    - 必需依赖 pip 自动安装失败，请按上方手动命令重试")
    if optional_failed:
        lines.append("  提示：以下可选依赖未装上，不影响文字版课表正常使用：")
        for p in optional_failed:
            lines.append("    - " + p)
        lines.append("        联网后重新双击『一键安装依赖.bat』，或按上方命令手动安装。")
    lines.append(f"  报告已保存: {REPORT_PATH}")
    lines.append("=" * 68)

    text = "\n".join(lines) + "\n"
    print(text)
    try:
        REPORT_PATH.write_text(text, encoding="utf-8")
    except Exception as exc:
        print(f"[WARN] 报告写入失败: {exc}")
    return 0 if ready else 1


if __name__ == "__main__":
    raise SystemExit(main())
