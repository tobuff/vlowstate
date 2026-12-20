# Vlowstate

**Version 1.0.0** · [GitHub](https://github.com/tobuff/vlowstate) · [Releases](https://github.com/tobuff/vlowstate/releases) · [Installation](docs/installation.md) · [Datenschutz](docs/datenschutz.md)

Vlowstate ist eine schlanke, native Android-App für Messwerte beliebiger Victron-Anlagen. Sie nutzt den persönlichen VRM Access Token des Nutzers und verbindet sich direkt über HTTPS mit der Victron VRM Cloud API v2. Kein WebView, kein eigener Server, keine Steuerung.

<img src="docs/screenshot-dashboard.png" alt="Vlowstate Dashboard" width="300">

## Funktionen

- Dashboard mit Batterie-Ladezustand (SoC), PV-Leistung, Verbrauch, Netzbezug und optionalen Verbrauchsphasen (Tippen auf den Verbrauchskreis)
- Live-Werte per MQTT (TLS), REST-Snapshot als Start- und Fallback-Weg; „Verbinde …“ bei Verbindungsaufbau, fehlenden Werten oder wenn die neuesten Daten älter als 3 Sekunden sind
- Tages- und 24-Stunden-Energiewerte in kWh (eine Nachkommastelle), im Vordergrund einmal pro Minute aktualisiert
- Drei Homescreen-Widgets: **Battery**, **Solar**, **Energy Overview** (15-Minuten-Daten, WorkManager)
- Deutsch und Englisch, Hell/Dunkel, Dark Mode
- Kein Tracking, keine Werbung, keine Analytics, keine Play-Services-Abhängigkeit

## Installation

- Android 8.0 (API 26) oder neuer
- Signierte APK von [GitHub Releases](https://github.com/tobuff/vlowstate/releases); Anleitung in [docs/installation.md](docs/installation.md)
- Release Notes: [docs/release-notes-1.0.0.md](docs/release-notes-1.0.0.md)
- Signatur-Fingerprint (SHA-256): `88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`

## Sicherheit und Datenschutz

- **Nur-Lese-App:** keine Steuerung, keine schreibenden HTTP-Aufrufe. Einziger MQTT-Publish ist der read-only Keepalive `R/<portal-id>/keepalive` (nur im Vordergrund, nicht retained).
- Der Token wird nur AES-256-GCM-verschlüsselt im Android Keystore gespeichert; Backups und Geräteübertragung sind ausgeschlossen.
- Details: [docs/datenschutz.md](docs/datenschutz.md), [docs/sicherheits-datenschutz-pruefung.md](docs/sicherheits-datenschutz-pruefung.md)

## Entwicklung

- Kotlin, Jetpack Compose, Material 3, Jetpack Glance, Gradle Kotlin DSL
- App-ID `io.github.tobuff.vlowstate`, `minSdk 26`, `targetSdk`/`compileSdk 35`, Java 17
- Debug-Build: `./gradlew :app:assembleDebug`
- Tests und Lint: `./gradlew :app:testDebugUnitTest :app:lintDebug`
- Signierter Release-Build: `./scripts/build-release.sh` (Signaturwerte nur aus der Umgebung, siehe [docs/release-signing.md](docs/release-signing.md))
- Reproduzierbarer Nachbau: `./scripts/verify-reproducible-build.sh`
- Weitere Dokumentation: [docs/technische-entscheidungen.md](docs/technische-entscheidungen.md), [docs/f-droid-einreichung.md](docs/f-droid-einreichung.md)

## F-Droid

Fastlane-Metadaten, Rezeptvorlage (`f-droid/io.github.tobuff.vlowstate.yml`) und reproduzierbarer Build sind vorbereitet; Details in [docs/etappe-18-f-droid-vorbereitung.md](docs/etappe-18-f-droid-vorbereitung.md) und [docs/f-droid-einreichung.md](docs/f-droid-einreichung.md). Die Einreichung ist wegen der F-Droid-Regel zu sechs Monaten öffentlicher Entwicklung erst ab 16. Juni 2027 möglich; die Aufnahme entscheidet F-Droid. Falls F-Droid mit eigenem Schlüssel signiert, ist vor der Installation der F-Droid-Version eine Deinstallation nötig (lokale Daten gehen dabei verloren).

## Unabhängigkeit und Lizenz

Vlowstate ist ein unabhängiges Open-Source-Projekt und steht in keiner Verbindung zu Victron Energy. „Victron“ und „VRM“ sind Marken ihrer jeweiligen Inhaber.

GPL-3.0-or-later, siehe [LICENSE](LICENSE). Copyright (C) 2026 tobuff
