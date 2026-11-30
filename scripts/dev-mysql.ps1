# 本地开发用 MySQL 实例管理脚本
# 特点：不使用 Windows 服务、不需要管理员权限，数据目录独立于系统自带的 MySQL
#
# 用法：
#   启动： powershell -ExecutionPolicy Bypass -File scripts\dev-mysql.ps1 start
#   停止： powershell -ExecutionPolicy Bypass -File scripts\dev-mysql.ps1 stop
#   状态： powershell -ExecutionPolicy Bypass -File scripts\dev-mysql.ps1 status
#
# 连接信息：127.0.0.1:3306  root / 123456  库名 yu_ai_code_mother

param([string]$Action = "start")

# 兼容 Windows PowerShell 5.1 控制台的中文输出
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$basedir = "C:\Program Files\MySQL\MySQL Server 8.0"
$mysqld = Join-Path $basedir "bin\mysqld.exe"
$mysqladmin = Join-Path $basedir "bin\mysqladmin.exe"
$datadir = "C:\Users\akiba\mysql-aki-data"
$logFile = "C:\Users\akiba\mysql-aki-err.log"

function Test-Port {
    return Test-NetConnection -ComputerName 127.0.0.1 -Port 3306 -WarningAction SilentlyContinue -InformationLevel Quiet
}

switch ($Action) {
    "start" {
        if (Test-Port) {
            Write-Output "3306 已在监听，无需重复启动"
            exit 0
        }
        if (-not (Test-Path $datadir)) {
            Write-Output "数据目录不存在：$datadir，请先初始化（mysqld --initialize-insecure）"
            exit 1
        }
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $mysqld
        $psi.Arguments = "--datadir=`"$datadir`" --basedir=`"$basedir`" --port=3306 --bind-address=127.0.0.1 --mysqlx=0 --log-error=`"$logFile`""
        $psi.UseShellExecute = $false
        $psi.CreateNoWindow = $true
        $psi.WorkingDirectory = $basedir
        $proc = [System.Diagnostics.Process]::Start($psi)
        Write-Output "已启动 mysqld，PID=$($proc.Id)，等待就绪..."
        for ($i = 0; $i -lt 30; $i++) {
            Start-Sleep -Milliseconds 800
            if (Test-Port) { Write-Output "就绪（约 $([math]::Round($i * 0.8, 1)) 秒）"; exit 0 }
        }
        Write-Output "启动超时，请查看 $logFile"
        exit 1
    }
    "stop" {
        if (-not (Test-Port)) { Write-Output "3306 未在监听，无需停止"; exit 0 }
        & $mysqladmin --host=127.0.0.1 --port=3306 --user=root --password=123456 shutdown 2>$null
        Start-Sleep -Seconds 2
        if (Test-Port) { Write-Output "停止失败，请手动检查 mysqld 进程" } else { Write-Output "已停止" }
    }
    "status" {
        if (Test-Port) { Write-Output "运行中（127.0.0.1:3306）" } else { Write-Output "未运行" }
    }
    default { Write-Output "未知操作：$Action，可用 start / stop / status" }
}
