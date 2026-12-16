# Vlowstate – Technische Entscheidungen

**Stand:** 16. Dezember 2026

## Android-Grundkonfiguration

- **Application ID / Namespace:** `io.github.tobuff.vlowstate` (endgültig festgelegt; basiert auf dem GitHub-Konto `tobuff`, keine erfundene Domain).
- **App-Name:** Vlowstate
- **minSdk 26 (Android 8.0):** vom Auftraggeber freigegeben. Begründung: breite Geräteabdeckung, moderne Compose-/Material-3-Unterstützung, Android Keystore mit AES-GCM für die spätere Token-Verschlüsselung ohne Legacy-Fallbacks. Ältere Geräte unter Android 8.0 werden nicht unterstützt.
- **targetSdk / compileSdk 35 (Android 15):** entspricht der installierten stabilen SDK-Plattform und den Build-Tools 35.0.0 der lokalen Toolchain und wird von AGP 8.7.2 vollständig unterstützt. `targetSdk = compileSdk = 35` stellt sicher, dass das aktuelle Verhalten (u. a. Edge-to-Edge, Berechtigungsmodell) geprüft wird.
- **Sprache/UI:** Kotlin, Jetpack Compose, Material 3.
- **Buildsystem:** Gradle 8.9 (Kotlin DSL) mit Version Catalog `gradle/libs.versions.toml`.
- **Java-Ziel:** Java 17 (compileOptions, jvmTarget, JDK 17).

## Versionen

| Komponente | Version | Begründung |
|---|---|---|
| Gradle | 8.9 | lokal vorhandene, kompatible Distribution; unterstützt von AGP 8.7.2 |
| Android Gradle Plugin | 8.7.2 | stabile, lokal verfügbare Version; unterstützt compileSdk 35 |
| Kotlin | 2.0.21 | stabile, lokal verfügbare Version; Compose-Compiler-Plugin enthalten |
| Compose Compiler Plugin | 2.0.21 | entspricht Kotlin-Version |
| Compose BOM | 2024.10.01 | stabile, lokal verfügbare Compose-Versionen |
| activity-compose | 1.9.3 | stabile Basis für eine einzelne Compose-Activity |
| material3 | über BOM | Material-3-Oberfläche |
| compose-ui | über BOM | Compose-UI-Abhängigkeit |

Alle Versionen sind stabile Releases ohne Preview-/Alpha-Kennzeichnung. Weitere Bibliotheken (z. B. HTTP, JSON, DataStore, WorkManager) werden erst in den dafür vorgesehenen Etappen nach Bedarfs- und Lizenzprüfung ergänzt.

## Abhängigkeiten und Berechtigungen

- Aktuell nur die für die Startansicht nötigen Compose-/AndroidX-Bibliotheken.
- **Berechtigungen:** Seit Etappe 5 enthält das Manifest ausschließlich die normale Berechtigung `android.permission.INTERNET` für die ausschließlich lesenden HTTPS-Aufrufe an die VRM-API. `android:usesCleartextTraffic="false"` erzwingt HTTPS. Die Bibliothek `androidx.core` (transitiv über activity-compose) ergänzt automatisch die app-interne Signature-Berechtigung `io.github.tobuff.vlowstate.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; sie schützt nur dynamische Broadcast-Receiver innerhalb der eigenen App und ist keine zusätzliche System- oder Nutzerberechtigung.
- **Backup-Ausschluss:** `android:allowBackup="false"` sowie `android:fullBackupContent="@xml/backup_rules"` und `android:dataExtractionRules="@xml/data_extraction_rules"`. Die Token-SharedPreferences-Datei `vlowstate_token.xml` ist darin von Cloud-Backup und Geräteübertragung ausgeschlossen.
- Keine Google-Play-Services-Abhängigkeit, keine Tracking-/Analytics-Bibliotheken.

## Projektstruktur (Etappe 2)

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`
- `gradle/libs.versions.toml`, Gradle-Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/…`)
- `app/build.gradle.kts`, `app/proguard-rules.pro`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/io/github/tobuff/vlowstate/MainActivity.kt`
- `app/src/main/java/io/github/tobuff/vlowstate/ui/theme/Theme.kt`
- Ressourcen: `app/src/main/res/values/strings.xml`, `themes.xml`, `values-night/themes.xml`

## Build lokal

Mit JDK 17 und Android SDK 35:

```bash
ANDROID_HOME=/pfad/zum/android-sdk ./gradlew :app:assembleDebug
```

APK-Ausgabe: `app/build/outputs/apk/debug/app-debug.apk`.

Hinweis: In dieser Umgebung sind JDK/SDK/Gradle unter `.tools/` außerhalb des Repositories installiert; die Pfade sind nicht Teil des Projekts. Der Gradle-Wrapper verwendet die offizielle Gradle-8.9-Distribution.

## VRM-API-Client (Etappe 4)

- Isoliertes Paket `io.github.tobuff.vlowstate.data.vrm`: `VrmApiConfig`, `VrmApiClient`, `VrmApiResult`, `VrmApiError`, `VrmUser`.
- Zentrale Basisadresse `https://vrmapi.victronenergy.com/v2/` in `VrmApiConfig`.
- Authentifizierung ausschließlich per Header `x-authorization: Token <TOKEN>`; kein Bearer, keine Anmeldung mit Passwort.
- In Etappe 4 ist nur der dokumentierte, ungefährliche GET-Aufruf `GET /users/me` implementiert. Es gibt keine POST/PUT/PATCH/DELETE-Methoden und keine Steuerungsfunktionen.
- JSON mit Kotlin Serialization, unbekannte Felder werden ignoriert; sensible Felder wie Name/E-Mail werden nicht in das Modell übernommen.
- Timeouts: 10 s Connect, 15 s Read, 10 s Write, 20 s Call; begrenzte Wiederholungen (max. 3 Versuche) bei 429, 5xx, Timeout und Netzwerkfehlern; bei 429 wird `Retry-After` beachtet (auf 60 s begrenzt).
- Keine Logging-Interceptoren und keine Token-Ausgabe; Fehlermeldungen maskieren den Token zusätzlich als `[redacted]`.
- Unit-Tests mit MockWebServer (GET + Header, 401, 403, 429, 5xx, Timeout, Offline, ungültiges JSON, Redaktion, Basis-URL).
- Der Client ist noch nicht an die Oberfläche angebunden; Token-Eingabe/-Speicherung folgt in Etappe 5.

## Token-Verwaltung (Etappe 5)

