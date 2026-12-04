# Petits outils pour piloter le jeu sur l'émulateur (à dot-sourcer : . .\tools\ui.ps1).
# GPS simulé par « adb emu geo fix » : ne marche que sur un émulateur, jamais sur un vrai téléphone.
# Ne JAMAIS installer sur le téléphone de l'utilisateur sans lui demander.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$e = @('-s', 'emulator-5554')
$pkg = 'com.example.zombie_map'
$out = Join-Path $env:TEMP 'runningmap_ui'
New-Item -ItemType Directory -Force $out | Out-Null
$inv = [Globalization.CultureInfo]::InvariantCulture

# Installe l'APK debug fraîchement compilé et lance le jeu
function Install-Game {
    $root = Split-Path $PSScriptRoot -Parent
    & $adb @e install -r "$root\app\build\outputs\apk\debug\app-debug.apk"
    & $adb @e shell pm grant $pkg android.permission.ACCESS_FINE_LOCATION
    & $adb @e shell pm grant $pkg android.permission.POST_NOTIFICATIONS
    & $adb @e shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 | Out-Null
}

# Arbre de l'écran (échoue souvent pendant que la carte s'anime : taper alors par coordonnées fixes)
function Dump-Ui {
    & $adb @e shell uiautomator dump /sdcard/ui.xml | Out-Null
    & $adb @e pull /sdcard/ui.xml "$out\ui.xml" | Out-Null
    return [xml](Get-Content "$out\ui.xml" -Raw -Encoding UTF8)
}

function Find-Id($id) {
    $x = Dump-Ui
    return $x.SelectSingleNode("//node[@resource-id='${pkg}:id/$id']")
}

function Tap-Id($id) {
    $n = Find-Id $id
    if ($n -eq $null) { Write-Output "missing $id"; return $false }
    $b = [regex]::Matches($n.bounds, '\d+') | ForEach-Object { [int]$_.Value }
    & $adb @e shell input tap ([int](($b[0] + $b[2]) / 2)) ([int](($b[1] + $b[3]) / 2))
    return $true
}

# Position GPS simulée (vitesse en nœuds : < 2,7 nœuds ≈ 5 km/h = joueur silencieux)
function Geo($lon, $lat, $knots = 0) {
    & $adb @e emu geo fix $lon.ToString($inv) $lat.ToString($inv) 35 8 $knots | Out-Null
}

# Capture d'écran -> %TEMP%\runningmap_ui\<nom>.png (à ouvrir avec l'outil Read)
function Shot($name) {
    & $adb @e shell screencap -p /sdcard/s.png
    & $adb @e pull /sdcard/s.png "$out\$name.png" | Out-Null
}

$global:pLat = 48.8566
$global:pLon = 2.3522

# Distance affichée par la pastille de direction (« SAC · 234 M »)
function Target-Distance {
    $n = Find-Id 'txtTarget'
    if ($n -eq $null) { return $null }
    $t = $n.text
    if ($t -match '([\d,\.]+)\s*KM') { return [double]($Matches[1].Replace(',', '.')) * 1000 }
    if ($t -match '(\d+)\s*M') { return [double]$Matches[1] }
    return $null
}

# Déplace le joueur de (nord, est) mètres. (Nom choisi pour ne pas masquer l'alias « Move ».)
function Step-Player($north, $east, $knots = 1.5) {
    $global:pLat += $north / 111320.0
    $global:pLon += $east / (111320.0 * [Math]::Cos($global:pLat * [Math]::PI / 180))
    Geo $global:pLon $global:pLat $knots
}

# Trilatération : distance affichée depuis 3 points -> position (nord, est) de l'objectif
function Locate-Target {
    $d0 = Target-Distance
    Step-Player 0 40; Start-Sleep -Milliseconds 1500; $d1 = Target-Distance
    Step-Player 40 -40; Start-Sleep -Milliseconds 1500; $d2 = Target-Distance
    Step-Player -40 0; Start-Sleep -Milliseconds 1200
    $x = ($d0 * $d0 - $d1 * $d1 + 1600) / 80   # est
    $y = ($d0 * $d0 - $d2 * $d2 + 1600) / 80   # nord
    return @($y, $x)
}

# Marche vers l'objectif par pas de [step] m (vitesse « silencieuse » par défaut)
function Walk-To($north, $east, $step = 15, $knots = 1.5) {
    $dist = [Math]::Sqrt($north * $north + $east * $east)
    $n = [Math]::Max(1, [int][Math]::Ceiling($dist / $step))
    for ($i = 0; $i -lt $n; $i++) { Step-Player ($north / $n) ($east / $n) $knots; Start-Sleep -Milliseconds 700 }
}

# Textes visibles de l'interface (id 'texte' en=activé)
function Hud {
    $x = Dump-Ui
    $x.SelectNodes("//node[contains(@resource-id,'${pkg}:id/')]") | Where-Object { $_.text -ne '' } |
        ForEach-Object { "$($_.'resource-id'.Replace("${pkg}:id/",'')) '$($_.text)' en=$($_.enabled)" }
}
