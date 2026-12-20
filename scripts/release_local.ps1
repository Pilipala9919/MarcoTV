# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
<#
.SYNOPSIS
  One-click local official-signing release helper for MarcoTV (Standard + Restricted)
  on Windows.
.DESCRIPTION
  Pulls main, builds officially signed Standard and Restricted APKs with
  MARCOTV_RELEASE=1 (verifying the official signer fingerprint), runs package.py,
  creates a 72-hour delayed Draft GitHub Release with clean release notes, and
  triggers mtv/sync-release.yml for immediate website & netdisk sync.
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\release_local.ps1
#>
[CmdletBinding()]
param(
  [int]$DelayHours = 72,
  [switch]$SkipPull,
  [switch]$SkipSync,
  [switch]$ManualOnlyOta
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $RepoRoot

function Invoke-NativeCapture {
  param(
    [Parameter(Mandatory = $true)][string]$Exe,
    [Parameter(Mandatory = $true)][string[]]$CmdArgs
  )
  # Windows PowerShell 5.1 turns redirected native stderr into a terminating
  # NativeCommandError when $ErrorActionPreference is "Stop". Temporarily switch
  # to "Continue" and rely strictly on $LASTEXITCODE.
  $prevEap = $ErrorActionPreference
  $ErrorActionPreference = "Continue"
  try {
    $global:LASTEXITCODE = 0
    $raw = & $Exe @CmdArgs 2>&1
    $code = $LASTEXITCODE
  } finally {
    $ErrorActionPreference = $prevEap
  }
  $lines = @()
  foreach ($item in @($raw)) {
    if ($null -ne $item) { $lines += $item.ToString() }
  }
  return [pscustomobject]@{
    ExitCode = $code
    Output   = ($lines -join "`n").Trim()
  }
}

function Invoke-Checked {
  param(
    [Parameter(Mandatory = $true)][string]$Exe,
    [Parameter(Mandatory = $true)][string[]]$CmdArgs
  )
  Write-Host ">> $Exe $($CmdArgs -join ' ')" -ForegroundColor Cyan
  $prevEap = $ErrorActionPreference
  $ErrorActionPreference = "Continue"
  try {
    $global:LASTEXITCODE = 0
    & $Exe @CmdArgs
    $code = $LASTEXITCODE
  } finally {
    $ErrorActionPreference = $prevEap
  }
  if ($code -ne 0) {
    throw "Command failed with exit code ${code}: $Exe $($CmdArgs -join ' ')"
  }
}

function Test-GhReleaseExists {
  param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [Parameter(Mandatory = $true)][string]$Repo
  )
  $res = Invoke-NativeCapture -Exe "gh" -CmdArgs @("release", "view", $Tag, "-R", $Repo, "--json", "tagName")
  if ($res.ExitCode -eq 0) {
    return $true
  }
  if ($res.Output -match "not found|404") {
    return $false
  }
  throw "Failed to check existing GitHub release $Tag on ${Repo}: $($res.Output)"
}

function Resolve-PythonCommand {
  if (Get-Command "python" -ErrorAction SilentlyContinue) {
    $probe = Invoke-NativeCapture -Exe "python" -CmdArgs @("--version")
    if ($probe.ExitCode -eq 0) {
      return @{ Exe = "python"; PrefixArgs = @("-X", "utf8") }
    }
  }
  if (Get-Command "py" -ErrorAction SilentlyContinue) {
    $probe = Invoke-NativeCapture -Exe "py" -CmdArgs @("-3", "--version")
    if ($probe.ExitCode -eq 0) {
      return @{ Exe = "py"; PrefixArgs = @("-3", "-X", "utf8") }
    }
  }
  throw "Python 3 not found on PATH (tried 'python' and 'py -3')."
}

function Write-Utf8NoBom {
  param([string]$Path, [string]$Content)
  $normalized = $Content -replace "`r`n", "`n"
  $utf8 = New-Object System.Text.UTF8Encoding($false)
  [System.IO.File]::WriteAllText($Path, $normalized, $utf8)
}

$Py = Resolve-PythonCommand
Invoke-Checked -Exe "gh" -CmdArgs @("auth", "status")
if (-not $SkipPull) {
  Invoke-Checked -Exe "git" -CmdArgs @("pull", "--ff-only", "origin", "main")
}

$env:MARCOTV_RELEASE = "1"
$shaRes = Invoke-NativeCapture -Exe "git" -CmdArgs @("rev-parse", "HEAD")
$Sha = $shaRes.Output
if ($shaRes.ExitCode -ne 0 -or $Sha.Length -ne 40) {
  throw "Failed to resolve 40-char git HEAD commit: $Sha"
}

