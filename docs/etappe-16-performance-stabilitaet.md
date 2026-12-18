# Etappe 16 – Performance und Stabilität

**Stand:** 18. Dezember 2026

## Ziel

Ressourcenverbrauch messen und unnötige Last entfernen, ohne die
Nur-Lese-Grenze, die ereignisgesteuerte Live-Aktualisierung oder die
15-Minuten-Widget-Planung zu verändern.

## Umgesetzte Maßnahmen

- **„Verbinde …“ auch bei veralteten/fehlenden aktuellen Werten und
  Verbindungsverlust:** Das Dashboard zeigt die lokalisierte Nachricht mit
  dem kleinen Spinner jetzt nicht nur bei `current == null`, sondern immer
  dann, wenn kein einziger Messwert den Status `CURRENT` hat (z. B. nach dem
  Aufwachen aus dem Standby, solange nur veraltete Cache-Werte vorliegen)
  oder die Live-Verbindung gerade aufgebaut bzw. wiederverbunden wird
  (`CONNECTING`/`RECONNECTING`, z. B. nach dem Ausschalten von WLAN).
  Vorhandene Werte bleiben darunter sichtbar und als nicht aktuell
  gekennzeichnet. Reine Hilfsfunktionen `hasCurrentMeasurements` und
  `shouldShowConnecting` in `DashboardScreen.kt`.
- **Dauerhafte Dashboard-Animationen entfernt:** Der pulsierende blaue Blitz
  und die pulsierenden Fluss-Pfeile in `DashboardVisuals.kt` liefen über
  `rememberInfiniteTransition`/`animateFloat` mit 60 fps dauerhaft, solange
  das Dashboard sichtbar war. Sie sind jetzt statisch (feste Skalierung,
  Pfeiltransparenz 0,85). Es gibt im Dashboard keine dauerhafte
  Neuzeichnung mehr; die einzige verbleibende Animation ist der kleine
  `CircularProgressIndicator` in der „Verbinde …“-Anzeige, solange keine
  aktuellen Werte vorliegen.
- **Recomposition:** Die Dashboard-Oberfläche beobachtet weiterhin genau
  einen `StateFlow` (`DashboardUiState`); Messwertänderungen aktualisieren
  nur die betroffenen Werte. Die Altersprüfung (`withFreshness`) läuft bei
  jeder Zustandsänderung einmal über die feste `DataPoint`-Menge (wenige
  Einträge). Es wurden keine zusätzlichen `LaunchedEffect`-Schleifen,
  Timer oder pro Frame laufenden Zustände ergänzt.
- **Netzwerk/API-Häufigkeit:** Unverändert kein periodisches REST-Polling der
  Live-Werte. REST-Aufrufe entstehen nur beim Öffnen/Aktivieren des
  Dashboards, beim manuellen Refresh, beim einmaligen Anlageninfo-Abruf für
  die MQTT-Verbindung, nach einem MQTT-Reconnect (Resync) sowie für den
  Energieblock einmal pro Minute bei sichtbarem Vordergrund-Dashboard.
  MQTT bleibt ereignisgesteuert (Keepalive alle 30 s, Update-Bündelung
  150 ms, nur Vordergrund). Widgets laufen über einen gemeinsamen
  WorkManager-Job mit 15-Minuten-Mindestintervall.
- **Bibliotheken:** Die Laufzeitabhängigkeiten in `gradle/libs.versions.toml`
  und `app/build.gradle.kts` wurden geprüft; jede wird benötigt (Compose/
  Material 3/Activity, OkHttp, Kotlinx Serialization/Coroutines, Paho MQTT,
  Glance, WorkManager). Es wurden keine Bibliotheken ergänzt und keine
  ungenutzten gefunden.

## Messungen und Prüfergebnisse