- Paket `io.github.tobuff.vlowstate.data.token` mit `TokenCipher`, `KeystoreTokenCipher`, `TokenPayloadCodec`, `TokenStorage`, `SharedPreferencesTokenStorage`, `TokenRepository` und `TokenSetupCoordinator` sowie UI in `ui/token/TokenSetupScreen.kt`.
- Einrichtungstext mit Anleitung `VRM → Preferences → Integrations → Access tokens`, Hinweis auf einmalige Anzeige und Widerruf sowie ausdrücklichem Hinweis, dass niemals das VRM-Passwort abgefragt wird; Link auf das VRM-Portal.
- Token-Eingabefeld zeigt den Token auf Wunsch des Auftraggebers im Klartext an, damit er zuverlässig eingefügt und geprüft werden kann; ein Hinweis unter dem Feld warnt vor Mitlesern. Die Eingabe wird absichtlich nicht in `rememberSaveable` gehalten und nach erfolgreicher Speicherung geleert. Der eingegebene Token wird weiterhin niemals geloggt oder in Fehlermeldungen übernommen.
- Validierungsfehler (z. B. ungültiger Token) erscheinen direkt über dem Token-Eingabefeld. Die Token-Ansichten sind senkrecht scrollbar und berücksichtigen die Bildschirmtastatur (`imePadding`), damit die Schaltflächen auch bei geöffneter Tastatur erreichbar bleiben.
- Validierung ausschließlich über `GET /users/me`; alle Fehler werden als feste, verständliche Texte angezeigt, ohne Server-Rohtexte oder Token-Werte zu übernehmen.
- Verschlüsselung mit AES-256-GCM über einen nicht exportierbaren Schlüssel im Android Keystore (Alias `vlowstate_token_key`, zufällige 96-Bit-IV pro Verschlüsselung, GCM-Tag 128 Bit). Keine Verwendung von `EncryptedSharedPreferences`/`EncryptedFile`; kein Klartext-Fallback.
- Ablage ausschließlich als Base64 aus Version (1 Byte) + IV (12 Byte) + Ciphertext inkl. Tag in privaten SharedPreferences (`vlowstate_token.xml`, Schlüssel `token_ciphertext`).
- `commit()` in `SharedPreferencesTokenStorage` wird bewusst synchron auf dem IO-Dispatcher verwendet, damit Speichern und Löschen dauerhaft abgeschlossen sind; die Lint-Unterdrückung `ApplySharedPref` ist an dieser Stelle begründet.
- Token ersetzen: Der neue Token wird erst nach erfolgreicher Prüfung gespeichert und überschreibt dann den alten Ciphertext. Token löschen: Ciphertext wird entfernt und der Keystore-Schlüssel gelöscht; eine Bestätigung ist vorgeschaltet.
- Bei fehlendem oder ungültigem Keystore-Schlüssel bzw. nicht entschlüsselbarem Ciphertext wird der unlesbare Ciphertext entfernt und der Nutzer zur erneuten Eingabe aufgefordert; es wird niemals Klartext gespeichert.
- Tests: JVM-Unit-Tests mit Fake-Cipher/Fake-Storage für Ablauf, Ciphertext-only-Ablage, Neustart-Simulation, Ersetzen, Löschen, Keystore-/Entschlüsselungsfehler, API-Fehlerfälle sowie statische Prüfung von Manifest- und Backup-Regeln. Die echte Android-Keystore-Verschlüsselung, der echte App-Speicherinhalt sowie Backup/Restore müssen auf einem Android-Gerät geprüft werden (in der Entwicklungsumgebung kein Emulator/kein KVM verfügbar).

## Anlagenliste und Mehrfachanlagen (Etappe 6)

- Paket `io.github.tobuff.vlowstate.data.installations` mit `InstallationSelectionStorage`, `SharedPreferencesInstallationSelectionStorage` und `InstallationCoordinator` sowie UI in `ui/installations/InstallationScreen.kt` und Wurzel-Navigation in `ui/VlowstateApp.kt`.
- Anlagen werden dynamisch über `GET /users/me` (Benutzer-ID) und `GET /users/{idUser}/installations?extended=1` abgerufen; es ist keine Site-ID und keine bestimmte Anlage im Quellcode hinterlegt.
- Die Anlagenliste zeigt alle mit dem Token zugänglichen Anlagen. Die Auswahl einer Anlage wird als Standardanlage in privaten SharedPreferences (`vlowstate_installation`, Schlüssel `selected_site_id`) gespeichert und nach einem Neustart wiederhergestellt; Anlagenwechsel ist durch Auswahl einer anderen Anlage möglich. Eine nicht mehr zugängliche gespeicherte Auswahl wird verworfen.
- Leere Liste, ungültiger/fehlender Token, fehlende Rechte (403), Rate Limit, Serverfehler, Timeout, Offline und unerwartete Antworten werden als feste, verständliche Texte dargestellt. Es werden nur lesende GET-Aufrufe verwendet.
- Token-Verwaltung (ersetzen/löschen) bleibt über die Anlagenansicht erreichbar.
- Tests: JVM-Unit-Tests mit MockWebServer für GET-Pfad/Header, Mehrfachanlagen, leere Liste, 401/403, Token-Redaktion, Persistenz der Standardanlage über Neustart, Anlagenwechsel, ungültige/stale Auswahl sowie eine statische Prüfung auf fehlende feste Site-IDs im Quellcode. Die echte Darstellung auf Geräten (Scrollen mit Tastatur, Anlagenwechsel, Neustart) ist manuell zu prüfen.

## Datenmodell und Datenpunkt-Erkennung (Etappe 7)