[xml]$manifest = Get-Content -Raw -Encoding UTF8 (Join-Path $RepoRoot "app/src/main/AndroidManifest.xml")
$nsUri = "http://schemas.android.com/apk/res/android"
$version = $manifest.manifest.GetAttribute("versionName", $nsUri)
if (-not $version) { throw "Failed to read versionName from AndroidManifest.xml" }

$tag = "v$version"
$title = "Marco TV $version · Pilipala"

if (Test-GhReleaseExists -Tag $tag -Repo "Pilipala9919/MarcoTV") {
  throw "Release $tag already exists on Pilipala9919/MarcoTV; refusing to overwrite."
}

Write-Host "`n=== Building officially signed Marco TV $version (Standard + Restricted) ===" -ForegroundColor Green
Invoke-Checked -Exe $Py.Exe -CmdArgs ($Py.PrefixArgs + @("scripts/build.py", "--release"))
Invoke-Checked -Exe $Py.Exe -CmdArgs ($Py.PrefixArgs + @("scripts/build.py", "--restricted", "--release"))
Invoke-Checked -Exe $Py.Exe -CmdArgs ($Py.PrefixArgs + @("scripts/package.py"))

$DistDir = Join-Path $RepoRoot "dist"
$stdApk = Join-Path $DistDir "MarcoTV-$version.apk"
$stdSha = "$stdApk.sha256"
$resApk = Join-Path $DistDir "MarcoTV-$version-Restricted.apk"
$resSha = "$resApk.sha256"
$srcZip = Join-Path $DistDir "MarcoTV-$version-source-and-apk.zip"
foreach ($f in @($stdApk, $stdSha, $resApk, $resSha, $srcZip)) {
  if (-not (Test-Path $f)) { throw "Missing expected build artifact: $f" }
}

# Extract "## <version> 更新要点" bullets from README.md if present
$readmeLines = Get-Content -Encoding UTF8 (Join-Path $RepoRoot "README.md")
$sectionBullets = @()
$inSection = $false
foreach ($line in @($readmeLines)) {
  if ($line -match "^##\s+$([regex]::Escape($version))\s+更新要点") {
    $inSection = $true
    continue
  }
  if ($inSection) {
    if ($line -match "^##\s+") { break }
    $sectionBullets += $line
  }
}
$summaryBody = ($sectionBullets -join "`n").Trim()
if (-not $summaryBody) {
  $summaryBody = "- 切换全新双通道 OTA 升级架构并优化版本更新与运行稳定性。"
}

$DueUtc = (Get-Date).ToUniversalTime().AddHours($DelayHours).ToString("yyyy-MM-ddTHH:mm:ssZ")
$useManualMarker = $ManualOnlyOta.IsPresent -or ($version -eq "0.26.1")
$markers = @()
if ($DelayHours -gt 0) { $markers += "<!-- publish-after: $DueUtc -->" }
if ($useManualMarker) { $markers += "<!-- manual-only-ota -->" }
$markerBlock = if ($markers.Count -gt 0) { ($markers -join "`n") + "`n`n" } else { "" }

$notesText = @"
> 官网首发下载（夸克 / 百度网盘）：https://marco.pilipala9919.com/tv/ —— GitHub 延迟 72 小时同步公开，国内下载认准官网，完全免费。

${markerBlock}Marco TV $version · 更新说明

$summaryBody

标准版与受限系统兼容版均适用于 Android 6.0 及以上，请选择与当前安装一致的版本。本软件免费开源，如果你付费购买了本软件，请尽快向购买平台申请退款。
"@

$notesOut = Join-Path $DistDir "marcotv-$tag-release-notes.md"
Write-Utf8NoBom -Path $notesOut -Content $notesText

Write-Host "`n=== Uploading 72h Draft Release $tag to Pilipala9919/MarcoTV ===" -ForegroundColor Green
Invoke-Checked -Exe "gh" -CmdArgs @(
  "release", "create", $tag,
  "-R", "Pilipala9919/MarcoTV",
  "--draft",
  "--target", $Sha,
  "--title", $title,
  "--notes-file", $notesOut,
  $stdApk, $stdSha, $resApk, $resSha, $srcZip
)

if (-not $SkipSync) {
  Write-Host "`n=== Triggering mtv sync-release.yml ===" -ForegroundColor Green
  Invoke-Checked -Exe "gh" -CmdArgs @("workflow", "run", "sync-release.yml", "-R", "Pilipala9919/mtv", "--ref", "main")
}

Write-Host "`nDONE! Created 72h Draft Release $tag on Pilipala9919/MarcoTV" -ForegroundColor Green
Write-Host "Publish-after (UTC): $DueUtc" -ForegroundColor Green
