# Vlowstate – F-Droid-relevante technische Anforderungen (Etappe 1)

**Stand:** 16. Dezember 2026
**Status:** Abgeschlossen (Etappe 1).
**Quellen:** F-Droid Inclusion Policy und F-Droid Reproducible Builds (abgerufen am 16. Dezember 2026).

## 1. Lizenz und Quelloffenheit

- Lizenz: **GPL-3.0-or-later**; vollständiger Lizenztext liegt als `LICENSE` im Repository.
- SPDX-Kennung `GPL-3.0-or-later` in Projektmetadaten und Quellen verwenden.
- Keine zusätzlichen nicht-kommerziellen Einschränkungen.
- Alle Abhängigkeiten, Icons, Schriftarten und sonstigen Assets müssen frei lizenziert und weiterverteilbar sein; Lizenzprüfung vor Aufnahme jeder Bibliothek.

## 2. Build-Anforderungen

- Gesamter Build-Prozess mit freier Toolchain reproduzierbar.
- Keine proprietären Build-Werkzeuge oder proprietären Abhängigkeiten.
- Gradle Kotlin DSL mit Versionskatalog; alle Tool- und Bibliotheksversionen explizit dokumentieren.
- Keine experimentellen oder Preview-Abhängigkeiten ohne ausdrückliche Begründung.
- Build muss lokal reproduzierbar sein; CI (GitHub Actions) führt Build, Unit-Tests und Android Lint aus (Etappe 3).

## 3. Verbotene bzw. unzulässige Komponenten

- Keine proprietären Tracking-, Werbe- oder Analysebibliotheken.
- Keine Abhängigkeit von Google Play Services, Firebase, Crashlytics oder vergleichbaren proprietären SDKs.
- Keine Telemetrie, kein Tracking, keine Werbung.
- Keine unnötigen Android-Berechtigungen.

## 4. App-Kennung und Eigenständigkeit

- Eigene, eindeutige Android Application ID; Kandidat: `io.github.tobuff.vlowstate`.
- Application ID vor dem ersten Build auf Kollisionen prüfen und danach dauerhaft beibehalten.
- Keine erfundene Domain als Kennungsgrundlage; die Kennung basiert auf dem GitHub-Konto `tobuff`.
- Eigenständiger Nutzen: schlanke native Oberfläche, gezielte VRM-Monitoring-Funktionen, drei eigenständige Widgets, transparente Datenkennzeichnung, keine Werbung und kein Tracking.
- Keine bloße Umbenennung einer anderen App.

## 5. Öffentliche Entwicklungsdauer

- Die F-Droid-Policy verlangt grundsätzlich mindestens sechs Monate öffentliche Entwicklung; begrenzte Ausnahmen entscheidet F-Droid.
- Das öffentliche Repository `tobuff/vlowstate` wurde am 16. Dezember 2026 erstellt; die Entwicklungsdauer beginnt damit.
- Die Aufnahme ins offizielle F-Droid-Hauptrepository ist ein Ziel, keine automatische Folge eines erfolgreichen Builds und keine Voraussetzung für die technische Fertigstellung von Version 1.0.

## 6. Signatur und Distribution

- Veröffentlichung zunächst über GitHub Releases; angestrebte spätere Aufnahme ins offizielle F-Droid-Hauptrepository.
- Signaturstrategie für einen nahtlosen Wechsel zwischen GitHub- und F-Droid-Versionen ist vor dem ersten Release festzulegen.
- Keine Release-Signatur oder produktiven Secrets im Repository oder in der CI (Etappe 3).
- F-Droid kann nach erfolgreicher Prüfung vom Entwickler signierte APKs veröffentlichen; die Anforderungen an reproduzierbare Builds sind dabei zu beachten.

## 7. Berechtigungen und Netzwerk

- Einzige voraussichtlich benötigte Android-Berechtigung: `INTERNET` für die ausschließlich lesenden HTTPS-Aufrufe an die VRM-API.
- Keine Standort-, Speicher-, Kamera-, Mikrofon- oder Hintergrunddienst-Berechtigungen.
- Klartext-HTTP ist deaktiviert; Verbindungen ausschließlich über HTTPS (`usesCleartextTraffic="false"` in der Manifest-Konfiguration).
- Keine permanenten Hintergrunddienste; Aktualisierung über WorkManager/Widget-Mechanismen.

## 8. Dokumentation und Transparenz

- README mit Projektbeschreibung, Funktionsumfang, Status und Unabhängigkeitshinweis zu Victron.
- Datenschutzinformationen verständlich und transparent bereitstellen.
- Klarstellung, dass Vlowstate ein unabhängiges Open-Source-Projekt und keine offizielle Victron-App ist.
- Keine Zugangsdaten, privaten Konfigurationsdateien oder Build-Artefakte im Repository.

## Nachtrag Etappe 18 (18. Dezember 2026)

- Inclusion Policy, Reproducible-Builds-Doku und Build-Metadaten-Referenz wurden am 18. Dezember 2026 erneut geprüft; Ergebnis und Lizenzübersicht in `docs/etappe-18-f-droid-vorbereitung.md`.
- Fastlane-Metadaten (en-US, de-DE), Rezeptvorlage `f-droid/io.github.tobuff.vlowstate.yml` und Einreichungsunterlagen `docs/f-droid-einreichung.md` liegen vor.
- Release-Build mit Build-Tools 34.0.0 (F-Droid-kompatibles `apksigner`), deaktivierten VCS-Metadaten und bitgenau reproduzierbar (zwei getrennte Nachbauten).
- Die öffentliche Entwicklungsdauer beträgt am 18. Dezember 2026 erst zwei Tage; ohne Ausnahme ist eine Einreichung ab 16. Juni 2027 möglich. Die tatsächliche Einreichung ist noch nicht erfolgt; siehe `docs/f-droid-einreichung.md`.