- Paket `io.github.tobuff.vlowstate.domain.model` mit `Installation`, `Measurement`, `MeasurementSeries`, `MeasurementPoint`, `MeasurementSnapshot`, `DataPoint`, `MeasurementUnit`, `MeasurementKind`, `DataStatus` und `Timestamp`. Zeitstempel werden intern einheitlich in Millisekunden gehalten; `Timestamp.fromSeconds` und `Timestamp.fromMillis` trennen die in der API bestätigten Einheiten (`/installations?extended=1` in Sekunden, `/stats` in Millisekunden) explizit.
- `DataStatus` unterscheidet `CURRENT`, `STALE`, `UNAVAILABLE`, `UNKNOWN` und `INVALID`. Fehlende Schlüssel, `false`, `null` und leere Reihen ergeben `UNAVAILABLE` mit `value = null` und werden niemals zu `0`; `0.0` bleibt ein gültiger Wert. Unbekannte Codes werden ohne Absturz als `UNKNOWN` erfasst. Vorhandene, aber nicht lesbare Werte oder Reihen werden `INVALID`. `Measurement` erzwingt per `init`, dass gültige Werte einen endlichen Zahlenwert und nicht verfügbare/ungültige Werte keinen Wert haben.
- `MeasurementKind` trennt Momentanwert (`CURRENT`), von VRM gelieferten 15-Minuten-Mittelwert (`AVERAGE_15_MIN`, mit `windowSeconds = 900`) und letzten verfügbaren Wert (`LAST_VALUE`). Der Zeitstempel eines Stats-Punkts ist der Beginn des 15-Minuten-Fensters.
- Veraltete Werte werden über `MeasurementSnapshot.withFreshness(nowEpochMillis, maxAgeMillis)` markiert. Das Aktualitätsfenster wird vom Aufrufer festgelegt (keine fest verdrahtete Annahme in der Übersetzung); `STALE` behält Wert und Zeitstempel.
- `VrmStatsTranslator` übersetzt rohe Stats-Antworten ausschließlich lesend in das Modell und unterstützt sowohl das Objekt-Schema (`type=venus`/`live_feed`) als auch instanzgruppierte Arrays (`show_instance`). Erkannte Codes sind ausschließlich in `docs/api-spezifikation.md` bestätigte Codes:
  - Batterie-SoC: `bs` (%)
  - PV-Leistung: `solar_yield`, falls verfügbar sonst `Pdc` (W)
  - Verbrauch: `consumption`, falls verfügbar sonst `ac_loads` (W)
  - Netzbezug: `grid_history_from` (kWh je 15-Minuten-Bucket, reine Bezugsenergie)
  - Netzeinspeisung: `grid_history_to` (kWh je 15-Minuten-Bucket)
  - Netto-Netzleistung: `from_to_grid`, falls verfügbar sonst `grid_meter` (W, vorzeichenbehaftet: positiv = Bezug, negativ = Einspeisung)
- Netzbezug (`grid_history_from`) und Netto-Netzleistung (`from_to_grid`/`grid_meter`) sind getrennte `DataPoint`-Werte mit unterschiedlichen Einheiten und werden niemals ineinander umgerechnet. Ein negatives Vorzeichen der Netto-Netzleistung bleibt erhalten.
- Derselbe Code in mehreren Instanzgruppen ist ohne weitere Semantik nicht eindeutig auswertbar und wird als `INVALID` behandelt.
- `VrmInstallation.toDomain()` übersetzt die Anlagenliste in das interne Modell (`timezone`, `last_timestamp` in Sekunden, `hasMains`, `hasGenerator`); `InstallationCoordinator` und die Anlagenansicht verwenden nur noch das Domain-Modell. `VrmInstallation` bleibt ein reines API-DTO.
- Tests: anonymisierte Fixtures unter `app/src/test/resources/fixtures/` (`stats_venus_15min.json`, `stats_live_feed_15min.json`, `stats_instances.json`, `installations_extended.json`) sowie Unit-Tests für Einheiten, Vorzeichen, `false`/`null`/fehlende Werte, echte Nullwerte, unbekannte Codes, fehlerhafte Werte, kaputtes JSON, API-Fehler, Instanzgruppen, unterschiedliche Anlagenkonfigurationen, Aktualitätsstatus und Sekunden-/Millisekunden-Zeitstempel.

## Live-Datenabruf und Messwert-Repository (Etappe 8)

- `VrmApiClient.getStats(idSite, startSeconds, endSeconds, VrmStatsType)` ruft ausschließlich `GET /installations/{idSite}/stats` mit `start`, `end`, `type=venus` oder `type=live_feed` und `interval=15mins` ab. Der Client begrenzt den Zeitraum auf die dokumentierten maximal 31 Tage und übersetzt die Antwort über `VrmStatsTranslator` in ein `MeasurementSnapshot`; es gibt weiterhin keine schreibenden HTTP-Methoden.
- Neues Paket `data.measurements` mit `MeasurementRepository`, `MeasurementRepositoryState`, `MeasurementLoadResult` und `MeasurementLoadError`. Die App-weite Einzelinstanz liegt in `VlowstateApplication` und ist damit die gemeinsame Datenquelle für App und spätere Widgets.
- Abruf: Standardanlage über `refreshSelected()` oder explizit `refresh(siteId)`. Pro Abruf werden nacheinander `type=venus` und danach `type=live_feed` für ein auf 15-Minuten-Grenzen (UTC, 900 s) ausgerichtetes 24-Stunden-Fenster geladen; keine parallelen Doppelabrufe. Für die gewählte Anlage läuft höchstens ein Abruf gleichzeitig; parallele Aufrufer warten per Single-Flight (`Mutex` + `CompletableDeferred`) auf dasselbe Ergebnis. Ein späterer manueller `refresh` startet wieder einen neuen Abruf.
- Zusammenführung: `venus` liefert SoC, PV, Verbrauch und Netto-Netzleistung, `live_feed` die Energie-Register je 15-Minuten-Bucket. Es wird nur der jeweils verfügbare Datenpunkt gewählt; Netzbezug (`grid_history_from`) und Netto-Netzleistung (`from_to_grid`/`grid_meter`) bleiben getrennt. Punkte außerhalb des Fensters und ein zusätzlicher laufender Bucket am Fensterende (`timestamp >= end`) werden verworfen; eine Reihe ohne vollständigen Bucket gilt als nicht verfügbar.
- Zeitstempel/Status: `SiteMeasurements` enthält den ausgewerteten `MeasurementSnapshot`, `fetchedAt` (Zeitpunkt des erfolgreichen Abrufs) und das Aktualitätsfenster. Die Freshness-Auswertung markiert ältere gültige Werte als `STALE`; das Standardfenster beträgt vorläufig und konfigurierbar 45 Minuten. `MeasurementRepositoryState` stellt `StateFlow` mit `isLoading`, `current`, `error` und `lastUpdatedAt` bereit. Bei einem Fehler bleibt der letzte erfolgreiche Stand in `current` erhalten, damit die Oberfläche ihn als veraltet/offline kennzeichnen kann; eine persistente Offline-Ablage folgt in Etappe 10.
- Fehler-/Zustandsabbildung: `NO_SITE_SELECTED`, `TOKEN_MISSING`, `TOKEN_UNREADABLE`, `UNAUTHORIZED`, `FORBIDDEN`, `RATE_LIMITED`, `SERVER_ERROR`, `TIMEOUT`, `OFFLINE` und `INVALID_RESPONSE`. Lade-, Fehler- und Offline-Zustände sind über den Repository-State abgebildet; die sichtbare Dashboard-Oberfläche mit manueller Aktualisierung folgt in Etappe 9.
- Live-Prüfung (16. Dezember 2026, ausschließlich lesende GET-Aufrufe mit persönlichem Token, ohne Angabe von Anlagen-ID, Name oder Token): `/users/me`, `/users/{idUser}/installations?extended=1` und beide Stats-Typen lieferten HTTP 200; 96 Venus-Buckets, `live_feed` mit 97 `total_consumption`-Buckets inklusive laufendem Bucket am Fensterende; SoC/PV/Verbrauch/Netzwerte in plausiblen Größenordnungen, `Pdc` nicht verfügbar. Der Vergleich der 15-Minuten-Mittel mit den Momentanwerten aus `extended` zeigt erwartete Abweichungen wegen unterschiedlicher Zeitbezüge; ein visueller Abgleich mit dem VRM-Portal steht beim Auftraggeber aus.
- Tests: MockWebServer-Tests für GET-Pfad/Query/Header, Übersetzung, 401/403/5xx, Offline/Netzwerkunterbrechung, Ladezustand, Fehlerzustand mit erhaltenem letztem Stand, manuelle Wiederholung, parallele Aufrufer mit nur zwei Requests, Fensterausrichtung, Verwerfen des laufenden Buckets und Freshness-Auswertung.

