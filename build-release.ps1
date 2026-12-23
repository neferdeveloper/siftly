param([switch]$CopyToDesktop, [switch]$OneUi)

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
    $gradleOptions = @('--console=plain')
    $name = 'Siftly-1.10-release'
    if ($OneUi) {
        $gradleOptions += '-PoneUi'
        $name = 'Siftly-One-UI-Prototip'
    }
    # Reuse the isolated cache when this machine has one.
    $cache = Join-Path $env:USERPROFILE '.gradle-siftly'
    if (Test-Path -LiteralPath "$cache\caches") {
        $gradleOptions += @('--gradle-user-home', $cache, '--project-cache-dir', '.gradle-siftly')
    }
    & .\gradlew.bat @gradleOptions testDebugUnitTest lintDebug assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'Release checks failed.' }

    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
    if ($CopyToDesktop) {
        $destination = Join-Path ([Environment]::GetFolderPath('Desktop')) ("$name.apk")
        if (Test-Path -LiteralPath $destination) {
            if ((Get-FileHash -LiteralPath $apk).Hash -ne (Get-FileHash -LiteralPath $destination).Hash) {
                $destination = Join-Path ([Environment]::GetFolderPath('Desktop')) ("$name-" + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.apk')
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
