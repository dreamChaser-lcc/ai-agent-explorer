<#
.SYNOPSIS
  L8 标签域真实 HTTP 并发压测脚本（Windows PowerShell 5.1 兼容，无需安装 JMeter/wrk）。

.EXAMPLE
  cd backend
  .\scripts\l8-tag-benchmark.ps1 -BaseUrl "http://localhost:8080" -TotalRequests 100 -Concurrency 10
#>
param(
    [string]$BaseUrl = "http://localhost:8080",
    [int]$TotalRequests = 100,
    [int]$Concurrency = 10
)

Write-Host "=== L8 标签域并发读压测（GET /api/tags/{id}，验证 Redis 缓存吞吐与延迟） ===" -ForegroundColor Cyan

# 第 1 步：创建一个压测用标签并预热 Redis 缓存
$tagName = "bench_" + ([guid]::NewGuid().ToString().Substring(0, 8))
$created = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/tags" `
    -ContentType "application/json" `
    -Body (@{ name = $tagName; description = "L8 压测目标" } | ConvertTo-Json)
$targetUrl = "$BaseUrl/api/tags/$($created.id)"
# 预热一次，确保数据进入真实 Redis
Invoke-RestMethod -Uri $targetUrl | Out-Null
Write-Host "压测目标: $targetUrl | 总请求: $TotalRequests | 并发数: $Concurrency" -ForegroundColor Yellow

# 第 2 步：按并发批分发 PowerShell Job，收集每个请求的状态码与耗时（ms）
$perWorker = [Math]::Ceiling($TotalRequests / $Concurrency)
$swTotal = [System.Diagnostics.Stopwatch]::StartNew()
$jobs = @()
for ($w = 0; $w -lt $Concurrency; $w++) {
    $jobs += Start-Job -ScriptBlock {
        param($url, $count)
        $results = @()
        for ($i = 0; $i -lt $count; $i++) {
            $sw = [System.Diagnostics.Stopwatch]::StartNew()
            $code = 0
            try {
                $resp = Invoke-WebRequest -Uri $url -UseBasicParsing
                $code = [int]$resp.StatusCode
            } catch {
                if ($_.Exception.Response) {
                    $code = [int]$_.Exception.Response.StatusCode.value__
                } else {
                    $code = 599
                }
            }
            $sw.Stop()
            $results += [PSCustomObject]@{ Status = $code; LatencyMs = $sw.ElapsedMilliseconds }
        }
        return $results
    } -ArgumentList $targetUrl, $perWorker
}

$all = $jobs | Wait-Job | Receive-Job
$jobs | Remove-Job
$swTotal.Stop()

# 第 3 步：统计状态码分布、QPS 与 P50 / P95 / P99 分位延迟
$sorted = $all | Sort-Object LatencyMs
$n = $sorted.Count
$p50 = $sorted[[Math]::Min($n - 1, [int]($n * 0.50))].LatencyMs
$p95 = $sorted[[Math]::Min($n - 1, [int]($n * 0.95))].LatencyMs
$p99 = $sorted[[Math]::Min($n - 1, [int]($n * 0.99))].LatencyMs
$avg = [Math]::Round(($sorted | Measure-Object LatencyMs -Average).Average, 2)
$qps = [Math]::Round($n / [Math]::Max($swTotal.Elapsed.TotalSeconds, 0.001), 2)

Write-Host "`n--- 压测报告摘要 ---" -ForegroundColor Green
Write-Host "实际请求数 : $n"
Write-Host "总耗时     : $([Math]::Round($swTotal.Elapsed.TotalSeconds, 2)) s"
Write-Host "吞吐 (QPS) : $qps req/s"
Write-Host "延迟 (ms)  : Avg=${avg}ms | P50=${p50}ms | P95=${p95}ms | P99=${p99}ms"
Write-Host "状态码分布 :"
$all | Group-Object Status | ForEach-Object { Write-Host "  HTTP $($_.Name) : $($_.Count) 次" }

# 第 4 步：清理压测临时标签
Invoke-RestMethod -Method Delete -Uri $targetUrl | Out-Null
Write-Host "`n已清理压测临时标签 $tagName。" -ForegroundColor DarkGray