| Messgröße | Ergebnis | Art der Prüfung |
|---|---|---|
| Kaltstart | nicht auf Gerät messbar (kein Emulator/KVM/Gerät in der Umgebung) | offen – manuelle Geräteprüfung |
| RAM-Verbrauch | nicht auf Gerät messbar | offen – manuelle Geräteprüfung |
| CPU im Dashboard/Leerlauf | dauerhafte Dashboard-Animationen entfernt; keine Timer/Threads im App-Code; MQTT/Energieblock nur im Vordergrund | statische Code-Prüfung + Regressionstest |
| Netzwerk/API-Häufigkeit | kein 3-Sekunden-Polling; Energieblock 60 s; MQTT-Keepalive 30 s; Widgets 15 min | bestehende Tests (`RegressionGuardsTest`, `DashboardControllerTest`, `EnergySummaryRefreshTest`, `WidgetUpdatePlanTest`) |
| Speicherlecks | Sitzungen/Jobs werden bei `onStop`, Anlagen-/Tokenwechsel und Widget-Entfernung beendet; gemeinsamer `OkHttpClient` | statische Prüfung + bestehende Lifecycle-Tests |
| Debug-APK-Größe | 12.967.512 Bytes (ca. 12,4 MiB) | lokaler Build (`app-debug.apk`) |

## Grenzen und offene Geräteprüfungen

- Es stand kein Android-Gerät und kein Emulator (kein KVM) zur Verfügung;
  Kaltstartzeit, RAM-Verbrauch, realer CPU-/Akkuverbrauch im Dashboard und
  im Leerlauf sowie Speicherlecks bei wiederholter Nutzung konnten daher
  nicht auf einem realen Gerät gemessen werden. Die Roadmap-Abnahme
  „Messungen auf einem realen Android-Gerät“ bleibt offen und ist auf einem
  Gerät nachzuholen (z. B. `adb shell am start -W`, Android Studio Profiler,
  `dumpsys meminfo`, `dumpsys cpuinfo`, `adb shell dumpsys batterystats`).
- Kein Live-Broker-/Anlagentest; das echte Token und die echte Anlage wurden
  nicht verwendet.
- Die sichtbare Darstellung der „Verbinde …“-Anzeige über veralteten Werten
  und der statischen Pfeile/Blitz ist nur statisch/Unit-getestet, nicht
  visuell auf einem Gerät geprüft.

## Abschlusslauf

- `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → erfolgreich.
- **307 Tests in 35 Suiten, 0 Fehler, 0 übersprungen.**
- **Lint: 0 Errors, 16 bekannte Warnungen** (Versionshinweise AGP/Compose/Activity/Glance/WorkManager, `MissingApplicationIcon`).
- Debug-APK: 12.967.512 Bytes (ca. 12,4 MiB).
- Ein zuvor timing-anfälliger bestehender Controller-Test wurde auf den asynchronen UI-Zustand synchronisiert.
- Kein Live-Broker-/Anlagentest, keine visuelle Geräteprüfung; das echte Token
  und die echte Anlage wurden nicht verwendet.

## Nachtrag Etappe 18 (18. Dezember 2026)

- Auf Wunsch wurde die Pulsanimation des Mittelkreises und der Fluss-Pfeile
  wieder eingebaut, jetzt aber ressourcenschonend: 10 statt 60
  Aktualisierungen pro Sekunde (100 ms), Pause bei `ON_PAUSE`/`ON_STOP` und
  Zustandslesen erst im Draw-/Layer-Lambda (keine Recomposition des
  Dashboards). Die erwartete Reduktion der Neuzeichnungen beträgt damit etwa
  Faktor 6; eine reale CPU-Messung auf einem Gerät bleibt mangels Gerät offen.
  Die übrigen Maßnahmen aus Etappe 16 (kein REST-Polling, ein Zustandsfluss,
  keine Zusatzbibliotheken außer der bereits transitiv vorhandenen
  `lifecycle-runtime-compose`) bleiben bestehen.
