# RunningMap « Run for your life » — Claude handoff (auto-loaded)

Android GPS zombie running game. The player runs in the real streets, collects bags, then reaches an extraction while a horde of zombies follows the real road network.
Last state: **v1.2 (versionCode 12)**, finished and verified on 2026-12-02. All 110 unit tests are green and lint is clean except OldTargetApi.

## 0. User & hard rules (read first)
**The user**
- French speaker, writes informally and quickly → **always answer in French**.
- Hobbyist dev who field-tests on a **Pixel 10**.

**Hard rules**
- **Never propose sound / sound effects.** The user rejected them on 2026-12-02 ("pas de son, inutile"). Haptics only.
- **Never install on the user's phone without asking.** It is often plugged in via USB (adb serial `55231FDCR00A95`).
  - The emulator is fine.
  - Debug APKs built here have a different signature than the 0.3–0.5 builds → an uninstall is needed first.
- **Break A Leg !!** (Fragile Tendons, `com.felixx1502.breakaleg`) is the reference app the user likes.
  - Copy **mechanics only**, never its name, texts or art.
  - **No multiplayer.**
- **Keep the v1.0 design system** (section 6) for any new UI.
- **Map, tile and network constraints:**
  - Never bulk-download tiles from tile.openstreetmap.org (forbidden by policy).
  - OpenFreeMap offline downloads: each ≤ 3,000 tiles and ≤ 50 MB, ≤ 4 parallel requests, app User-Agent, started by the user.
  - Keep the attributions: "© OpenStreetMap contributors"; "OpenFreeMap © OpenMapTiles Data from OpenStreetMap", added manually on shared images.
  - Never add per-zombie network routing (the pre-0.6 OSRM design was dropped). Pathfinding is on-device on the Overpass road graph.
- **Workflow:**
  - Propose options, let the user pick, implement, verify on the emulator, then give a French summary that states what was and was not verified.
  - Releases: bump `versionCode`/`versionName` in [app/build.gradle.kts](app/build.gradle.kts), build, then copy `app/build/outputs/apk/debug/app-debug.apk` to `0_apk/RunningMap_Run_for_your_life_X_Y-debug.apk`.
- The project is **not a git repo**. Old versions are zipped in `1_archive/` and old APKs are in `0_apk/`.

## 1. Build / test / run (Windows 11, PowerShell 5.1, VSCodium)
**Toolchain** (all durable):

| Tool | Location |
|---|---|
| Android Studio | `C:\Program Files\Android\Android Studio` |
| JDK (Android Studio JBR, Java 25) | `C:\Program Files\Android\Android Studio\jbr` |
| SDK | `%LOCALAPPDATA%\Android\Sdk` (platforms 36 + 37, build-tools 36.0.0, emulator) |
| AVD | `Medium_Phone_API_37.0` (Play Store image) |

`local.properties` holds `sdk.dir`. The Gradle cache is in `C:\Users\cleme\.gradle`.

- **Build + tests + lint:**
  ```
  powershell -ExecutionPolicy Bypass -File tools\build.ps1 [-Tasks "testDebugUnitTest lintDebug assembleDebug"]
  ```
  - Prints Kotlin errors, per-class test counts and lint issues.
  - Full log: `%TEMP%\runningmap_build.log`.
  - Verified on 2026-12-02 with the JBR: about 50 s, 110 tests passed.
