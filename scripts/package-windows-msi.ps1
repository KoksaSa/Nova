# Собирает MSI с русским мастером установки.
#
# Штатная задача :desktop:packageMsi собирает окна по-английски: Gradle-плагин Compose передаёт jpackage
# свой --resource-dir (build/compose/tmp/resources) и очищает его, поэтому наши переводы (*.wxl) туда не
# попадают. Здесь MSI собирается отдельным вызовом jpackage поверх готового образа приложения
# (:desktop:createDistributable) — с нашим каталогом ресурсов, значком и издателем.
#
# Значения ниже должны совпадать с блоком windows { } в desktop/build.gradle.kts.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$AppImage = "desktop/build/compose/binaries/main/app/Nova",
    [string]$OutDir = "desktop/build/compose/binaries/main/msi"
)

$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$jpackage = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\jpackage.exe" } else { "jpackage.exe" }
if ($env:JAVA_HOME -and -not (Test-Path $jpackage)) { throw "jpackage не найден: $jpackage" }
if (-not (Test-Path $AppImage)) { throw "Нет образа приложения: $AppImage. Сначала выполните :desktop:createDistributable" }

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Get-ChildItem -Path $OutDir -Filter *.msi -ErrorAction SilentlyContinue | Remove-Item -Force

# MSI принимает только числа «X.Y.Z»: «3.6.0-beta.1» → «3.6.0».
$msiVersion = ($Version -split '-')[0]
Write-Host "Собираю установщик Нова $msiVersion (русский мастер установки)"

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

if ($LASTEXITCODE -ne 0) { throw "jpackage завершился с кодом $LASTEXITCODE" }

$msi = Get-ChildItem -Path $OutDir -Filter *.msi | Select-Object -First 1
if (-not $msi) { throw "jpackage не создал MSI в $OutDir" }
Write-Host "Готово: $($msi.FullName)"
