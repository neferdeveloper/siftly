param([switch]$CopyToDesktop)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$previousJavaOptions = $env:JAVA_TOOL_OPTIONS
$previousJavaHome = $env:JAVA_HOME
try {
    $java17 = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'
    if (Test-Path -LiteralPath "$java17\bin\java.exe") { $env:JAVA_HOME = $java17 }
    $buildTemp = Join-Path $env:PUBLIC 'siftly-build-tmp'
    New-Item -ItemType Directory -Path $buildTemp -Force | Out-Null
    # Windows Unix domain sockets cannot use the abbreviated user temp path.
    $env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$buildTemp"
    & .\gradlew.bat testDebugUnitTest lintDebug assembleRelease --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Release checks failed.' }

    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
    if ($CopyToDesktop) {
        $destination = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Siftly-1.0-release.apk'
        if (Test-Path -LiteralPath $destination) {
            if ((Get-FileHash -LiteralPath $apk).Hash -ne (Get-FileHash -LiteralPath $destination).Hash) {
                $destination = Join-Path ([Environment]::GetFolderPath('Desktop')) ("Siftly-1.0-release-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.apk')
            }
        }
        Copy-Item -LiteralPath $apk -Destination $destination -Force
        Write-Output "APK: $destination"
    } else { Write-Output "APK: $apk" }
} finally {
    $env:JAVA_TOOL_OPTIONS = $previousJavaOptions
    $env:JAVA_HOME = $previousJavaHome
    Pop-Location
}