- **Emulator (headless):** run `tools\emulator.ps1` in the background (`-Window` to see it). Then `. .\tools\ui.ps1` and call `Install-Game` (install, grant location and notifications, launch).
- **`tools\ui.ps1` helpers:** `Geo lon lat knots`, `Step-Player north east`, `Walk-To`, `Locate-Target`, `Target-Distance`, `Tap-Id id`, `Find-Id`, `Hud`, `Shot name`. Screenshots go to `%TEMP%\runningmap_ui\`; view them with Read.
- **Emulator gotchas:**
  - Simulated GPS: `adb emu geo fix <lon> <lat> 35 8 <knots>`. Below about 2.7 knots (≈ 5 km/h) the player is silent.
  - `uiautomator dump` often fails ("could not get idle state") while the map animates → tap fixed coordinates instead (on 1080×2400):
    - pause button ≈ (943,295);
    - slide-to-stop swipe from (190,1576) to (965,1576).
    - These were measured on the old API 35 AVD; re-check them once with `Dump-Ui`.
  - Single-finger adb gestures are unreliable for map zoom.
  - Bags are off-screen: locate them by trilateration from the HUD distance pill (`Locate-Target`).
- **Overpass test:** public servers are often saturated (502/504/timeouts). maps.mail.ru is usually the fastest.
- **PowerShell 5.1:**
  - No `&&`, `??` or `?:`.
  - Don't name a function `Move` (alias collision).
  - Pass `-Encoding utf8` when writing files.

## 2. Stack
| Item | Value |
|---|---|
| Language / build | Kotlin, AGP 9.0.0 (built-in Kotlin, 2.2.10), Gradle 9.1.0, viewBinding + buildConfig |
| SDK levels | compileSdk / targetSdk 36, minSdk 26 |
| Package | `com.example.zombie_map` (also the applicationId: a placeholder, must change before the Play Store) |
| ABIs | arm64-v8a, armeabi-v7a, x86_64 |
| Dependencies | in [gradle/libs.versions.toml](gradle/libs.versions.toml): core-ktx 1.10.1, appcompat 1.6.1, activity 1.8.0, material 1.11.0, MapLibre android-sdk 13.7.1, okhttp 4.12.0, gson 2.11.0, Health Connect 1.1.0, coroutines 1.10.2, junit 4.13.2 |

- **core-ktx 1.10.1 is old.** It has no `ServiceCompat.startForeground` → call `startForeground` directly with an SDK check.
- Use `@param:` for annotation targets on constructor params (avoids a Kotlin warning).
- Code comments, KDoc and all UI strings are **French**. There is only `res/values/` (no translations).

## 3. Architecture (app/src/main/java/com/example/zombie_map/)
**Rule:** `game/` is **pure Kotlin, no Android imports**. It is fully covered by JVM unit tests; keep it that way. All balance constants live in `Tuning`.

**`game/`**
| File | Contents |
|---|---|
| `GameSettings.kt` | `Difficulty`, `GameMode`, `Period`, `ZombieType`, `Item`, `GameSettings`, **`Tuning`** (all constants) |
| `GameEngine.kt` | Pure simulation (see §4): `Zombie`, `Objective`, `Bonus`, `Lure`, `GlueTrap`, sealed `GameEvent`; `GameEngine.tick(player, speedKmh, dt, nowMs): List<GameEvent>`; actions `useItem` / `shoot` / `shootTarget` / `shove`; factory `GameEngine.create(...)`; `zombieCountFor(radius)` |
| `Spawner.kt` | `reachable(from, min, max, zoneCenter, zoneRadius, heading?, aheadRad)`: road-distance spawn via FlowField. Keeps nodes with road distance ≥ min and straight distance ≥ min/2, then filters to the zone, then to the ahead cone; each filter is skipped when it would leave nothing. Without a graph, falls back to a random ring. Also `roadDensityFactor` = sqrt(density/600) bounded 0.6..1.5, `zombies`, `positions`, `randomType` |
| `RoadGraph.kt` | CSR graph (nodes and edges), `nearestNode` |
| `FlowField.kt` | Dijkstra from the target up to 1.5 km; `reachedNodes()` |
| `Navigation.kt` | `ZombieNavigator`: `RoadNavigator` (graph) or `StraightNavigator` (fallback without roads) |
| `Track.kt` | Player trail (min step 5 m): `cumulative`, `pointAt(m)` (binary-search interpolation), `heading(sampleM)` |
| `GeoMath.kt` | `LatLon`, distances, offsets, `bearingRad`, `angleBetween` |
| `ScoreBoard.kt` | `GameRecord` (11-field encoding; decode accepts 8, 10 or 11 fields), `Totals`; keeps 300 records, older ones archived into totals; `recent`, `best`, `bests`, `weekDistanceMeters` (Monday→today); `add` refuses TRAINING records |
| `Progression.kt` | `DailyChallenge.forDate` (seeded settings and random), 12 `Badge`s + `Achievements.unlocked`, `Rank` by cumulative km (PREY 0, RUNNER 5, SURVIVOR 20, VETERAN 50, LEGEND 100, IMMORTAL 250) |
| `Format.kt` | Durations, distances, `pace(sec)` "6:00", `averagePace` (null under 100 m) |
| `Gpx.kt` | GPX 1.1 writer |

**`roads/`**
| File | Contents |
|---|---|
| `OverpassClient.kt` | Multi-server fallback: mail.ru, overpass-api.de, private.coffee, kumi. The highway filter excludes private access (`private`, `no`, `customers`, `delivery`, `permit`) and service roads (`driveway`, `parking_aisle`, `drive-through`, `emergency_access`) |
| `OverpassParser.kt` | Streaming parse with gson |
| `RoadGraphStore.kt` | Disk cache of `.roads` files, multi-area, **VERSION 2**; bump it when the query changes |
| `RoadNetworkLoader.kt` | Cache first, then network; download radius 2–3 km; prefetched from the menu; the "PASSER" button skips loading |

**`map/`**
| File | Contents |
|---|---|
| `GameMap.kt` | MapLibre wrapper. Style `https://tiles.openfreemap.org/styles/dark`. GeoJSON sources/layers `rm-trail` (+ glow), `rm-bag-halos`, `rm-exit-halo`, `rm-zombies` (colored by type), `rm-bags`, `rm-exit`, `rm-lure`, `rm-glue` (Fill), `rm-bonus` (Symbol), `rm-pacer` (Circle). Setters skip unchanged state. Also `cameraBearing`, 3D buildings toggle |
| `MapHttp.kt` | OkHttp with User-Agent and request limits for tiles |
| `OfflineMapDownloader.kt` | MapLibre offline regions (rules above) |

