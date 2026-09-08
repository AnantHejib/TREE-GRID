param(
    [int]$PollSeconds = 30
)

$ErrorActionPreference = 'Stop'
$scriptRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = (Resolve-Path (Join-Path $scriptRoot '..\..')).Path
$downloadRoot = Join-Path $scriptRoot 'downloads'
$archive = Join-Path $downloadRoot 'all_datas_complete.zip'
$sourceRoot = Join-Path $scriptRoot 'source_full'
$datasetRoot = Join-Path $sourceRoot 'all_datas'
$python = Join-Path $scriptRoot '.venv\Scripts\python.exe'
$measurements = Join-Path $scriptRoot 'measurements.csv'
$totalBytes = 3976760863L
$partCount = 8
$chunkBytes = [long][Math]::Ceiling($totalBytes / $partCount)
$expectedHash = '5e89a038fa618cf58bad701bc90ee7ecc256493489c1292fd40709230a44c8e2'
$deadline = (Get-Date).AddHours(24)

Write-Output "Waiting for $partCount dataset chunks..."
while ($true) {
    $complete = $true
    $received = 0L
    for ($index = 0; $index -lt $partCount; $index++) {
        $part = Join-Path $downloadRoot ('all_datas.part{0:D2}' -f $index)
        $expected = [long]([Math]::Min($totalBytes, ($index + 1) * $chunkBytes) - $index * $chunkBytes)
        if (-not (Test-Path -LiteralPath $part)) {
            $complete = $false
            continue
        }
        $actual = (Get-Item -LiteralPath $part).Length
        $received += $actual
        if ($actual -ne $expected) {
            $complete = $false
        }
    }
    Write-Output ('Dataset download: {0:N1}% ({1:N1}/{2:N1} MB)' -f (100 * $received / $totalBytes), ($received / 1MB), ($totalBytes / 1MB))
    if ($complete) { break }
    if ((Get-Date) -gt $deadline) { throw 'Dataset download did not finish within 24 hours.' }
    $downloaders = @(Get-Process curl -ErrorAction SilentlyContinue)
    if ($downloaders.Count -eq 0) { throw 'Dataset downloaders stopped before all chunks completed.' }
    Start-Sleep -Seconds $PollSeconds
}

Write-Output 'Combining dataset chunks...'
$output = [System.IO.File]::Open($archive, [System.IO.FileMode]::Create, [System.IO.FileAccess]::Write)
try {
    for ($index = 0; $index -lt $partCount; $index++) {
        $part = Join-Path $downloadRoot ('all_datas.part{0:D2}' -f $index)
        $input = [System.IO.File]::OpenRead($part)
        try { $input.CopyTo($output) } finally { $input.Dispose() }
    }
} finally {
    $output.Dispose()
}

$actualHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $archive).Hash.ToLowerInvariant()
if ($actualHash -ne $expectedHash) {
    throw "Dataset SHA256 mismatch: $actualHash"
}
Write-Output 'Dataset archive SHA256 verified.'

if (-not (Test-Path -LiteralPath $datasetRoot)) {
    Expand-Archive -LiteralPath $archive -DestinationPath $sourceRoot
}

if (-not (Test-Path -LiteralPath $python)) {
    throw "Training environment is missing: $python"
}
& $python -c 'import torch; assert torch.cuda.is_available(), "CUDA-enabled PyTorch is required"; print(torch.cuda.get_device_name(0))'
if ($LASTEXITCODE -ne 0) { throw 'CUDA verification failed.' }

& $python -m pip install -r (Join-Path $scriptRoot 'requirements.txt')
if ($LASTEXITCODE -ne 0) { throw 'Training dependency installation failed.' }
if (-not (Test-Path -LiteralPath (Join-Path $datasetRoot 'images\train')) -or
    -not (Test-Path -LiteralPath (Join-Path $datasetRoot 'labels\train'))) {
    throw "Extracted dataset is not a YOLO segmentation dataset: $datasetRoot"
}
if (-not (Test-Path -LiteralPath $measurements)) {
    throw "Tape-measured DBH metadata is required before deployment training. Copy measurements.example.csv to measurements.csv and enter real camera, distance, and DBH values."
}
& $python (Join-Path $scriptRoot 'train_export.py') --data (Join-Path $scriptRoot 'dataset.yaml') --device 0 --batch 4 --measurements $measurements
if ($LASTEXITCODE -ne 0) { throw 'Training, validation, or export failed.' }

Push-Location $repoRoot
try {
    & .\gradlew.bat testDebugUnitTest assembleDebug
    if ($LASTEXITCODE -ne 0) { throw 'Android verification build failed.' }
} finally {
    Pop-Location
}

$model = Join-Path $repoRoot 'app\src\main\assets\yolo11s_trunk_seg.tflite'
$apk = Join-Path $repoRoot 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path -LiteralPath $model) -or -not (Test-Path -LiteralPath $apk)) {
    throw 'Expected model or APK is missing after a successful pipeline.'
}
"Completed: $(Get-Date -Format o)`nModel: $model`nAPK: $apk" | Set-Content -Encoding UTF8 (Join-Path $downloadRoot 'pipeline-complete.txt')
Write-Output 'Training pipeline completed successfully.'
