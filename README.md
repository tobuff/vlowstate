# Vlowstate

Vlowstate ist eine schlanke, native Android-App zur Anzeige von Messwerten beliebiger Victron-Anlagen, auf die der jeweilige Nutzer mit seinem eigenen VRM-Konto Zugriff hat.

Die App verbindet sich direkt über HTTPS mit der Victron VRM Cloud API v2. Sie lädt keine Victron-Webseite, verwendet keine WebView und benötigt keinen eigenen Server. Nutzer hinterlegen einen persönlichen VRM Access Token, den sie in ihrem VRM-Konto selbst erzeugen.

Vlowstate ist eine reine Monitoring-App: Sie liest Daten und zeigt sie an. Es werden keine Geräte gesteuert und keine Einstellungen der Victron-Anlage verändert.

## Geplanter Funktionsumfang (Version 1.0)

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

Etappe 0 (Projektgerüst), Etappe 1 (API-Recherche, siehe `docs/api-spezifikation.md` und `docs/f-droid-anforderungen.md`), Etappe 2 (minimales Android-Projekt), Etappe 3 (CI), Etappe 4 (isolierter VRM-API-Client mit `GET /users/me` und Unit-Tests), Etappe 5 (Token-Einrichtung, Validierung, AES-GCM-Verschlüsselung über Android Keystore, Ersetzen/Löschen und Backup-Ausschluss) Etappe 6 (dynamische Anlagenliste über `GET /users/{idUser}/installations?extended=1`, Anlagenauswahl, persistierte Standardanlage und Anlagenwechsel) Etappe 7 (generisches Datenmodell für Anlage, Messwert, Einheit, Zeitstempel und Datenstatus sowie Übersetzung und dynamische Erkennung der Stats-Datenpunkte) Etappe 8 (erster Live-Datenabruf über `GET /installations/{idSite}/stats`, gemeinsames Messwert-Repository mit Aktualisierungsstatus, Offline-/Fehlerzuständen, manueller Aktualisierung und Single-Flight) und Etappe 9 (MVP-Dashboard mit Batterie-Ladezustand, PV-Leistung, Verbrauch, Netzbezug, Netzleistung, Anlagenname, letzter Aktualisierung, einheitlichem Status, manueller Aktualisierung sowie „Weiter zum Dashboard“ nach der Anlagenauswahl und direktem Start ins Dashboard bei gespeicherter Standardanlage) sowie Etappe 10 (lokaler Messwert-Cache ohne Zugangsdaten, Offline-Anzeige des letzten bekannten Stands mit ursprünglichem Zeitstempel, Neubewertung der Aktualität, automatische Dashboard-Aktualisierung im Sekundentakt und Zeitstempel mit Sekundenanzeige) sind umgesetzt. Das Dashboard zeigt ausschließlich Live-Momentanwerte aus `GET /users/{idUser}/installations?extended=1`; 15-Minuten-Mittelwerte aus `/stats` sind den Widgets vorbehalten.

Die Entwicklung erfolgt in kleinen, einzeln freizugebenden Etappen. Die verbindliche Roadmap liegt im Projektarchiv des Auftraggebers.

## Technische Grundlagen

- Kotlin, Jetpack Compose, Material 3, Gradle Kotlin DSL mit Version Catalog
- Application ID: `io.github.tobuff.vlowstate`
- `minSdk 26`, `targetSdk`/`compileSdk 35`, Java 17
- Debug-Build: `./gradlew :app:assembleDebug`
- Qualitätsprüfung: `./gradlew :app:testDebugUnitTest :app:lintDebug`
- Details und Begründungen: `docs/technische-entscheidungen.md`

## Sicherheit und Nur-Lese-Grundsatz

Vlowstate verändert niemals Einstellungen oder Zustände einer Victron-Anlage. Entwicklung, Tests, App und Widgets verwenden ausschließlich lesende GET-Aufrufe der dokumentierten VRM-API; schreibende HTTP-Methoden und Steuerungsendpunkte sind ausgeschlossen. Der persönliche VRM Access Token wird niemals veröffentlicht und nicht in das Repository, in Logs oder in Test-Fixtures geschrieben. Die verbindlichen Regeln stehen in `docs/api-spezifikation.md`, Abschnitt 0.

Die App enthält eine Anleitung, wie der persönliche Access Token im VRM-Portal erstellt wird (`Preferences → Integrations → Access tokens`). Der Token wird bei der Eingabe im Klartext angezeigt, damit er zuverlässig eingefügt werden kann; die App weist dabei auf mögliche Mitleser hin. Gespeichert wird der Token ausschließlich verschlüsselt im privaten App-Speicher; er ist von Backups sowie Geräteübertragung ausgeschlossen.

## Unabhängigkeit

Vlowstate ist ein unabhängiges Open-Source-Projekt und steht in keiner Verbindung zu Victron Energy. „Victron“, „VRM“ und zugehörige Bezeichnungen sind Marken ihrer jeweiligen Inhaber und werden hier nur beschreibend verwendet.

## Lizenz

Vlowstate wird unter der GNU General Public License v3.0 or later (GPL-3.0-or-later) veröffentlicht. Siehe [LICENSE](LICENSE).

Copyright (C) 2026 tobuff
