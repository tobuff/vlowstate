# Vlowstate

**Version 1.0.0** · [GitHub-Repository](https://github.com/tobuff/vlowstate) · [Releases](https://github.com/tobuff/vlowstate/releases) · [Installation](docs/installation.md) · [Datenschutz](docs/datenschutz.md)

Vlowstate ist eine schlanke, native Android-App zur Anzeige von Messwerten beliebiger Victron-Anlagen, auf die der jeweilige Nutzer mit seinem eigenen VRM-Konto Zugriff hat.

Die App verbindet sich direkt über HTTPS mit der Victron VRM Cloud API v2. Sie lädt keine Victron-Webseite, verwendet keine WebView und benötigt keinen eigenen Server. Nutzer hinterlegen einen persönlichen VRM Access Token, den sie in ihrem VRM-Konto selbst erzeugen.

Vlowstate ist eine reine Monitoring-App: Sie liest Daten und zeigt sie an. Es werden keine Geräte gesteuert und keine Einstellungen der Victron-Anlage verändert.

## Funktionsumfang (Version 1.0)

- Persönlichen VRM Access Token einrichten, prüfen, ersetzen und löschen
- Alle mit dem Token zugänglichen Anlagen abrufen und zwischen ihnen wechseln
- Dashboard mit Batterie-Ladezustand (SoC), PV-Leistung, Verbrauch und Netzbezug
- Zeitpunkt der letzten erfolgreichen Datenabfrage und Aktualitätsstatus
- Fehlende oder veraltete Messwerte werden eindeutig gekennzeichnet und niemals als Nullwerte dargestellt
- Drei Android-Widgets: **Battery**, **Solar** und **Energy Overview**
- Deutsch und Englisch, Dark Mode
- Kein Tracking, keine Werbung, keine Analytics, keine Telemetrie und kein eigener Server
- Keine notwendige Abhängigkeit von Google Play Services

## Status

Umgesetzt sind die Roadmap-Etappen 0–10 (Projektgerüst, API-Recherche, Android-Projekt, CI, isolierter lesender VRM-API-Client, sichere Token-Verwaltung, dynamische Anlagenliste, Datenmodell, Live-Datenabruf, Dashboard und lokaler Messwert-Cache), die Live-MQTT-Erweiterung (Etappen A–I: Bestandsaufnahme, Broker-Recherche, Integrationsdesign, MQTT-Client, Repository-Integration, Vordergrund-Sitzung, Lifecycle/Netzwerkwechsel, Regression REST/Widgets, Sicherheits- und Gesamtprüfung), Etappe 11 (technischer Widget-Prototyp mit Jetpack Glance und WorkManager), Etappe 12 (drei Widgets Battery, Solar und Energy Overview mit 15-Minuten-Daten), Etappe 13 (Einstellungen, Dark Mode, Deutsch/Englisch, Lizenz- und Datenschutzansicht), Etappe 14 (Sicherheits-, Datenschutz- und Berechtigungsprüfung, dokumentiert in `docs/sicherheits-datenschutz-pruefung.md`), Etappe 15 (Kompatibilitäts- und Robustheitstests mit unterschiedlichen Anlagenkonfigurationen, dokumentiert in `docs/etappe-15-kompatibilitaetstests.md`), Etappe 16 (Performance und Stabilität, dokumentiert in `docs/etappe-16-performance-stabilitaet.md`) Etappe 17 (GitHub-Release 1.0 mit eigenem App-Icon, Installations-/Datenschutzdokumentation, Release-Signatur und Release-Workflow, dokumentiert in `docs/etappe-17-github-release.md`) sowie Etappe 18 (F-Droid-Vorbereitung mit Policy-/Lizenzprüfung, Fastlane-Metadaten, Rezeptvorlage, reproduzierbarem Release-Build und Einreichungsunterlagen, dokumentiert in `docs/etappe-18-f-droid-vorbereitung.md` und `docs/f-droid-einreichung.md`).

Solange keine aktuellen Live-Daten verfügbar sind (z. B. nach dem Aufwachen aus dem Standby, bei einem Fehler ohne gespeicherte Werte oder wenn nur veraltete Werte vorliegen) oder die Live-Verbindung gerade aufgebaut bzw. wiederverbunden wird (z. B. nach dem Ausschalten von WLAN), zeigt der obere Dashboard-Bereich „Verbinde …“ mit einer kleinen Fortschrittsanimation, bis wieder aktuelle Werte vorliegen; vorhandene Werte bleiben darunter sichtbar. Das Kreis-Dashboard pulsiert dezent mit 10 Aktualisierungen pro Sekunde (statt 60) und pausiert im Hintergrund. Das Dashboard zeigt ereignisgesteuerte Live-Momentanwerte der ausgewählten Anlage über den Victron-Cloud-MQTT-Broker (TLS 8883, nur `N/<portal-id>/...`-Abos, eng begrenzter read-only GX-Keepalive) mit REST-Snapshot als Start- und Fallback-Datenweg. Bei Verlassen des Vordergrunds wird die Verbindung beendet; es gibt kein periodisches Polling der Live-Messwerte und keine Hintergrundverbindung. Unter dem Kreis-Dashboard werden Tages-/24-h-Energiewerte in kWh mit einer Nachkommastelle aus `GET /installations/{idSite}/stats` (`type=live_feed`, `interval=15mins`) angezeigt; bei sichtbarem Dashboard im Vordergrund wird dieser Energieblock einmal pro Minute neu geladen (nur lesender Statistikabruf, kein Live-Polling). Die drei Homescreen-Widgets nutzen ebenfalls `/stats` mit `interval=15mins`: Battery und Solar sind kompakte 2×2-Widgets, Energy Overview ist ein kompaktes 3×2-Widget. Battery zeigt den Batterie-Ladezustand, Solar die PV-Leistung und Energy Overview Solar, Verbrauch und Netzbezug. Angezeigt wird das letzte vollständig verfügbare 15-Minuten-Mittel mit Zeitfenster, Datenalter und Status (`Aktuell`/`Veraltet`); fehlt dieses Fenster, wird der letzte verfügbare Wert klar als „Letzter Wert“ gekennzeichnet, fehlende Werte erscheinen als „Nicht verfügbar“ statt als 0. Der Netzbezug stammt aus dem Importregister `grid_history_from` (kWh je 15 Minuten, in mittlere Bezugsleistung umgerechnet), nicht aus dem vorzeichenbehafteten Nettofluss.

Die Entwicklung erfolgt in kleinen, einzeln freizugebenden Etappen. Die verbindliche Roadmap liegt im Projektarchiv des Auftraggebers; Architektur- und Prüfergebnisse stehen in `docs/technische-entscheidungen.md` und `docs/adr/ADR-001-live-mqtt.md`.

## Datenaktualität und bekannte Einschränkungen

- MQTT-Wertänderungen treffen ereignisgesteuert im Sekundenbereich ein (in der Referenzanlage ca. 1 s für Netzleistung, ca. 1–3 s für den Verbrauch); eingehende Updates werden 150 ms gebündelt. Das sind beobachtete Werte, keine Garantie: Cloud-Broker, Netzwerk und Anlagen-Firmware bestimmen die tatsächliche Verzögerung.
- Der GX hält seine Live-Veröffentlichung über den freigegebenen read-only Keepalive aktiv (initial leer, danach alle 30 s `suppress-republish`; nach 60 s ohne eingehende Nachricht erneut leer für einen vollständigen Republish).
- Beim Öffnen, beim Wiederkehren in den Vordergrund und nach einem MQTT-Reconnect wird ein REST-Snapshot geladen. Im Hintergrund läuft keine MQTT-Verbindung. Die drei Widgets werden über einen gemeinsamen WorkManager-Job (Zielintervall 15 Minuten, sofortiger Lauf beim Hinzufügen) aktualisiert; Android-Energiesparfunktionen (Doze, App Standby, Akku-Optimierung) können Ausführungen verzögern oder verschieben. Der Cache bleibt bei Fehlern erhalten und wird als veraltet gekennzeichnet. Beim Hinzufügen eines Widgets kann die Standardanlage der App verwendet oder eine feste Anlage gewählt werden.
- Deutsch und Englisch sind verfügbar; Sprache (Systemsprache/Deutsch/English) und Darstellung (System/Hell/Dunkel) werden in den Einstellungen gewählt und bleiben nach einem Neustart erhalten. Ist die Systemsprache nicht Deutsch, verwendet die App Englisch als Fallback. Widgets verwenden die gewählte App-Sprache bei ihrer nächsten Aktualisierung.
- Kein realer Broker-/Geräte-Test in der Entwicklungsumgebung (Token wird dort nicht verwendet); manuelle Geräteprüfungen (TLS/Conscrypt, Keystore, Netzwerkwechsel, sichtbare Oberfläche) stehen aus.

## Installation und Release

- Android 8.0 (API 26) oder neuer; keine Google-Play-Dienste erforderlich.
- Die signierte Release-APK wird über [GitHub Releases](https://github.com/tobuff/vlowstate/releases) veröffentlicht; Schritt-für-Schritt-Anleitung in [`docs/installation.md`](docs/installation.md).
- Release Notes zu Version 1.0.0: [`docs/release-notes-1.0.0.md`](docs/release-notes-1.0.0.md).
- Datenschutzinformationen: [`docs/datenschutz.md`](docs/datenschutz.md).

## Release-Signatur und F-Droid

- Die GitHub-Release-APK ist mit dem langfristigen Vlowstate-Release-Schlüssel signiert (RSA 4096, PKCS#12, Alias `vlowstate`). Der Keystore und die Passwörter liegen verschlüsselt **außerhalb des Git-Repositories**; im Repository und im APK befinden sich keine Schlüssel oder Secrets.
- SHA-256-Zertifikatsfingerprint: `88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`
- **F-Droid-Signaturwechselhinweis:** Falls F-Droid die App später mit einem eigenen Schlüssel signiert, ist kein In-place-Update über die GitHub-Version möglich, weil Android unterschiedliche Signaturen ablehnt. Vor der Installation der F-Droid-Version muss die bisherige App deinstalliert werden; eine Deinstallation kann lokale App-Daten (Token, Einstellungen, Caches) entfernen.
- **F-Droid-Vorbereitung:** Fastlane-Metadaten (Deutsch/Englisch), Rezeptvorlage (`f-droid/io.github.tobuff.vlowstate.yml`) und Einreichungsunterlagen (`docs/f-droid-einreichung.md`) sind vorbereitet. Der Release-Build ist mit Build-Tools 34.0.0 bitgenau reproduzierbar (`scripts/verify-reproducible-build.sh`, Nachweis in `docs/etappe-18-f-droid-vorbereitung.md`). Die tatsächliche Einreichung ist noch nicht erfolgt; wegen der F-Droid-Regel zu sechs Monaten öffentlicher Entwicklung ist sie ohne Ausnahme erst ab 16. Juni 2027 möglich, und die öffentliche Historie/der Tag müssen vorher veröffentlicht werden. Die Aufnahme entscheidet F-Droid.
- Details zur Signaturstrategie, zu GitHub-Secrets und zu reproduzierbaren Builds: [`docs/release-signing.md`](docs/release-signing.md).

## Technische Grundlagen

- Kotlin, Jetpack Compose, Material 3, Gradle Kotlin DSL mit Version Catalog
- Application ID: `io.github.tobuff.vlowstate`
- `minSdk 26`, `targetSdk`/`compileSdk 35`, Java 17, Build-Tools 34.0.0 (F-Droid-kompatibles `apksigner`)
- Debug-Build: `./gradlew :app:assembleDebug`
- Signierter Release-Build: `./scripts/build-release.sh` (Signaturwerte aus Umgebungsvariablen, siehe `docs/release-signing.md`)
- Reproduzierbarer Nachbau: `./scripts/verify-reproducible-build.sh` (baut zweimal getrennt und vergleicht die SHA-256-Prüfsumme)
- Qualitätsprüfung: `./gradlew :app:testDebugUnitTest :app:lintDebug`
- Details und Begründungen: `docs/technische-entscheidungen.md`

## Sicherheit und Nur-Lese-Grundsatz

Vlowstate verändert niemals Einstellungen oder Zustände einer Victron-Anlage. Entwicklung, Tests, App und Widgets verwenden ausschließlich lesende GET-Aufrufe der dokumentierten VRM-API; schreibende HTTP-Methoden und Steuerungsendpunkte sind ausgeschlossen. Der persönliche VRM Access Token wird niemals veröffentlicht und nicht in das Repository, in Logs oder in Test-Fixtures geschrieben. Die verbindlichen Regeln stehen in `docs/api-spezifikation.md`, Abschnitt 0.

Die App enthält eine Anleitung, wie der persönliche Access Token im VRM-Portal erstellt wird (`Preferences → Integrations → Access tokens`). Der Token wird bei der Eingabe im Klartext angezeigt, damit er zuverlässig eingefügt werden kann; die App weist dabei auf mögliche Mitleser hin. Gespeichert wird der Token ausschließlich verschlüsselt im privaten App-Speicher; alle privaten Einstellungen, Caches und der Token sind von Backups sowie Geräteübertragung ausgeschlossen. Details stehen in `docs/sicherheits-datenschutz-pruefung.md`.

## Unabhängigkeit

Vlowstate ist ein unabhängiges Open-Source-Projekt und steht in keiner Verbindung zu Victron Energy. „Victron“, „VRM“ und zugehörige Bezeichnungen sind Marken ihrer jeweiligen Inhaber und werden hier nur beschreibend verwendet.

## Lizenz

Vlowstate wird unter der GNU General Public License v3.0 or later (GPL-3.0-or-later) veröffentlicht. Siehe [LICENSE](LICENSE).

Copyright (C) 2026 tobuff
