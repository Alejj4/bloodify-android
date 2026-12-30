# Build Bloodify for Android (ARM64): Blood 0.0.25 core + NDK C++ JNI/AAudio/GLES3 + Jetpack Compose APK
param(
    [ValidateSet("debug", "release")]
    [string]$Variant = "debug",
    [string]$SdkDir = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "D:\Android\Sdk" }),
    [string]$NdkDir = $(if ($env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME } else { "D:\Android\Sdk\ndk\29.0.14206865" }),
    [string]$BloodBin = "C:\Users\Alejo\AppData\Local\blood\bin\blood.exe",
    [string]$BloodDb = "D:\blood_store",
    [string]$GradleHome = "D:\gradle_cache"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

$env:ANDROID_HOME = $SdkDir
$env:ANDROID_SDK_ROOT = $SdkDir
$env:ANDROID_NDK_HOME = $NdkDir
$env:BLOOD_DB = $BloodDb
$env:GRADLE_USER_HOME = $GradleHome
if (-not $env:JAVA_HOME -and (Test-Path "C:\Program Files\Java\jdk-21")) {
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
}

Write-Host "==> [1/2] Building Blood ARM64 core (libbloodify_core.so)..." -ForegroundColor Cyan
New-Item -ItemType Directory -Force -Path "$root\android\app\src\main\jniLibs\arm64-v8a", "$root\android\app\src\main\cpp" | Out-Null
& $BloodBin build android_core --release --target android-arm64 --emit cdylib `
    --emit-header "$root\android\app\src\main\cpp\bloodify_core.h" `
    -o "$root\android\app\src\main\jniLibs\arm64-v8a\libbloodify_core.so"
if ($LASTEXITCODE -ne 0) { throw "Blood build failed with exit code $LASTEXITCODE" }

Write-Host "==> [2/2] Building Android APK ($Variant)..." -ForegroundColor Cyan
Set-Location "$root\android"
$task = if ($Variant -eq "release") { "assembleRelease" } else { "assembleDebug" }
& .\gradlew.bat $task --no-daemon
if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with exit code $LASTEXITCODE" }

$apk = if ($Variant -eq "release") {
    "$root\android\app\build\outputs\apk\release\app-release-unsigned.apk"
} else {
    "$root\android\app\build\outputs\apk\debug\app-debug.apk"
}
Write-Host "Built APK: $apk" -ForegroundColor Green