**Android layer**
| File | Contents |
|---|---|
| `MainActivity.kt` | ~1,600 lines, **all screens in one activity** with viewBinding on `activity_main.xml`: menu, loading, HUD, pause, result; rules and scores bottom sheets. Key functions are listed below |
| `GameService.kt` | Foreground service of type location: chronometer notification (`CATEGORY_WORKOUT`), PARTIAL_WAKE_LOCK held up to 4 h, START_NOT_STICKY. `start(ctx): Boolean` catches exceptions and returns false; `stop(ctx)` |
| `SlideToConfirmView.kt` | Canvas pill with a red thumb. Drag ≥ 85 % → `performClick` → `onConfirmed`; TalkBack double-tap also confirms; `reset()` |
| `ScoreRepository.kt` | SharedPreferences `scores`: `records_v1` (`ScoreBoard.encode`) and `badges_v1` |
| `export/HealthConnectExporter.kt` | Session + distance + route, using `Metadata.activelyRecorded(device, clientRecordId, version)` so a re-export replaces instead of duplicating |
| `HealthPrivacyActivity.kt` | Privacy rationale screen required by Health Connect |

**Key `MainActivity` functions**
| Area | Functions |
|---|---|
| Menu | `setupMenu`, `onMenuSettingsChanged`, `readMenuSettings`, `currentPeriod`, `showDailyChallenge` |
| Game lifecycle | `startGame` → road loading → `launchGame` (creates the engine, starts `GameService`); `render` (loop, only when `screenVisible`) |
| HUD | `updateHud`, `updateTargetHud` (direction pill: arrow rotation = bearing − cameraBearing), `updateActionButtons`, `updateEffectsHud`, `updateSpeedHud`, `setupHudForMode` |
| Events & actions | `onGameEvent` (banners and vibrations), `proximityHaptics`, `useItem`, `shove`, `shoot`, `togglePause` |
| End of game | `endGame(outcome)` (stops the service), `showResult`, `backToMenu` |
| Sheets | `showScoresSheet`, `showRulesSheet` |
| Export & share | `shareGameResult`, `composeShareImage`, `exportGpx` / `writeGpx` (system file picker `CreateDocument("application/gpx+xml")`; ACTION_SEND showed "no apps") |
| Haptics | `vibrate`, `vibratePattern` |

**Layouts and resources**
- Layouts: `activity_main.xml`, `sheet_rules.xml`, `sheet_scores.xml`, `item_score.xml`, `item_badge.xml`, `activity_health_privacy.xml`.
- `SharedPreferences "settings"` keys: `view3d`, `mode`, `difficulty`, `radius`, `bags`, `pace`, `weekly_goal_km` (default 10), `notif_asked`.
- Manifest permissions: INTERNET, ACCESS_NETWORK_STATE, FINE/COARSE location, VIBRATE, FOREGROUND_SERVICE (+ `_LOCATION`), POST_NOTIFICATIONS (asked once), WAKE_LOCK, `health.WRITE_EXERCISE` / `WRITE_EXERCISE_ROUTE` / `WRITE_DISTANCE`. Also an activity-alias for the Health Connect privacy screen and `<service .GameService foregroundServiceType="location" exported=false>`.

**Tests** (app/src/test/…/zombie_map/)
- Game tests: `FeaturesTest` (v1.2), `GameEngineTest`, `GameplayTest`, `FlowFieldTest`, `RoadGraphTest`, `RoadNavigatorTest`, `GeoMathTest`, `FormatTest`, `ScoreBoardTest`, `ProgressionTest`.
- Road tests: `OverpassParserTest`, `RoadCacheAndLoaderTest`.
- `TestRoads.kt` builds synthetic street grids; the fixture is `src/test/resources/overpass_sample.json`.

