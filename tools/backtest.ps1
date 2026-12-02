# BACK-TEST: chay 31 vu that trong kho mau qua AI, so tong AI voi tien that.
# Cach dung (PowerShell, o thu muc goc project, app dang chay o localhost:8080):
#   .\tools\backtest.ps1                -> chay tat ca 31 vu
#   .\tools\backtest.ps1 -Only REF_30   -> chay 1 vu
# Ket qua ghi vao tools\backtest-results.csv (gui file nay lai de phan tich).
# LUU Y: moi vu = 5 lan goi Gemini (kem ~90 anh mau) -> ton phi API + thoi gian.
# Anh mau cua chinh vu dang test tu dong bi loai khoi kho mau gui cho AI.

param([string]$Only = "")

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$manifest = Get-Content (Join-Path $PSScriptRoot "backtest-cases.json") -Raw | ConvertFrom-Json
$outCsv = Join-Path $PSScriptRoot "backtest-results.csv"
$photoDir = Join-Path $root "storage\reference-damages"

if (-not (Test-Path $outCsv)) {
    "ref,vehicle,realTotalVnd,amountType,aiTotalVnd,errorPct,validationStatus,requiresHumanReview,consensusNote" | Set-Content $outCsv -Encoding UTF8
}

foreach ($case in $manifest) {
    if ($Only -ne "" -and $case.ref -ne $Only) { continue }
    Write-Host "=== $($case.ref) - $($case.vehicle) - tien that: $($case.realTotalVnd) ===" -ForegroundColor Cyan

    $form = @{
        vehicleType     = $case.vehicleType
        brand           = $case.brand
        model           = $case.model
        year            = [string]$case.year
        color           = $case.color
        excludeRefPrefix = $case.ref
    }
    $files = @()
    foreach ($fn in $case.photos) {
        $p = Join-Path $photoDir $fn
        if (Test-Path $p) { $files += Get-Item $p } else { Write-Host "  THIEU ANH: $fn" -ForegroundColor Yellow }
    }
    if ($files.Count -eq 0) { Write-Host "  Bo qua: khong co anh nao." -ForegroundColor Yellow; continue }
    $form["photos"] = $files

    try {
        $res = Invoke-RestMethod -Uri "http://localhost:8080/api/backtest/assess" -Method Post -Form $form
        $ai = [long]$res.totalCompensationVnd
        $real = [long]$case.realTotalVnd
        $err = if ($real -gt 0) { [math]::Round(($ai - $real) * 100.0 / $real, 1) } else { 0 }
        Write-Host "  AI: $ai | Lech: $err% | Trang thai: $($res.validationStatus)"
        $note = ($res.consensusNote -replace '"', '""')
        "$($case.ref),""$($case.vehicle)"",$real,""$($case.amountType)"",$ai,$err,$($res.validationStatus),$($res.requiresHumanReview),""$note""" | Add-Content $outCsv -Encoding UTF8
    } catch {
        Write-Host "  LOI: $($_.Exception.Message)" -ForegroundColor Red
        "$($case.ref),""$($case.vehicle)"",$($case.realTotalVnd),""$($case.amountType)"",,ERROR,,," | Add-Content $outCsv -Encoding UTF8
    }
}
Write-Host "Xong. Ket qua: $outCsv" -ForegroundColor Green
