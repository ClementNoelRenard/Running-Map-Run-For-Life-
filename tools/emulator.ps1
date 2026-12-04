# Lance l'émulateur Android d'Android Studio sans fenêtre (pour les tests pilotés par adb).
# Ensuite : . .\tools\ui.ps1 ; Install-Game   (installe l'APK debug et ouvre le jeu)
# Usage : powershell -ExecutionPolicy Bypass -File tools\emulator.ps1 [-Avd Medium_Phone_API_37.0] [-Window]
# À lancer en tâche de fond : l'émulateur reste attaché à ce script tant qu'il tourne.
# Arrêt : & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" -s emulator-5554 emu kill
param(
    [string]$Avd = 'Medium_Phone_API_37.0',
    [switch]$Window
)
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$emu = "$sdk\emulator\emulator.exe"
$emuArgs = @('-avd', $Avd, '-no-audio', '-no-boot-anim', '-no-snapshot', '-gpu', 'swiftshader_indirect')
if (-not $Window) { $emuArgs += '-no-window' }
& $emu @emuArgs *> (Join-Path $env:TEMP 'runningmap_emulator.log')
