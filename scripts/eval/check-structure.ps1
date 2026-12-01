$ErrorActionPreference = 'Stop'
$root = if ($PSScriptRoot) { Split-Path -Parent (Split-Path -Parent $PSScriptRoot) } else { (Get-Location).Path }
Set-Location $root

$checks = @(
    @{ id='B01'; appId='485034077134876672'; items=@(@{n='头像';p='avatar|<img'}, @{n='简介';p='简介|about|个人介绍'}, @{n='项目经历';p='项目|project'}, @{n='联系方式';p='contact|联系|邮箱|email'}) },
    @{ id='B02'; appId='485035644747608064'; items=@(@{n='功能点';p='功能|feature'}, @{n='试用入口';p='试用|trial|<button|btn'}, @{n='页尾';p='footer|页脚|版权|copyright'}) },
    @{ id='B03'; appId='485035737198456832'; items=@(@{n='倒计时逻辑';p='setInterval|countdown|倒计时'}, @{n='开始时间';p='开始|start'}, @{n='剩余天数';p='剩余|天|days'}) },
    @{ id='B04'; appId='485035819331317760'; items=@(@{n='输入区';p='<input'}, @{n='新增';p='新增|添加|addEventListener'}, @{n='完成状态';p='完成|done|checkbox|checked'}, @{n='删除';p='删除|delete|remove'}) },
    @{ id='B05'; appId='485035917230567424'; items=@(@{n='收入';p='收入|income'}, @{n='支出';p='支出|expense'}, @{n='分类';p='分类|category'}, @{n='汇总';p='合计|结余|总计|total'}) },
    @{ id='B06'; appId='485036040559882240'; items=@(@{n='题型控件';p='radio|checkbox|<select|textarea'}, @{n='提交';p='提交|submit'}, @{n='结果视图';p='结果|result'}) },
    @{ id='B07'; appId='485036182918754304'; items=@(@{n='图书列表';p='图书|book'}, @{n='借阅';p='借阅|borrow'}, @{n='归还';p='归还|return'}, @{n='状态';p='状态|status'}) },
    @{ id='B08'; appId='485036282608971776'; items=@(@{n='必填校验';p='required|必填|不能为空'}, @{n='分页';p='分页|page|pageSize'}, @{n='名单';p='名单|报名|list'}) },
    @{ id='B10'; appId='485036463303782400'; items=@(@{n='导航';p='nav|导航'}, @{n='主内容';p='<main|<section|hero'}, @{n='页尾';p='footer|页脚|版权|copyright'}) }
)

$rows = @()
foreach ($c in $checks) {
    $file = "tmp\code_output\html_$($c.appId)\index.html"
    if (-not (Test-Path $file)) { $rows += [pscustomobject]@{ case=$c.id; hit='缺失文件'; total=$c.items.Count; rate='0%' }; continue }
    $html = [System.IO.File]::ReadAllText((Resolve-Path $file))
    $hit = 0
    $missed = @()
    foreach ($it in $c.items) {
        if ($html -match $it.p) { $hit++ } else { $missed += $it.n }
    }
    $rate = '{0}/{1}' -f $hit, $c.items.Count
    $rows += [pscustomobject]@{ case=$c.id; hit=$hit; total=$c.items.Count; rate=$rate; missed=($missed -join ',') }
}
$rows | Format-Table -AutoSize | Out-String -Width 120
