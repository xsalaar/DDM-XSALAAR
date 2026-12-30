# Cuts a DDM release: checks everything, pushes main, pushes the version tag.
# GitHub Actions then builds, signs and publishes the release (APKs + checksums + notes).
#
#   .\release.ps1            release the version in app/build.gradle.kts
#   .\release.ps1 -DryRun    only check, change nothing
#
# Before running: bump versionCode + versionName, write RELEASE-NOTES-<version>.md, commit.

param([switch]$DryRun)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

function Stop-Release([string]$msg) { Write-Host "STOP: $msg" -ForegroundColor Red; exit 1 }

$gradle = Get-Content 'app/build.gradle.kts' -Raw
$version = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
$code = [regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value
if (-not $version) { Stop-Release 'versionName not found in app/build.gradle.kts' }
$tag = "v$version"
Write-Host "Releasing DDM $version (versionCode $code) as $tag" -ForegroundColor Cyan

if (-not (Test-Path "RELEASE-NOTES-$version.md")) { Stop-Release "RELEASE-NOTES-$version.md is missing." }

git fetch origin --tags --quiet
if ($LASTEXITCODE -ne 0) { Stop-Release 'git fetch failed (network or login).' }

$branch = (git rev-parse --abbrev-ref HEAD).Trim()
if ($branch -ne 'main') { Stop-Release "You are on '$branch'. Switch to main first." }

$dirty = git status --porcelain
if ($dirty) { Stop-Release "Uncommitted changes:`n$dirty`nCommit them first (git add -A; git commit -m '...')." }

if (git tag --list $tag) { Stop-Release "Tag $tag already exists. Bump the version for a new release." }
if (git ls-remote --tags origin "refs/tags/$tag") { Stop-Release "Tag $tag already exists on GitHub." }

$behind = (git rev-list --count 'HEAD..origin/main').Trim()
if ([int]$behind -gt 0) { Stop-Release "GitHub has $behind commit(s) you don't. Run: git pull --rebase" }

# The release key must be in the repository secrets, or the workflow refuses to publish.
$secrets = (gh secret list 2>$null) -join "`n"
if ($secrets -notmatch 'DDM_KEYSTORE_BASE64') { Stop-Release 'Secret DDM_KEYSTORE_BASE64 is not set on the repository (see README, Build it yourself).' }

if ($DryRun) { Write-Host 'Dry run: all checks passed. Nothing was pushed.' -ForegroundColor Green; exit 0 }

git push origin main
if ($LASTEXITCODE -ne 0) { Stop-Release 'Pushing main failed.' }
git tag -a $tag -m "DDM $version"
git push origin $tag
if ($LASTEXITCODE -ne 0) { Stop-Release "Pushing tag $tag failed. Remove it with: git tag -d $tag" }

Write-Host "Pushed $tag. GitHub is building the release now (about 10-15 minutes):" -ForegroundColor Green
Write-Host '  https://github.com/officialdedsec/ddm-android/actions'
Write-Host '  https://github.com/officialdedsec/ddm-android/releases'
