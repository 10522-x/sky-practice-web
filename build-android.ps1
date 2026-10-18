param([string]$SdkPath = "$env:LOCALAPPDATA\Android\Sdk")
$ErrorActionPreference = 'Stop'
if (!(Test-Path (Join-Path $SdkPath 'platforms\android-34\android.jar'))) {
    throw 'Install Android SDK Platform 34 and Build Tools 34.0.0, then pass -SdkPath if needed.'
}
Set-Content -LiteralPath (Join-Path $PSScriptRoot 'android-overlay\local.properties') -Value ('sdk.dir=' + ($SdkPath -replace '\\','/')) -Encoding ASCII
Push-Location (Join-Path $PSScriptRoot 'android-overlay')
try {
    & .\gradlew.bat assembleDebug testDebugUnitTest --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Android build failed' }
} finally { Pop-Location }