## MVP-Dashboard (Etappe 9)

- Paket `ui.dashboard` mit `DashboardScreen.kt` (Compose) und `DashboardFormatter.kt` (reine Formatierungs-/Statuslogik). Die Wurzel-Navigation `ui/VlowstateApp.kt` kennt nun `DASHBOARD`: Nach erfolgreicher Anlagenauswahl führt „Weiter zum Dashboard“ dorthin; beim App-Start mit gespeicherter Standardanlage öffnet die App direkt das Dashboard, sonst die Anlagenliste.
- Angezeigt werden Batterie-Ladezustand (%), PV-Leistung (W), Verbrauch (W), Netzbezug aus `grid_history_from` (kWh je 15-Minuten-Bucket) und die vorzeichenbehaftete Netzleistung aus `from_to_grid`/`grid_meter` (W, positiv = Bezug, negativ = Einspeisung). Fehlende Werte erscheinen als „Nicht verfügbar“ in Grau und niemals als `0`; `0` bleibt ein gültiger Messwert.
- Einheitliche Statusdarstellung je Karte: „Aktuell“ (gültig innerhalb des Aktualitätsfensters), „Veraltet“ (gültig, aber älter) und „Nicht verfügbar“ (nicht verfügbar, unbekannt oder ungültig). Zusätzlich werden Wertzeitpunkt (Beginn des 15-Minuten-Buckets), Anlagenname, Zeitpunkt der letzten erfolgreichen Aktualisierung und der Hinweis auf 15-Minuten-Mittelwerte angezeigt.
- Der Anlagenname kommt aus dem zuletzt erfolgreich geladenen Anlagenbestand (`InstallationCoordinator.resolveSiteName`); fehlt er, wird „Ausgewählte Anlage“ angezeigt. Es wird niemals eine Site-ID als Name dargestellt.
- Manuelle Aktualisierung über „Jetzt aktualisieren“ ruft `MeasurementRepository.refreshSelected()` auf; zusätzlich aktualisiert das Dashboard automatisch im Sekundentakt (siehe Etappe 10). Währenddessen bleibt der letzte Stand sichtbar. Bei API-/Netzwerkfehlern bleiben die zuletzt erfolgreich geladenen Werte mit verständlicher Fehlermeldung stehen; die Aktualitätsbewertung wird beim Anzeigen neu gegen die aktuelle Uhrzeit geprüft, sodass ältere Werte als „Veraltet“ erscheinen. Bei fehlendem Token/ungültigen Rechten erscheinen die bereits etablierten verständlichen Fehlertexte ohne Server-Rohtexte oder Token.
- Layout: scrollbare Karten; ab 600 dp Bildschirmbreite zweispaltig, darunter einspaltig. Die Oberfläche verwendet ausschließlich die bestehende `MeasurementRepository`-Datenquelle (nur lesende GET-Aufrufe, unverändert aus Etappe 8).
- Tests: JVM-Unit-Tests für `DashboardFormatter` (SoC in %, Leistung in W mit Gruppierung, negatives Vorzeichen, kWh mit zwei Dezimalstellen, echter Nullwert, veralteter Wert, nicht verfügbare/unbekannte/ungültige Werte ohne Zahlenwert, Statusabbildung, Zeitstempel in lokaler Zeitzone) sowie für `resolveSiteName` (Cache-Nutzung ohne erneuten Abruf, `null` bei Fehler).

## Lokaler Messwert-Cache und Offline-Verhalten (Etappe 10)