## 4. Game rules as implemented (values in `Tuning`)
**Modes** (`GameMode`)
- **CLASSIC**: collect N bags, then reach the extraction.
- **DAILY**: classic with seeded settings and random, the same for everyone that day.
- **SURVIVAL**: no extraction, hold out as long as possible.
  - A wave every 60 s: 6 + 3n zombies at 250–500 m.
  - A supply every 90 s at 120–400 m, plus 2 at start; supplies always contain an item.
- **TRAINING "Lièvre"**: no zombies.
  - A pacer runs the player's own track at the target pace (4:00–9:00 /km, step 15 s, default 6:00) and starts 15 s behind.
  - Events PacerPassedYou / YouPassedPacer; never saved to the scoreboard.
- `hasZombies` = mode ≠ TRAINING; `hasExtraction` = CLASSIC or DAILY.

**Difficulty** (chase speed): EASY "Lents" 4 km/h, NORMAL "Moyens" 10 km/h, HARD "Enragés" 22 km/h. Each zombie gets a ×0.8–1.3 speed factor; wandering speed is 3.2 km/h.

**Zombie types** (spawn weight / speed multiplier)
- WALKER 76 / ×1.
- RUNNER 8 / ×1.8.
- SCREAMER 6 / ×1: screams once, alerting the horde within 350 m for 30 s.
- STALKER 10 / ×0.6: never loses the track.

**Detection**
- A zombie sees the player within 20 m, and hears a loud player (> 5 km/h, unless adrenaline is active) within 200 m.
- It loses the track beyond 300 m × `loseTrackFactor`.
- Pack effect: a chasing zombie recruits wanderers within 100 m.
- Within 25 m a chasing zombie leaves the road and rushes straight at the player.

**Period**
- From the local hour at launch: NIGHT is ≥ 21:00 or < 06:00.
- NIGHT = ×0.65 zombie count, ×0.9 speed, ×1.6 lose-track distance.

**Horde size** = 24 zombies/km² over (zone radius + 500 m) × period factor × road-density factor (0.6..1.5), capped at 4,000. Nothing spawns within 50 m of the player at start.

**Contact**
- 3 lives; a hit is within 5 m.
- After a bite the zombie is pushed back 30 m and the player is invulnerable for 3 s.
- Defeat at 0 lives.

**Bags (v1.2)**
- **One bag at a time**, spawned at a **road distance** chosen in a range:
  - minimum = zone radius × 0.25, kept between 100 and 500 m;
  - maximum = zone radius × 0.6, kept between 250 and 1,200 m.
  - Example: a 500 m zone gives 125–300 m.
- Pickup radius is 20 m. The next bag spawns as soon as one is collected.
- When score ≥ `objectiveTotal`, the extraction (radius 30 m) is **spawned** and unlocked.
- The HUD direction pill shows "SAC · 234 M" or the extraction.

**Bonus caches** (cyan; CLASSIC, DAILY and SURVIVAL)
- One every 250–450 m run, placed 60–160 m away by road, preferably within 70° ahead (heading from the last 30 m of the track).
- At most 2 at a time; each disappears after 120 s.

**Items**
| Item | Effect |
|---|---|
| LURE | Attracts zombies within 400 m for 30 s |
| ADRENALINE | The player stays silent for 30 s |
| EXTRA_LIFE | One more life, up to 3 |
| AMMO | +3 shots; a shot removes the nearest zombie within 30 m |
| GLUE | A 35 m puddle for 45 s; zombies inside move at 30 % speed; one active at a time |

- A bag holds an item 35 % of the time.
- Item weights in bags: LURE 28, ADRENALINE 28, EXTRA_LIFE 14, AMMO 18, GLUE 12. In bonus caches: 20 / 20 / 10 / 30 / 20.

**Energy / shove**
- Energy fills every 300 m run.
- A shove pushes zombies within 60 m back by 45 m and stuns them for 4 s.
- With no target in range, nothing happens and no energy is consumed.

**`tick` order**
1. Effects (lure, adrenaline, glue).
2. Track.
3. TRAINING → pacer update, then return.
4. Charge energy.
5. Survival spawns.
6. Zombie loop.
7. Pack effect.
8. Bags.
9. Bonuses.
10. Extraction.

**Badges** (12)
- FIRST_RUN, FIRST_WIN, MARATHON, BAGS_50, HARD_WIN, FLAWLESS, SURVIVOR_10, DAILY_STREAK_3.
- ESCAPE_5K: a zombie-mode win with ≥ 5 km.
- TEN_K.
- CLOSE_CALL: a win with ≥ 2 hits.
- PACER_BEATEN: a TRAINING win with ≥ 3 km.

