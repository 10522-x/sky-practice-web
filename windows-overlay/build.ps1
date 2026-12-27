param([switch]$Test, [switch]$Smoke, [switch]$Package)
$ErrorActionPreference = 'Stop'
$compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (!(Test-Path -LiteralPath $compiler)) {
    throw 'Windows .NET Framework 4.x compiler was not found.'
}
$output = Join-Path $PSScriptRoot 'output'
New-Item -ItemType Directory -Path $output -Force | Out-Null
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Filter '*.cs' | ForEach-Object FullName)
$catalog = Join-Path $PSScriptRoot '..\android-overlay\app\src\main\assets\songs.json'
$common = @('/nologo', '/utf8output', '/codepage:65001', '/optimize+', '/warnaserror+',
    '/r:System.dll', '/r:System.Core.dll', '/r:System.Drawing.dll',
    '/r:System.Windows.Forms.dll', '/r:System.Web.Extensions.dll',
    "/resource:$catalog,SkyPractice.songs.json")
$app = Join-Path $output 'SkyPractice.exe'
& $compiler @common /target:winexe "/win32manifest:$PSScriptRoot\app.manifest" "/out:$app" /main:SkyPractice.Program @sources
if ($LASTEXITCODE -ne 0) { throw 'Windows app compilation failed.' }
if ($Test -or $Smoke) {
    $testExe = Join-Path $output 'SkyPractice.Tests.exe'
    $testSource = Join-Path $PSScriptRoot 'tests\Tests.cs'
    & $compiler @common /target:exe "/win32manifest:$PSScriptRoot\app.manifest" "/out:$testExe" /main:SkyPractice.Tests @sources $testSource
    if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
    & $testExe
    if ($LASTEXITCODE -ne 0) { throw 'Windows tests failed.' }
    if ($Smoke) {
        & $testExe --windows
        if ($LASTEXITCODE -ne 0) { throw 'Window integration tests failed.' }
    }
}
if ($Package) {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination $output
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot '..\android-overlay\THIRD_PARTY_SHEETS.md') -Destination $output
    Compress-Archive -LiteralPath $app,(Join-Path $output 'README.md'),(Join-Path $output 'THIRD_PARTY_SHEETS.md') `
        -DestinationPath (Join-Path $output 'SkyPractice-Windows-v0.2.0-preview.zip') -Force
}
Write-Output "Built: $app"