- Neues Paketbestandteil `data.measurements`: `MeasurementCacheStorage`, `NoOpMeasurementCacheStorage`, `SharedPreferencesMeasurementCacheStorage` und `MeasurementCacheCodec`.
- Der zuletzt erfolgreich abgerufene Stand wird je Anlage als versioniertes JSON in privaten SharedPreferences (`vlowstate_measurement_cache`, Schlüssel `site_<siteId>`) gespeichert. Enthalten sind ausschließlich Messwerte, Datenpunktkennung, Quelle, Art, Status, Zeitbezug (`fetchedAt`, Punkzeitstempel, Aktualitätsfenster) und unbekannte API-Codes – **keine Zugangsdaten, Tokens oder Authentifizierungsheader**. Die Ablage nutzt `apply()` (nicht blockierend) und ist nicht Teil von Backups (`android:allowBackup="false"`).
- Beim Öffnen des Dashboards lädt `MeasurementRepository` für die gewählte Anlage zuerst den gespeicherten Stand, bevor der Netzwerkabruf beginnt. Die Aktualität wird dabei immer gegen die aktuelle Uhrzeit neu bewertet: Ein alter Cache-Stand wird als „Veraltet“ mit erhaltenem Wert und ursprünglichem Zeitstempel angezeigt und niemals als „Aktuell“ ausgegeben. Fehlt der Cache oder ist er beschädigt, bleibt der Stand leer; es werden keine Ersatzwerte oder `0` erzeugt.
- Nach jedem erfolgreichen Abruf wird der Stand gespeichert. Ein Fehler beim Schreiben des Caches verhindert den erfolgreichen Abruf nicht. Bei einem Netzwerkfehler bleibt der zuletzt geladene bzw. gecachte Stand in `current` mit `lastUpdatedAt = fetchedAt` erhalten; bei erfolgreicher Wiederverbindung ersetzt der neue Abruf den Stand und aktualisiert den Cache.
- `MeasurementCacheCodec` validiert Version, Anlagen-ID, Zeitstempel, endliche Zahlenwerte, Status und Art. Kaputtes JSON, falsche Version/Anlagen-ID, fehlende Pflichtfelder oder inkonsistente Werte liefern `null` (kein Absturz, keine ungültigen Zahlen). Fehlende einzelne Reihen bleiben „Nicht verfügbar“; eine Reihe mit gültigem Status ohne Punkte wird als „Nicht verfügbar“ behandelt. Ein Cache ganz ohne verwertbaren Wert wird verworfen.
- Dashboard-Aktualisierung: Ein `LaunchedEffect` aktualisiert im festen Sekundentakt (`AUTO_REFRESH_INTERVAL_MILLIS = 1000`). Das Repository bleibt Single-Flight; parallele oder manuelle Aufrufe führen nicht zu doppelten gleichzeitigen Requests. Dadurch erscheinen Werte nach einer Wiederverbindung automatisch. Hinweis: Bei geöffnetem Dashboard sind das zwei lesende GET-Aufrufe pro Sekunde (Venus und Live-Feed); das liegt unter dem dokumentierten Durchschnitt von etwa drei Requests pro Sekunde, ist aber deutlich häufiger als die 15-Minuten-Datenauflösung. Die automatische Aktualisierung ist zentral über die Konstante anpassbar.
- Zeitstempel: „Zuletzt aktualisiert“ (`formatTimestamp`) und „Wert vom …“ (`formatValueTime`) zeigen nun Datum, Uhrzeit und Sekunden (`HH:mm:ss`).
- Tests: `MeasurementCacheTest` (Roundtrip, kaputtes JSON, falsche Version/Anlagen-ID, unvollständige Hülle, fehlende Reihen, ungültige Status-/Wert-/Zeitstempel-Einträge) und erweiterte `MeasurementRepositoryTest` (Cache ohne Zugangsdaten, Offline-Neustart mit veralteten Werten und Originalzeitstempel, beschädigter Cache, Offline→Wiederverbindung, Cache-Schreibfehler); `DashboardFormatterTest` prüft die Sekundenanzeige. Die echte SharedPreferences-Ablage, ein physischer Offline-Neustart und die sichtbare Sekundenaktualisierung auf einem Gerät müssen manuell geprüft werden (kein Emulator/KVM in der Entwicklungsumgebung).

## Live-Momentanwerte im Dashboard (Nachbesserung nach Etappe 10)

- Das Dashboard zeigt keine 15-Minuten-Mittelwerte mehr, sondern ausschließlich Live-Momentanwerte (Messwertart `MeasurementKind.CURRENT`, ohne Zeitfenster) aus `GET /users/{idUser}/installations?extended=1` (`extended[]`). Die 15-Minuten-Mittelwerte aus `/stats` (`type=venus`/`live_feed`, `interval=15mins`) bleiben im API-Client und in `VrmStatsTranslator` für die späteren Widgets erhalten; der App-Pfad (`MeasurementRepository`/Dashboard) ruft `/stats` nicht mehr auf.
- Abruf: Beim ersten Abruf bzw. nach einem Tokenwechsel werden `GET /users/me` und anschließend `GET /users/{idUser}/installations?extended=1` geladen; die Benutzer-ID wird nur im Arbeitsspeicher gehalten, sodass weitere Abrufe nur einen GET-Aufruf pro Aktualisierung benötigen. Bei HTTP 401/403 auf die gecachte Benutzer-ID wird diese verworfen und über `/users/me` neu ermittelt. Fehlt die gewählte Anlage in der Antwort, wird `FORBIDDEN` gemeldet.
- `VrmLiveMeasurementsTranslator` übersetzt `extended[]` in Momentanwerte: `bs` (%), `solar_yield` bzw. `Pdc` (W), `consumption` bzw. `ac_loads` (W) und `from_to_grid` bzw. `grid_meter` (W, vorzeichenbehaftet). `rawValue` darf Zahl oder numerischer String sein; Zeitstempel sind Sekunden (String oder Zahl) und werden über `Timestamp.fromSeconds` umgerechnet. Fehlt ein Eintrags-Zeitstempel, wird der dokumentierte `last_timestamp` der Anlage verwendet; ohne jeden Zeitstempel gilt die Reihe als `INVALID`. `false`, `null`, leere Strings und fehlende Einträge ergeben „nicht verfügbar“ ohne Wert, niemals `0`; `0` bleibt gültig. Doppelte Einträge für denselben Code ergeben `INVALID` (nicht eindeutig auswertbar).
- Dashboard: Die 15-Minuten-Karte „Netzbezug (15 min)“ (`grid_history_from`) wurde entfernt; angezeigt werden Batterie-Ladezustand, PV-Leistung, Verbrauch und vorzeichenbehaftete Netzleistung als Live-Werte. Der Hinweis unter den Karten erläutert die Live-Werte und dass 15-Minuten-Mittelwerte den Widgets vorbehalten sind.
- Cache-Version auf 2 erhöht: Ältere Cache-Dateien aus Version 1 (15-Minuten-Mittelwerte) werden verworfen und nicht als Live-Werte angezeigt.
- Live-GET-Prüfung (anonymisiert): `installations?extended=1` lieferte für die Referenzanlage `bs` (int), `consumption` (float), `solar_yield` (float), `from_to_grid` (float), jeweils mit Sekunden-Zeitstempel; keine schreibenden Aufrufe.
- Tests: neuer `VrmLiveMeasurementsTranslatorTest` (Live-Werte, Sekunden-Zeitstempel, String-/Zahlen-`rawValue`, Fallback-Codes, echter Nullwert, fehlende/false/null/leere Werte, Zeitstempel-Fallback, ungültige Werte, doppelte Codes) sowie aktualisierte Repository-/Cache-/API-Client-Tests.

## CI (Etappe 3)

