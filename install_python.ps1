# Python 一键安装脚本（供 安装Python.bat 调用；也可被 启动.bat 在缺 Python 时自动触发）
# 逻辑：已检测到可用 Python -> 直接跳过；没有 -> 下载官方安装包静默安装（无需管理员）-> pip 安装 PyMuPDF。
param(
    [switch]$DryRun,        # 只演示流程，不真正下载/安装（用于测试）
    [switch]$AssumeMissing  # 测试用：假装机器上没有 Python，走完整安装流程
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$ver = '3.12.10'
$arch = 'amd64'
if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64') { $arch = 'arm64' }
$installerName = "python-$ver-$arch.exe"
$urls = @(
    "https://registry.npmmirror.com/-/binary/python/$ver/$installerName",   # 国内镜像，通常最快
    "https://www.python.org/ftp/python/$ver/$installerName"                 # 官方源，兜底
)

function Find-Python {
    # 找一个「能跑且有 pip」的 Python（工具的依赖要靠 pip 装）
    $cands = @('python', 'py')
    $dirs = @()
    $dirs += @(Get-ChildItem "$env:LOCALAPPDATA\Programs\Python" -Directory -ErrorAction SilentlyContinue)
    $dirs += @(Get-ChildItem "$env:ProgramFiles\Python*" -Directory -ErrorAction SilentlyContinue)
    $dirs += @(Get-ChildItem "$env:USERPROFILE\.workbuddy\binaries\python\versions" -Directory -ErrorAction SilentlyContinue)
    foreach ($d in $dirs) {
        $p = Join-Path $d.FullName 'python.exe'
        if (Test-Path $p) { $cands += $p }
    }
    foreach ($c in $cands) {
        try {
            $out = & $c -c "import pip; print(1)" 2>$null
            if ($LASTEXITCODE -eq 0 -and "$out".Trim() -eq '1') { return $c }
        } catch { }
    }
    return $null
}

Write-Host ''
Write-Host '  =============================================='
Write-Host '   Python 一键安装（拾光课表导入工具）'
Write-Host '  =============================================='
Write-Host ''

if (-not $AssumeMissing) {
    $py = Find-Python
    if ($py) {
        Write-Host "  已检测到可用的 Python：$py"
        Write-Host '  无需安装，直接双击 启动.bat 即可使用。'
        Write-Host ''
        exit 0
    }
}

Write-Host "  未检测到可用的 Python，开始自动安装 $ver ($arch)…"
Write-Host '  （下载约 25MB，静默安装到你的用户目录，不需要管理员权限）'
Write-Host ''

if ($DryRun) {
    Write-Host "  [DRY-RUN] 将从以下源依次尝试下载："
    $urls | ForEach-Object { Write-Host "      $_" }
    Write-Host "  [DRY-RUN] 静默安装参数：/quiet InstallAllUsers=0 PrependPath=1"
    Write-Host "  [DRY-RUN] 安装后自动执行：pip install PyMuPDF"
    Write-Host ''
    exit 0
}

$tmp = Join-Path $env:TEMP $installerName
$downloaded = $false
foreach ($u in $urls) {
    try {
        Write-Host "  正在下载：$u"
        Invoke-WebRequest -Uri $u -OutFile $tmp -TimeoutSec 900 -UseBasicParsing
        $len = (Get-Item $tmp).Length
        if ($len -gt 10MB) {
            $downloaded = $true
            Write-Host ("  下载完成：" + [Math]::Round($len / 1MB, 1) + " MB")
            break
        }
        Write-Host "  下载的文件不完整（$len 字节），换下一个源…"
    } catch {
        Write-Host "  该源失败：$($_.Exception.Message)"
    }
}
if (-not $downloaded) {
    Write-Host ''
    Write-Host '  所有下载源都失败了。请检查网络后重试，或手动到'
    Write-Host '  https://www.python.org/downloads/ 下载安装（勾选 Add python.exe to PATH）。'
    exit 1
}

Write-Host '  正在静默安装，约 1-3 分钟，请耐心等待…'
$proc = Start-Process -FilePath $tmp -ArgumentList '/quiet', 'InstallAllUsers=0', 'PrependPath=1', 'Include_test=0', 'Include_doc=0', 'Include_dev=0', 'Include_launcher=1' -Wait -PassThru
if ($proc.ExitCode -ne 0) {
    Write-Host "  安装程序返回码 $($proc.ExitCode)，可能未成功，请重启电脑后再试一次。"
    exit 1
}
Remove-Item $tmp -Force -ErrorAction SilentlyContinue

$py = Find-Python
if (-not $py) {
    $guess = Get-ChildItem "$env:LOCALAPPDATA\Programs\Python\Python312\python.exe" -ErrorAction SilentlyContinue
    if ($guess) { $py = $guess.FullName }
}
if (-not $py) {
    Write-Host '  安装完成，但当前窗口还没找到 python.exe（PATH 未刷新）。'
    Write-Host '  请关闭本窗口，重新双击 启动.bat 即可。'
    exit 0
}
Write-Host ''
Write-Host "  Python 安装成功：$py"
Write-Host '  正在安装必需依赖 PyMuPDF…'
& $py -m pip install --disable-pip-version-check PyMuPDF 2>&1 | Out-Null
if ($LASTEXITCODE -eq 0) {
    Write-Host '  PyMuPDF 安装成功 ✔'
} else {
    Write-Host '  PyMuPDF 自动安装失败 —— 请双击「一键安装依赖.bat」补装。'
}
Write-Host ''
Write-Host '  全部完成！请双击 启动.bat 启动工具。'
Write-Host ''
exit 0
