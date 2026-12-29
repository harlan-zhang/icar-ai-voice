param(
    [string]$LlamaTag = "b13747",
    [string]$SherpaVersion = "2.0.4"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot

$LibsDir = Join-Path $Root "app\libs"
$ThirdPartyDir = Join-Path $Root "third_party"
New-Item -ItemType Directory -Force -Path $LibsDir, $ThirdPartyDir | Out-Null

$AarPath = Join-Path $LibsDir "sherpa-onnx-static-link-onnxruntime-$SherpaVersion.aar"
if (-not (Test-Path $AarPath)) {
    $url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$SherpaVersion/sherpa-onnx-static-link-onnxruntime-$SherpaVersion.aar"
    Write-Host "Downloading $url ..."
    curl.exe -L --fail --retry 2 -o $AarPath $url
} else {
    Write-Host "sherpa-onnx AAR already present: $AarPath"
}

$LlamaDir = Join-Path $ThirdPartyDir "llama.cpp"
if (-not (Test-Path (Join-Path $LlamaDir "CMakeLists.txt"))) {
    Write-Host "Cloning llama.cpp ($LlamaTag) ..."
    git clone --depth 1 --branch $LlamaTag https://github.com/ggml-org/llama.cpp.git $LlamaDir
} else {
    Write-Host "llama.cpp already present: $LlamaDir"
}

Write-Host "Dependencies ready."
