param([string[]]$Only = @(), [int]$MaxSeconds = 300)

$ErrorActionPreference = 'Stop'
$root = if ($PSScriptRoot) { Split-Path -Parent (Split-Path -Parent $PSScriptRoot) } else { (Get-Location).Path }
Set-Location $root

$cases = @(
    @{ id = 'B01'; prompt = '给我做个个人主页，放头像、简介和项目经历。' },
    @{ id = 'B02'; prompt = '我想给新产品做个落地页，突出功能和试用入口。' },
    @{ id = 'B03'; prompt = '做一个活动倒计时页，能显示开始时间和剩余天数。' },
    @{ id = 'B04'; prompt = '帮我做个待办清单，能新增、完成和删除任务。' },
    @{ id = 'B05'; prompt = '给我做个简单记账本，能记收入支出并看分类。' },
    @{ id = 'B06'; prompt = '想做个问卷收集页，提交后能看到填写结果。' },
    @{ id = 'B07'; prompt = '帮我做个图书管理页面，可以登记借阅和归还。' },
    @{ id = 'B08'; prompt = '做个活动报名系统，提交前检查必填项，还能翻页看名单。' },
    @{ id = 'B09'; prompt = '帮我做个订单查询页，能校验订单号并分页浏览结果。' },
    @{ id = 'B10'; prompt = '做个好看的官网' }
)

if ($Only.Count -gt 0) { $cases = $cases | Where-Object { $Only -contains $_.id } }

New-Item -ItemType Directory -Force -Path 'tmp\eval' | Out-Null
$rows = @()

foreach ($c in $cases) {
    $id = $c.id
    $prompt = $c.prompt
    '{0} 开始：{1}' -f $id, $prompt

    $body = @{ initPrompt = $prompt } | ConvertTo-Json -Compress
    $addRaw = curl.exe -s -b tmp\cookies.txt -X POST 'http://localhost:8123/api/app/add' -H 'Content-Type: application/json' --data-binary $body
    $addObj = $addRaw | ConvertFrom-Json
    if ($addObj.code -ne 0) { '{0} 创建应用失败：{1}' -f $id, $addRaw; continue }
    $appId = [string]$addObj.data

    $logBefore = (Get-Content 'tmp\boot.log').Count
    $msg = [uri]::EscapeDataString($prompt)
    $sw = [Diagnostics.Stopwatch]::StartNew()
    curl.exe -s -N -b tmp\cookies.txt "http://localhost:8123/api/app/chat/gen/code?appId=$appId&message=$msg" --max-time $MaxSeconds > "tmp\eval\$id.sse"
    $sw.Stop()

    $ssePath = "tmp\eval\$id.sse"
    $sseBytes = (Get-Item $ssePath).Length
    $chunks = (Select-String -Path $ssePath -Pattern 'data:\{"d"' -AllMatches).Count
    $hasDone = [bool](Select-String -Path $ssePath -Pattern 'event:done' -Quiet)
    $hasErr = [bool](Select-String -Path $ssePath -Pattern 'business-error' -Quiet)
    $hasTimeout = [bool](Select-String -Path $ssePath -Pattern 'AI回复失败' -Quiet)

    $dirs = @(Get-ChildItem 'tmp\code_output' -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -like "*_$appId" })
    $genType = if ($dirs.Count -gt 0) { ($dirs[0].Name -split '_')[0] } else { 'none' }
    $files = if ($dirs.Count -gt 0) { @(Get-ChildItem $dirs[0].FullName -Recurse -File) } else { @() }
    $fileCount = $files.Count
    $totalBytes = ($files | Measure-Object -Property Length -Sum).Sum
    if (-not $totalBytes) { $totalBytes = 0 }

    $newLog = @(Get-Content 'tmp\boot.log' | Select-Object -Skip $logBefore)
    $qcFail = @($newLog | Select-String -Pattern '是否通过: false').Count
    $qcPass = @($newLog | Select-String -Pattern '是否通过: true').Count

    $rows += [pscustomobject]@{
        case      = $id
        appId     = $appId
        type      = $genType
        seconds   = [math]::Round($sw.Elapsed.TotalSeconds, 1)
        sseKB     = [math]::Round($sseBytes / 1KB, 1)
        chunks    = $chunks
        done      = $hasDone
        error     = $hasErr
        files     = $fileCount
        outKB     = [math]::Round($totalBytes / 1KB, 1)
        qcFail    = $qcFail
        qcPass    = $qcPass
    }

    '{0} 完成：{1}s {2} {3}文件 {4}KB done={5} err={6}' -f $id, $rows[-1].seconds, $genType, $fileCount, $rows[-1].outKB, $hasDone, $hasErr
}

$rows | Export-Csv 'tmp\eval\results.csv' -NoTypeInformation -Encoding UTF8
'--- 汇总 ---'
$rows | Format-Table -AutoSize | Out-String -Width 200
