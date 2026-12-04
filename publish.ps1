# Dijalankan dari Android Studio: Tools -> External Tools -> Publish Update to GitHub
# Fungsi: naikkan versi, commit, push ke GitHub. GitHub Actions yang akan build &
# membuat Release otomatis (tidak perlu buat tag manual).

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

$versionFile = Join-Path $root "app\version.properties"
$props = @{}
foreach ($line in Get-Content $versionFile) {
    if ($line -match '^\s*([A-Z_]+)\s*=\s*(.*)$') {
        $props[$Matches[1]] = $Matches[2].Trim()
    }
}

$code = [int]$props["VERSION_CODE"] + 1

$parts = $props["VERSION_NAME"].Split(".")
if ($parts.Count -eq 0) { $parts = @("1", "0", "0") }
$last = [int]$parts[$parts.Count - 1] + 1
$parts[$parts.Count - 1] = "$last"
$name = $parts -join "."

# -Encoding ascii = tanpa BOM; BOM membuat Properties.load Java gagal membaca
# key pertama (VERSION_CODE jadi null -> build CI gagal).
Set-Content -Path $versionFile -Value @("VERSION_CODE=$code", "VERSION_NAME=$name") -Encoding ascii

Write-Host "Versi baru: v$code ($name)" -ForegroundColor Cyan

& git add -A
if ($LASTEXITCODE -ne 0) { throw "git add gagal" }

& git commit -m "Release v$code ($name)" -q
if ($LASTEXITCODE -ne 0) { throw "git commit gagal" }

& git push origin main
if ($LASTEXITCODE -ne 0) { throw "git push gagal. Pastikan sudah login ke GitHub (Git Credential Manager)." }

Write-Host "Berhasil dipush. GitHub Actions akan membuat Release v$code." -ForegroundColor Green
