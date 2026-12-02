# Builds the MSI with the Russian install wizard.
#
# The stock :desktop:packageMsi task produces English windows: the Compose Gradle plugin passes its own
# --resource-dir (build/compose/tmp/resources) to jpackage and clears it, so our translations (*.wxl)
# never get there. Here the MSI is built by a separate jpackage call on top of the ready app image
# (:desktop:createDistributable) - with our resource directory, icon and vendor.
#
# The values below must match the windows { } block in desktop/build.gradle.kts.
#
# NOTE: this file is deliberately ASCII-only. Windows PowerShell 5.1 reads a BOM-less script in the
# legacy ANSI code page, and Cyrillic text then breaks string quoting at parse time.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$AppImage = "desktop/build/compose/binaries/main/app/Nova",
    [string]$OutDir = "desktop/build/compose/binaries/main/msi"
)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$jpackage = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\jpackage.exe" } else { "jpackage.exe" }
if ($env:JAVA_HOME -and -not (Test-Path $jpackage)) { throw "jpackage not found: $jpackage" }
if (-not (Test-Path $AppImage)) { throw "App image not found: $AppImage. Run :desktop:createDistributable first" }

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Get-ChildItem -Path $OutDir -Filter *.msi -ErrorAction SilentlyContinue | Remove-Item -Force

# MSI accepts plain numbers "X.Y.Z" only: "3.6.0-beta.1" -> "3.6.0".
$msiVersion = ($Version -split '-')[0]
Write-Host "Building Nova $msiVersion installer (Russian install wizard)"

& $jpackage `
    --type msi `
    --app-image $AppImage `
    --name Nova `
    --app-version $msiVersion `
    --vendor aibro `
    --description "Nova personal assistant" `
    --icon (Resolve-Path "desktop/src/main/resources/icons/nova.ico").Path `
    --resource-dir (Resolve-Path "desktop/packaging/windows").Path `
    --dest (Resolve-Path $OutDir).Path `
    --win-menu `
    --win-menu-group Nova `
    --win-shortcut `
    --win-dir-chooser `
    --win-per-user-install `
    --win-upgrade-uuid 6f1c2b8e-4c1a-4f5e-9d2b-7a3e0c5d8b41

if ($LASTEXITCODE -ne 0) { throw "jpackage exited with code $LASTEXITCODE" }

$msi = Get-ChildItem -Path $OutDir -Filter *.msi | Select-Object -First 1
if (-not $msi) { throw "jpackage produced no MSI in $OutDir" }
Write-Host "Installer ready: $($msi.FullName)"
