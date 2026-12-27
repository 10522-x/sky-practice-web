param([string]$SdkPath)
$ErrorActionPreference = 'Stop'

$candidates = @()
if ($SdkPath) {
    $candidates += $SdkPath
}
foreach ($name in @('ANDROID_SDK_ROOT', 'ANDROID_HOME')) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($value) {
        $candidates += $value
    }
}
$candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
$candidates += 'D:\Android\Sdk'

$SdkPath = $candidates |
    Select-Object -Unique |
    Where-Object {
        (Test-Path (Join-Path $_ 'platforms\android-34\android.jar')) -and
        (Test-Path (Join-Path $_ 'build-tools\34.0.0'))
    } |
    Select-Object -First 1

if (!$SdkPath) {
    throw 'Install Android SDK Platform 34 and Build Tools 34.0.0, or pass -SdkPath.'
}
Set-Content -LiteralPath (Join-Path $PSScriptRoot 'android-overlay\local.properties') -Value ('sdk.dir=' + ($SdkPath -replace '\\','/')) -Encoding ASCII
Push-Location (Join-Path $PSScriptRoot 'android-overlay')
try {
    & .\gradlew.bat assembleDebug testDebugUnitTest --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Android build failed' }
} finally { Pop-Location }
