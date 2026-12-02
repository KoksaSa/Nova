# Builds the MSI with the Russian install wizard.
#
# The stock :desktop:packageMsi task produces English windows: the Compose Gradle plugin passes its own
# --resource-dir (build/compose/tmp/resources) to jpackage and clears it, so our translation never gets there.
#
# jpackage alone cannot localize either: it hands light.exe both its English wxl and ours in one culture
# chain (-cultures:ru-ru;en-us), and WiX builds a single MSI out of that chain, where every repeated id is
# a hard error (LGHT0100). So we let jpackage produce the WiX intermediate files and link the MSI from them
# ourselves with a single Russian culture: the stock wizard texts then come from WixUIExtension's ru-ru
# resources, and everything jpackage adds comes from desktop/packaging/windows/ru-ru.wxl.
#
# The values below must match the windows { } block in desktop/build.gradle.kts.
#
# NOTE: this file is deliberately ASCII-only. Windows PowerShell 5.1 reads a BOM-less script in the legacy
# ANSI code page, and Cyrillic text then breaks string parsing at load time.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$AppImage = "desktop/build/compose/binaries/main/app/Nova",
    [string]$OutDir = "desktop/build/compose/binaries/main/msi",
    [string]$Wxl = "desktop/packaging/windows/ru-ru.wxl",
    [string]$Culture = "ru-ru"
)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$jpackage = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\jpackage.exe" } else { "jpackage.exe" }
if ($env:JAVA_HOME -and -not (Test-Path $jpackage)) { throw "jpackage not found: $jpackage" }
if (-not (Test-Path $AppImage)) { throw "App image not found: $AppImage. Run :desktop:createDistributable first" }
if (-not (Test-Path $Wxl)) { throw "Localization file not found: $Wxl" }

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Get-ChildItem -Path $OutDir -Filter *.msi -ErrorAction SilentlyContinue | Remove-Item -Force

# MSI accepts plain numbers "X.Y.Z" only: "3.6.0-beta.1" -> "3.6.0".
$msiVersion = ($Version -split '-')[0]
$outMsi = Join-Path (Resolve-Path $OutDir).Path "Nova-$msiVersion.msi"

# --temp keeps jpackage from deleting its WiX sources and object files: we need them to link the MSI ourselves.
# jpackage insists on a missing or empty directory there, so the stock MSI goes to a separate scratch folder.
$work = Join-Path (Resolve-Path "desktop/build").Path "jpackage-msi"
if (Test-Path $work) { Remove-Item -Recurse -Force $work }
$scratch = Join-Path (Resolve-Path "desktop/build").Path "msi-stock"
if (Test-Path $scratch) { Remove-Item -Recurse -Force $scratch }
New-Item -ItemType Directory -Force -Path $scratch | Out-Null

Write-Host "Building Nova $msiVersion installer (Russian wizard, $Culture)"

& $jpackage `
    --type msi `
    --app-image $AppImage `
    --name Nova `
    --app-version $msiVersion `
    --vendor aibro `
    --description "Nova personal assistant" `
    --icon (Resolve-Path "desktop/src/main/resources/icons/nova.ico").Path `
    --dest (Resolve-Path $scratch).Path `
    --temp $work `
    --win-menu `
    --win-menu-group Nova `
    --win-shortcut `
    --win-dir-chooser `
    --win-per-user-install `
    --win-upgrade-uuid 6f1c2b8e-4c1a-4f5e-9d2b-7a3e0c5d8b41

if ($LASTEXITCODE -ne 0) { throw "jpackage exited with code $LASTEXITCODE" }

$config = Join-Path $work "config"
$wixobj = Join-Path $work "wixobj"
$workDir = Join-Path $work "images/win-msi.image/Nova"
foreach ($dir in @($config, $wixobj, $workDir)) {
    if (-not (Test-Path $dir)) { throw "jpackage did not leave $dir behind" }
}

# WiX 3 is on PATH in CI; otherwise fall back to the default install location.
$light = (Get-Command light.exe -ErrorAction SilentlyContinue).Source
if (-not $light) {
    $light = Get-ChildItem "C:\Program Files (x86)\WiX Toolset*\bin\light.exe" -ErrorAction SilentlyContinue |
        Select-Object -Last 1 -ExpandProperty FullName
}
if (-not $light) { throw "light.exe not found: install WiX Toolset 3" }

$objects = Get-ChildItem -Path $wixobj -Filter *.wixobj | Select-Object -ExpandProperty FullName
if (-not $objects) { throw "jpackage produced no .wixobj files in $wixobj" }

$wxlPath = (Resolve-Path $Wxl).Path
Push-Location $workDir
try {
    & $light -nologo -spdb `
        -ext WixUtilExtension `
        -ext WixUIExtension `
        -b $config `
        -sice:ICE27 -sice:ICE91 `
        -loc $wxlPath `
        "-cultures:$Culture" `
        -out $outMsi `
        $objects
    $lightExit = $LASTEXITCODE
} finally {
    Pop-Location
}

if ($lightExit -ne 0) { throw "light.exe exited with code $lightExit" }
if (-not (Test-Path $outMsi)) { throw "light.exe produced no MSI at $outMsi" }

Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force $scratch -ErrorAction SilentlyContinue

Write-Host "Installer ready: $outMsi"