- GitHub-Actions-Workflow `.github/workflows/ci.yml` läuft bei Push und Pull Request.
- Schritte: JDK 17 (Temurin), Android-SDK 35 mit Build-Tools 35.0.0, Debug-Build (`:app:assembleDebug`), Unit-Tests (`:app:testDebugUnitTest`), Android Lint (`:app:lintDebug`).
- Keine Release-Signatur, keine Secrets, keine produktiven Zugangsdaten; Workflow-Berechtigungen auf `contents: read` beschränkt.
- Schlägt ein Schritt fehl, endet der Job mit Fehlerstatus.
- Unit-Tests sind seit Etappe 4/5/6/7/8 vorhanden: VRM-API-Client, Token-Verwaltung, Anlagenverwaltung, Datenmodell/Übersetzung, Messwert-Repository sowie Manifest- und Backup-Regeln.

## Live-MQTT – Integrationsdesign (Neue Etappe C)

- Die vollständige Architekturentscheidung liegt in `docs/adr/ADR-001-live-mqtt.md`.
- **Wiederverwendung statt Parallelstruktur:** `TokenRepository` bleibt einzige Tokenquelle; `InstallationSelectionStorage`/`InstallationCoordinator` liefern die Anlage; `VrmApiClient` bleibt reiner GET-Client (Erweiterung um `VrmUser.email` nur im Speicher sowie `VrmInstallation.identifier` und `mqttHost`); `VrmLiveMeasurementsTranslator` bleibt für REST-Snapshot/Fallback; `MeasurementRepository` bleibt gemeinsame Datenquelle und erhält einen begrenzten Eingang für normalisierte Live-Updates; `MeasurementCacheCodec` wird in Etappe E auf Version 3 erweitert; `VrmStatsTranslator`/`/stats` bleiben unverändert den Widgets vorbehalten.
- **Neue Schichten in `data.live`:** `VrmMqttTransport` (dünner Bibliotheksadapter, nur typisierte Operationen, keine generische `publish`-Methode), `VrmNotificationTopicParser` (nur `N/<portal-id>/...` der aktiven Anlage, keine `W/`/`R/`-Unterstützung), `VrmNotificationTranslator` (Normalisierung, `null`/ungültige Payloads nie `0`), `ForegroundLiveCoordinator` (Vordergrund-Lifecycle, Verbindungszustände, Reconnect mit Backoff/Jitter, Token-/Anlagenwechsel, REST-Resync) und `VrmMqttConfig`.
- **MQTT-Bibliothek:** Eclipse Paho Java Client `org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5`, dual lizenziert EPL-2.0/EDL-1.0 (GPL-kompatibel), ohne transitive Abhängigkeiten (Jar ca. 242 KB), Android-tauglich, MQTT 3.1.1/QoS 0, TLS-Socket-Factory und Hostnameprüfung standardmäßig aktiv. Projekt nicht archiviert, aber letzte Release 2020; Kapselung im Adapter begrenzt Wechselaufwand. HiveMQ-Client (Netty/RxJava/Dagger) als unnötig groß verworfen; Paho Android Service und Eigenimplementierung verworfen. Die Abhängigkeit wird erst in Etappe D ergänzt.
- **Dynamischer Broker und Auth:** `mqtt_host` kommt aus `installations?extended=1`; kein fester Broker. Username = VRM-E-Mail aus `/users/me` (nur im Speicher, nie geloggt/gespeichert), Passwort = `Token <ACCESS_TOKEN>` aus `TokenRepository`; kein VRM-Passwort.
- **TLS:** offizielle `venus-ca.crt` aus `victronenergy/dbus-flashmq` (Master-Commit `88d485fe45a0573940a0d7ab84fa2827a467bb9d`, MIT, Datei-SHA-256 `cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710`) wird in Etappe D als Ressource eingebunden; strikte Zertifikats- und Hostnameprüfung, kein Trust-all. Hinweis: Android/Conscrypt-Verhalten gegenüber der nicht-kritischen `Basic Constraints`-Erweiterung der CA ist in Etappe D/I auf Gerät zu prüfen.
- **Topic-Zuordnung:** beobachtet und vorgesehen sind SoC `system/0/Dc/Battery/Soc`, PV `pvinverter/+/Ac/Power` bzw. `system/0/Dc/Pv/Power`, Verbrauch `system/0/Ac/Consumption/+/Power` (Phasen, Summenregel in Etappe E plausibilisieren), Netzleistung `grid/+/Ac/Power` bzw. `system/0/Ac/Grid/+/Power` (vorzeichenbehaftet, positiv = Bezug). Keine festen Geräteinstanzen, keine erfundenen Topics; unbekannte Topics werden ignoriert.
- **Initial-Snapshot/Fallback:** Kein GX-`R/keepalive` in der App, da `Monitor Only` nicht nachgewiesen ist. REST-Snapshot vor/parallel zum Abo und nach jedem Reconnect; danach nur ereignisgesteuerte MQTT-Updates. Die 1-Sekunden-REST-Schleife im Dashboard entfällt in Etappe F/G; kein 3-Sekunden-Polling. Bei MQTT-Ausfall bleiben letzte Werte sichtbar, aber als nicht live/veraltet gekennzeichnet; manueller REST-Refresh bleibt.
- **Datenmodell/Cache:** geplant sind `MeasurementSource` und `receivedAt` getrennt vom Messzeitpunkt `timestamp` (MQTT-Payloads haben keinen Messzeitstempel); Cache-Version 3 in Etappe E. `MeasurementKind` trennt weiterhin Momentanwert (`CURRENT`) von 15-Minuten-Mittel (`AVERAGE_15_MIN`); MQTT schreibt nur `CURRENT`, Widgets bleiben unabhängig.
- **Lifecycle:** Verbindung nur im Vordergrund bei gewählter Anlage und gültigem Token; Hintergrund beendet Verbindung/Abo/Retries sauber; kein Foreground Service, keine Benachrichtigungen, keine Hintergrund-Reconnects. Netzwerkwechsel-Erkennung über `NetworkCallback` ist für Etappe G vorgesehen (dann normale Berechtigung `ACCESS_NETWORK_STATE`, nicht jetzt ergänzt).
- **Testszenarien:** in der ADR Abschnitt 6 für Etappen D–I festgelegt (TLS-/Auth-Fehler, Topic-Parser, Payload-Randfälle, kein `W/`/Publish, Merge/Cache, Lifecycle/Reconnect/Token/Anlage, UI/Status, Regression).
- **Umfang Etappe C:** ausschließlich Dokumentation; keine Code-, Build- oder Abhängigkeitsänderung.

## Live-MQTT-Client (Neue Etappe D)