**Weekly goal**: 5–60 km, slider in the scores sheet; sums Monday through today.

**Pocket mode**
- The game keeps running with the screen off (GameService + wake lock).
- `onPause` only auto-pauses if the service failed to start.
- Proximity haptics: from 120 m to 10 m, the vibration interval goes from 2,500 to 350 ms and the amplitude rises up to 255. In training, they fire when the pacer is close behind.

**Pause**: the game is ended with the **SlideToConfirmView** ("glisser pour terminer"), which leads to the ABANDON result.

## 5. Version history
| Version | Content |
|---|---|
| 0.3–0.5 | Original by the user (osmdroid, per-zombie OSRM), built on another PC |
| 0.6–0.8 | README cleanup, invulnerability + recenter button, end screen with trail + PNG share, local scoreboard, zombies following streets (Overpass graph, on-device pathfinding, multi-area cache, straight-line fallback, menu prefetch) |
| 0.9 | osmdroid → MapLibre 13.7.1 + OpenFreeMap dark, offline regions, 3D buildings toggle |
| 1.0 | Full redesign (the user found the old one "vraiment moche") |
| 1.1 | GPX + Health Connect export, zombie types, items (lure, adrenaline, life), Survival + Daily modes, 9 badges + km ranks |
| 1.2 | Slide-to-stop; progressive reachable bags + direction pill; private roads excluded (cache v2); copied from Break A Leg: bonus caches, energy shove, ammo/shoot, glue, day/night, road-density horde, Lièvre mode, proximity haptics, pocket mode, weekly goal, 3 badges, safety reminder |

**v1.2 verified on the emulator**
- Menu, single bag + pill, next bag spawning, bonus cache → lure.
- Shove ("3 ZOMBIES REPOUSSÉS"), 25 s with the screen off.
- Slide-to-stop (a tap or a partial slide is ignored).
- Lièvre HUD and result, scores sheet.

**v1.2 not seen on screen** (unit tests only): shoot, glue on the map, night mode, the haptics themselves.

**Known limitations**
- In Lièvre, when the pacer is ahead its marker sits on the player, because it can only run on the player's own track; only the gap text shows its lead.
- The first launch of v1.2 re-downloads the road graph once per area (cache v2).

## 6. Design system (v1.0; keep it)
- **Palette** (`values/colors.xml`):
  - `night_900..500` backgrounds;
  - `toxic` #B4F03C lime = primary/player;
  - `blood` #FF3B3B = danger/zombies;
  - `loot` #FFB020 amber = bags/pacer;
  - `bonus` #FF4FD8FF cyan;
  - `glue` #FF3FD0C9;
  - `zombie_runner` / `_screamer` / `_stalker`;
  - text `ink` / `ink_muted` / `ink_faint`;
  - `glass` / `glass_stroke` for HUD cards.
- **Typography**: Bebas Neue for titles (`res/font/bebas_neue.ttf`, OFL; license in `assets/licenses`).
- **Styles** (`themes.xml`):
  - `TextAppearance.RM.{Display, Headline, Stat, Caption, Body}`;
  - `Widget.RM.Button.{Primary, Tonal, Hud, Item, Toggle}`, `Widget.RM.Card`, `Widget.RM.Slider`;
  - `RM.RuleTitle` / `RM.RuleBody`, bottom sheet styles.
- **Icons**: vector drawables `ic_*`. Map symbols are `ic_map_*`. Arrow: `ic_arrow_up`.
- **Launcher icon**: adaptive, with a monochrome layer.
- **UI rules**:
  - The HUD uses glass cards. Banners via `showBanner`.
  - Titles are uppercase. Keep labels short: "TROP LENT…" exists because a longer title wrapped.

## 7. Backlog / ideas (not picked yet; propose, let the user choose)
**Gameplay ideas**
- **N-km loop route**: bags placed so the run loops back to the start at the target distance.
- **Ghost of the personal best**: race the user's best past run instead of a fixed pace.
- **Territory**: streets already run get colored, to encourage exploring.
- Fix the pacer marker when the pacer is ahead (extrapolate along the heading).
- Field-test on the Pixel what the emulator could not show: shoot, glue, night, haptics, real GPS noise, battery in pocket mode.

**Tech debt**
- Update core-ktx, appcompat, activity and material.
- targetSdk 37 (lint OldTargetApi).
- A real applicationId instead of `com.example.zombie_map`.

**Play Store prep**
- Release signing.
- 512 px icon PNG, regenerated from the `ic_launcher` vectors.
- Store listing and privacy policy (location + Health Connect).
