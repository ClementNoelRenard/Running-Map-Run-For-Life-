# Compile, teste et analyse le projet en ligne de commande (sans ouvrir Android Studio).
# Utilise le JDK et le SDK installés par Android Studio.
# Usage : powershell -ExecutionPolicy Bypass -File tools\build.ps1 [-Tasks "testDebugUnitTest lintDebug assembleDebug"]
# Résumé affiché : erreurs Kotlin, résultat de chaque classe de tests, problèmes lint.
param(
    [string]$Tasks = 'testDebugUnitTest lintDebug assembleDebug',
    [string]$Jdk = 'C:\Program Files\Android\Android Studio\jbr'
)
$root = Split-Path $PSScriptRoot -Parent
$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$Jdk\bin;" + $env:Path
Set-Location $root
$log = Join-Path $env:TEMP 'runningmap_build.log'
& .\gradlew.bat ($Tasks -split ' ') --console=plain 2>&1 | Out-File -Encoding utf8 $log
$code = $LASTEXITCODE
"EXIT=$code (journal complet : $log)"
Get-Content $log | Select-String -Pattern '^e: |^w: |BUILD |FAILED|Exception|error:|What went wrong' | ForEach-Object { $_.Line } | Select-Object -First 40
"--- tests"
Get-ChildItem app\build\test-results\testDebugUnitTest\*.xml -ErrorAction SilentlyContinue | ForEach-Object {
    $s = ([xml](Get-Content $_.FullName -Raw -Encoding UTF8)).testsuite
    "{0}: {1} tests, {2} echecs, {3} erreurs" -f ($s.name -replace '.*\.', ''), $s.tests, $s.failures, $s.errors
    $s.testcase | Where-Object { $_.failure -or $_.error } | ForEach-Object { "   ECHEC " + $_.name + " :: " + (($_.failure.message, $_.error.message) -join ' ') }
}
if (Test-Path app\build\reports\lint-results-debug.xml) {
    "--- lint"
    $x = [xml](Get-Content app\build\reports\lint-results-debug.xml -Raw -Encoding UTF8)
    $x.issues.issue | ForEach-Object { "[{0}] {1} | {2}:{3} | {4}" -f $_.severity, $_.id, (($_.location | Select-Object -First 1).file -replace '.*Running-Map-Run-For-Life--main\\', ''), ($_.location | Select-Object -First 1).line, $_.message }
}
