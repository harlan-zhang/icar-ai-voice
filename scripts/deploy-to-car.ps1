param(
    [string]$Target = "",
    [ValidateSet("0.5b", "1.5b", "none")]
    [string]$LlmSize = "0.5b",
    [switch]$SkipAsr,
    [switch]$SkipApk,
    [switch]$UseHfOrigin
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$ModelsLocalDir = Join-Path $Root "models"
New-Item -ItemType Directory -Force -Path $ModelsLocalDir | Out-Null

$Adb = "D:\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $Adb)) { $Adb = "adb" }

$AdbArgs = @()
if ($Target -ne "") {
    Write-Host "Connecting ADB to $Target ..."
    & $Adb connect $Target
    $AdbArgs = @("-s", $Target)
}

Write-Host "`n=== 1. Car Head Unit Hardware Check ==="
& $Adb @AdbArgs shell "echo 'Android:' `$(getprop ro.build.version.release) 'API:' `$(getprop ro.build.version.sdk) 'ABI:' `$(getprop ro.product.cpu.abi); free -h"

if (-not $SkipApk) {
    $Apk = Join-Path $Root "app\build\outputs\apk\debug\app-debug.apk"
    if (-not (Test-Path $Apk)) {
        throw "APK not found at $Apk. Build first with gradlew assembleDebug."
    }
    Write-Host "`n=== 2. Installing APK & Granting Permissions ==="
    & $Adb @AdbArgs install -r -g $Apk
    & $Adb @AdbArgs shell "dumpsys deviceidle whitelist +com.icar03.localvoice"
    & $Adb @AdbArgs shell "appops set com.icar03.localvoice SYSTEM_ALERT_WINDOW allow"
}

& $Adb @AdbArgs shell "mkdir -p /sdcard/icar-voice/models/asr"

if (-not $SkipAsr) {
    $AsrName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09"
    $AsrTar = Join-Path $ModelsLocalDir "$AsrName.tar.bz2"
    $AsrExtract = Join-Path $ModelsLocalDir $AsrName
    if (-not (Test-Path (Join-Path $AsrExtract "tokens.txt"))) {
        if (-not (Test-Path $AsrTar)) {
            $asrUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$AsrName.tar.bz2"
            Write-Host "`n=== 3. Downloading SenseVoice-Small INT8 (~158MB) ==="
            curl.exe -L --fail --retry 2 -o $AsrTar $asrUrl
        }
        Write-Host "Extracting $AsrTar ..."
        tar -xjf $AsrTar -C $ModelsLocalDir
    }
    Write-Host "`n=== Pushing ASR model to /sdcard/icar-voice/models/asr/ ==="
    & $Adb @AdbArgs push (Join-Path $AsrExtract "model.int8.onnx") "/sdcard/icar-voice/models/asr/model.int8.onnx"
    & $Adb @AdbArgs push (Join-Path $AsrExtract "tokens.txt") "/sdcard/icar-voice/models/asr/tokens.txt"
}

if ($LlmSize -ne "none") {
    $hfHost = if ($UseHfOrigin) { "https://huggingface.co" } else { "https://hf-mirror.com" }
    if ($LlmSize -eq "1.5b") {
        $ggufName = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
        $ggufUrl = "$hfHost/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/$ggufName"
    } else {
        $ggufName = "qwen2.5-0.5b-instruct-q4_k_m.gguf"
        $ggufUrl = "$hfHost/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/$ggufName"
    }
    $ggufLocal = Join-Path $ModelsLocalDir $ggufName
    if (-not (Test-Path $ggufLocal)) {
        Write-Host "`n=== 4. Downloading $ggufName from $hfHost ==="
        curl.exe -L --fail --retry 2 -o $ggufLocal $ggufUrl
    }
    Write-Host "`n=== Pushing LLM GGUF to /sdcard/icar-voice/models/$ggufName ==="
    & $Adb @AdbArgs push $ggufLocal "/sdcard/icar-voice/models/$ggufName"
}

Write-Host "`n=== 5. Launching iCAR Local AI Voice ==="
& $Adb @AdbArgs shell "am start -n com.icar03.localvoice/.MainActivity"
Write-Host "Done!"
