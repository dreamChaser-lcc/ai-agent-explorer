<#
.SYNOPSIS
    多 Agent 项目级 Skills 单一真相源同步脚本（.agents/skills -> .codebuddy/skills & .trae/skills）。
.DESCRIPTION
    本仓库将 .agents/skills/<skill-name>/ 作为项目级自定义 Skill 的唯一真相源（Single Source of Truth）。
    每次新建或升级 Skill（例如更新 project-docs-standard 的版本与 Changelog）后，运行本脚本即可一键同步到
    CodeBuddy（.codebuddy/skills）与 Trae（.trae/skills），避免多端维护漂移。

    注意：本脚本只同步 .agents/skills/ 中存在的同名子目录，不会删除各 Agent 目录里自带的其他技能（如 openspec-*）。
.PARAMETER Check
    仅校验各目标 Agent 目录与主源是否一致，不做写入；若发现差异则返回非 0 退出码（可用于 CI 或提交前自查）。
.EXAMPLE
    .\scripts\sync-agent-skills.ps1
.EXAMPLE
    .\scripts\sync-agent-skills.ps1 -Check
#>
param(
    [switch]$Check
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$sourceRoot = Join-Path $repoRoot ".agents\skills"
$targetRoots = @(
    (Join-Path $repoRoot ".codebuddy\skills"),
    (Join-Path $repoRoot ".trae\skills")
)

if (-not (Test-Path $sourceRoot)) {
    Write-Host "✗ 未找到主源目录：$sourceRoot" -ForegroundColor Red
    exit 1
}

$skillDirs = Get-ChildItem -Path $sourceRoot -Directory
if (-not $skillDirs) {
    Write-Host "ℹ️ .agents/skills 下暂无可同步的自定义 Skill。" -ForegroundColor Yellow
    exit 0
}

$driftCount = 0

foreach ($skillDir in $skillDirs) {
    $skillName = $skillDir.Name
    $sourceFiles = Get-ChildItem -Path $skillDir.FullName -File -Recurse

    foreach ($targetRoot in $targetRoots) {
        $targetSkillDir = Join-Path $targetRoot $skillName

        foreach ($srcFile in $sourceFiles) {
            $relPath = $srcFile.FullName.Substring($skillDir.FullName.Length).TrimStart('\', '/')
            $dstFile = Join-Path $targetSkillDir $relPath

            $needsSync = $false
            if (-not (Test-Path $dstFile)) {
                $needsSync = $true
            } else {
                $srcHash = (Get-FileHash -Path $srcFile.FullName -Algorithm SHA256).Hash
                $dstHash = (Get-FileHash -Path $dstFile -Algorithm SHA256).Hash
                if ($srcHash -ne $dstHash) {
                    $needsSync = $true
                }
            }

            if ($needsSync) {
                if ($Check) {
                    Write-Host "⚠️ 检测到未同步差异：$dstFile" -ForegroundColor Yellow
                    $driftCount++
                } else {
                    $dstParent = Split-Path -Parent $dstFile
                    if (-not (Test-Path $dstParent)) {
                        New-Item -ItemType Directory -Path $dstParent -Force | Out-Null
                    }
                    Copy-Item -Path $srcFile.FullName -Destination $dstFile -Force
                    Write-Host "✓ 已同步 [$skillName] -> $dstFile" -ForegroundColor Green
                }
            }
        }
    }
}

if ($Check) {
    if ($driftCount -gt 0) {
        Write-Host "✗ 发现 $driftCount 处未同步文件，请运行 .\scripts\sync-agent-skills.ps1 进行同步。" -ForegroundColor Red
        exit 1
    }
    Write-Host "✓ 所有 Agent 目录（.agents / .codebuddy / .trae）Skill 完全一致。" -ForegroundColor Green
    exit 0
}

Write-Host "✓ 同步完成（共处理 $($skillDirs.Count) 个项目级 Skill）。" -ForegroundColor Cyan