- **Isoliertes Paket `data.live`:** `VrmMqttConfig` (Port 8883, Protokoll-Keep-alive 30 s, Backoff 1 s → Faktor 2 → Deckel 60 s mit ±20 % Jitter, installationsbezogene Topic-Filter), `LiveBackoff`, `VrmMqttTls`, `VrmMqttTransport`/`VrmMqttConnectionConfig`/`VrmMqttCredentials`, `PahoVrmMqttTransport`, `VrmNotificationTopicParser`, `VrmNotificationTranslator`, `VrmRestLiveConnectionResolver` und `ForegroundLiveCoordinator`.
- **Paho-Abhängigkeit:** `org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5` in `gradle/libs.versions.toml` und `app/build.gradle.kts` ergänzt. MQTT 3.1.1, QoS 0, Clean Session, automatischer Paho-Reconnect deaktiviert, kein Android-Service, kein Foreground-Service. Die öffentliche Transport-API enthält ausschließlich `connect`, `subscribeToInstallation` und `disconnect` – keine generische Publish-Methode und keine `W/`-/`R/`-/Keep-alive-Operation.
- **TLS-Vertrauensanker:** Die offizielle `venus-ca.crt` aus `victronenergy/dbus-flashmq` (Master-Commit `88d485fe45a0573940a0d7ab84fa2827a467bb9d`, MIT-Lizenz) liegt als Ressource `app/src/main/res/raw/venus_ca.crt` bei; der SHA-256-Wert `cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710` wird im Test geprüft. `VrmMqttTls` baut ausschließlich mit dieser CA einen `TrustManager`; es gibt keinen Trust-all-Manager. Der Paho-Adapter setzt `isHttpsHostnameVerificationEnabled = true`; Hostname- und Zertifikatsprüfung sind nicht deaktiviert.
- **Broker/Auth:** `VrmRestLiveConnectionResolver` ermittelt ausschließlich per GET (`/users/me` und `/users/{id}/installations?extended=1`) `email` (nur im Speicher), `identifier` (Portal-ID) und `mqtt_host`; `VrmUser` und `VrmInstallation` wurden um diese Felder erweitert. Kein fester Broker-Host im Code. MQTT-Passwort ist `Token <ACCESS_TOKEN>` aus dem bestehenden `TokenRepository`; E-Mail und Token werden in `toString()` redigiert, nicht geloggt, nicht gespeichert und nicht in Fehlerobjekte übernommen. Die bestehende REST-API bleibt unverändert nur lesend (GET).
- **Topics/Übersetzung:** Der Parser akzeptiert ausschließlich `N/<aktive-portal-id>/...` für die belegten Pfade (`system/0/Dc/Battery/Soc`, `pvinverter/<instanz>/Ac/Power`, `system/0/Dc/Pv/Power`, `system/0/Ac/Consumption/<phase>/Power`, `grid/<instanz>/Ac/Power`, `system/0/Ac/Grid/<phase>/Power`); fremde Portal-IDs, `W/`, `R/`, Wildcards und unbekannte Pfade werden ignoriert. Der Transport akzeptiert nur Filter aus der installationsbezogenen Allowlist. Der Übersetzer liefert `LiveMeasurementUpdate` mit `receivedAt` als lokaler Empfangszeit (kein erfundener Messzeitpunkt), `DataPoint` und Einheit; `0.0` bleibt gültig, `null`/leer bedeutet `UNAVAILABLE` ohne Wert, kaputtes JSON/fehlendes `value`/nichtnumerische Werte werden ignoriert.
- **Vordergrund-Sitzung:** `ForegroundLiveCoordinator` startet nur nach ausdrücklichem `start(siteId)`, hält genau eine Sitzung, trennt bei Anlagen-/Tokenwechsel die alte Verbindung vollständig und verhindert verspätete Callbacks per Generationenzähler. Nach jedem erfolgreichen CONNECT + SUBACK wird genau ein REST-Snapshot über `LiveSnapshotRefresher` angestoßen (REST-Resync nach Reconnect); in `VlowstateApplication` ist der Refresher an `MeasurementRepository.refresh(siteId)` angebunden. Verbindungszustände: `IDLE`, `CONNECTING`, `LIVE`, `RECONNECTING`, `AUTH_FAILED`, `UNAVAILABLE`; Fehlerkategorien trennen u. a. Token fehlt/unlesbar, Authentifizierung, TLS, Netzwerk, Timeout, Broker, Protokoll, Konfiguration. Auth-/Konfigurationsfehler beenden die Schleife ohne Retry; transiente Fehler nutzen den begrenzten Backoff. Kein GX-`R/keepalive` und keine `full_publish_completed`-Auswertung, da der `Monitor Only`-Nachweis fehlt. Die Einbindung in UI-Lifecycle folgt in Etappe F/G, die Anbindung der Live-Updates an `MeasurementRepository` in Etappe E.
- **Tests:** Neue Suites unter `app/src/test/java/.../data/live/`: `VrmMqttConfigTest` (Konstanten, Filter ohne `#`/`W/`/`R/`, Portal-/Host-Validierung, Client-ID, Backoff inkl. Deckel/Jitter), `VrmNotificationTopicParserTest` (gültige/fremde/`W/`/`R/`/malformed/unknown Topics), `VrmNotificationTranslatorTest` (Zahl, `0.0`, `null`, leer, fehlendes `value`, kaputtes JSON, nichtnumerische Werte, Duplikate, alle Datenpunktfamilien), `VrmMqttTlsTest` (CA-Hash, PEM-Validierung), `PahoVrmMqttTransportTest` (lokaler TLS-MQTT-Testserver: erfolgreicher CONNECT/SUBSCRIBE/PUBLISH-Empfang/DISCONNECT, CONNACK 4/5, falsche CA, Hostname-Mismatch, Netzwerkfehler, abgelehnte breite/`W/`/`R/`-Filter, keine Publish-API), `VrmRestLiveConnectionResolverTest` (GET-Pfade/Header, E-Mail/Host/Portal, Fehlerabbildung ohne Tokenleck), `ForegroundLiveCoordinatorTest` (Start/LIVE, Nachrichten, Reconnect/Backoff/Resync, Auth-/TLS-/Subscribe-/Resolver-Fehler, Tokenwechsel, Anlagenwechsel, Stop, späte Callbacks) und `LiveLayerSecurityTest` (keine Logging-/Publish-Aufrufe im `data.live`-Paket, Redaktion in `toString()`). Testzertifikate unter `app/src/test/resources/tls/` sind ausschließlich synthetische Test-Fixtures; die echte Anlage/das echte Token wurden in Etappe D nicht verwendet.
- **Manuell offen:** Android/Conscrypt-Verhalten mit der echten `venus-ca.crt`, echte Netzwerk-/Keystore-/UI-Lifecycle-Prüfung und ein Test gegen den echten Broker mit persönlichem Token auf einem Gerät (in der Entwicklungsumgebung kein Emulator/KVM/Gerät).

## Live-MQTT – Repository-Integration (Neue Etappe E)

- **Domain-Modell:** Neues Enum `MeasurementSource` (`VRM_REST_LIVE`, `VRM_MQTT`, `VRM_STATS`). `Measurement` und `MeasurementSeries` tragen `source` und `receivedAt` (lokaler Empfangszeitpunkt). Für MQTT-Momentanwerte ohne Gerätezeit speichert `MeasurementSeries.latestValue` den Wert ohne `points`; `Measurement.timestamp` bleibt `null` und wird nicht erfunden. REST-Live-Werte tragen `source = VRM_REST_LIVE`, `receivedAt = fetchedAt` und behalten ihren VRM-Zeitstempel; `/stats`-Serien aus `VrmStatsTranslator` tragen explizit `source = VRM_STATS`. `withFreshness()` bewertet MQTT-Werte anhand von `receivedAt`, REST-/Stats-Werte weiterhin anhand des letzten Punkt-Zeitstempels; `0.0` bleibt gültig, fehlende Werte bleiben `UNAVAILABLE` ohne Wert.
- **Cache Version 3:** `MeasurementCacheCodec` speichert zusätzlich `source`, `receivedAtMillis` und `latestValue`; weiterhin keine Zugangsdaten, Tokens oder Header. MQTT-Reihen müssen `kind = CURRENT`, leere `points`, keinen `windowSeconds`, einen positiven `receivedAt` und einen endlichen `latestValue` (bzw. Status `UNAVAILABLE` ohne Wert) haben. REST-/Stats-Reihen dürfen kein `latestValue` tragen. Version-2-Caches werden sicher als `VRM_REST_LIVE` ohne `receivedAt`/`latestValue` migriert; tragen sie MQTT-Felder oder sind sie inkonsistent, werden sie verworfen und niemals als MQTT gekennzeichnet. `hasUsableValue` berücksichtigt sowohl `latestValue` als auch `points`; ein Cache ohne nutzbaren Wert liefert `null`.
- **Repository-Merge:** `MeasurementRepository` hält pro Anlage getrennte Schichten für REST-Basis, MQTT-Overlay und MQTT-Quellbindung. `applyLiveUpdates(siteId, updates)` prüft Anlagen-ID und gewählte Anlage, ignoriert Updates für andere Anlagen oder nach einem Anlagenwechsel und kann direkt aus dem MQTT-Callback aufgerufen werden. Regeln:
  - Ein gültiger MQTT-Wert ersetzt für denselben Datenpunkt einen älteren REST-Wert; andere Datenpunkte bleiben unverändert.
  - Ein REST-Snapshot überschreibt keinen gültigen MQTT-Wert, dessen `receivedAt` nach Beginn des REST-Abrufs liegt; ältere MQTT-Werte werden durch den neuen Snapshot ersetzt (Reconnect-Resync).
  - MQTT `UNAVAILABLE` entfernt nur die MQTT-Quelle; eine gültige REST-Quelle bleibt als Fallback sichtbar, sonst bleibt der Punkt `UNAVAILABLE` mit `value = null` (niemals `0`).
  - `AVERAGE_15_MIN`-Werte werden von MQTT nie überschrieben; unvollständige/ungültige Updates (Status, Einheit, leerer Topic, fehlender Wert, nicht endlicher Wert) ändern nichts. Ein älterer MQTT-Wert überschreibt keinen neueren MQTT-Stand.
  - Konservativ: `DataPoint.CONSUMPTION`-MQTT-Phasenupdates werden vorerst ignoriert, damit kein Phasenteilwert den REST-Gesamtwert ersetzt. Für PV- und Netzwerte gewinnt pro Datenpunkt die erste gültige MQTT-Topic (Quellbindung); weitere Topics für denselben Punkt werden ignoriert, nicht aufsummiert.
  - Der sichtbare Stand und der Cache werden nach jedem wirksamen Update beziehungsweise erfolgreichen REST-Abruf geordnet aktualisiert; `lastUpdatedAt` ist der jüngste bekannte Zeitpunkt (Abruf-, Punkt- oder Empfangszeit). Beim Wiederherstellen aus dem Cache werden REST- und MQTT-Reihen wieder getrennt in Schichten gelegt; der Cache speichert den effektiven Stand.
- **Anbindung:** `ForegroundLiveCoordinator` übergibt normalisierte Updates zusammen mit der `siteId` an `onLiveUpdate`; `VlowstateApplication` ruft `measurementRepository.applyLiveUpdates(siteId, listOf(update))` auf. Die Sitzung ist weiterhin nicht an UI-Lifecycle/Polling angebunden; die 1-Sekunden-REST-Schleife im Dashboard und die sichtbare Darstellung von Quelle/Empfangszeit folgen in Etappe F/G.
- **Tests:** `MeasurementRepositoryLiveMergeTest` deckt korrekte Datenpunktzuordnung, REST-Fallback, MQTT-`UNAVAILABLE` ohne `0`, ältere/neuere Quellen, MQTT-Update während laufendem REST-Abruf, Reconnect-Snapshot, PV-Mehrquellenbindung, ignoriertes Verbrauchsphasen-Update, ungültige Updates, Anlagentrennung/-wechsel und unangetastete `AVERAGE_15_MIN`-Werte ab. `MeasurementCacheTest` prüft v3-Roundtrip inklusive MQTT ohne Zeitstempel, sichere v2-Migration (nie MQTT) und inkonsistente v3-Fälle. `ForegroundLiveCoordinatorTest` prüft die Weitergabe der `siteId`. Etappe-E-Abschlusslauf: 187 Tests in 20 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen).
- **Bekannte Einschränkungen:** Verbrauchsphasen bleiben deaktiviert, mehrere PV-/Netzquellen werden nicht aggregiert, und ohne Emulator/Gerät sind Android-Laufzeit, echte TLS-Verbindung mit Token und UI-Lifecycle nicht geprüft. Das echte Token und die echte Anlage wurden in Etappe E nicht verwendet.

## Sicherheitsgrundsatz

Siehe `docs/api-spezifikation.md`, Abschnitt 0: Ausschließlich lesende GET-Aufrufe; die Victron-Anlage wird niemals verändert. Der Access Token wird niemals veröffentlicht und bleibt außerhalb des Git-Repositories.
