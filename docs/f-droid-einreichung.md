# Vlowstate – Einreichung bei F-Droid

**Stand:** 18. Dezember 2026 · **Version:** 1.0.0

Diese Unterlage fasst die vorbereiteten Einreichungsmaterialien und die noch
offenen Schritte für eine Aufnahme ins offizielle F-Droid-Hauptrepository
zusammen. Die tatsächliche Aufnahme entscheidet F-Droid; die Einreichung ist
nicht erfolgt.

## Status

| Punkt | Stand |
|---|---|
| Quellcode, Lizenz, Datenschutz, Release-Dokumentation | vorhanden (GPL-3.0-or-later) |
| Fastlane-Metadaten (`fastlane/metadata/android/en-US` und `de-DE`) | vorhanden |
| Build-Rezept-Vorlage (`f-droid/io.github.tobuff.vlowstate.yml`) | vorhanden |
| Abhängigkeits-/Asset-Lizenzprüfung | durchgeführt (siehe `docs/etappe-18-f-droid-vorbereitung.md`) |
| Reproduzierbarer Release-Build | nachgewiesen mit Build-Tools 34.0.0 |
| Signaturübernahme (`AllowedAPKSigningKeys`, `Binaries`) | vorbereitet und geprüft |
| Öffentliche Historie vollständig gepusht | **offen** – in dieser Umgebung wurde nichts gepusht |
| Tag `v1.0.0` und GitHub-Release | **offen** – noch nicht veröffentlicht |
| Sechs Monate öffentliche Entwicklung | **offen** – frühestens ab 16. Juni 2027 (ohne Ausnahme) |
| `fdroid rewritemeta` / `fdroid lint` / `fdroid build` | **offen** – `fdroidserver` in dieser Umgebung nicht verfügbar |

## Vor der eigentlichen Einreichung zu erledigen

1. **Öffentliche Historie veröffentlichen:** Alle lokalen Commits auf `main`
   nach `https://github.com/tobuff/vlowstate` pushen, damit die öffentliche
   Entwicklungshistorie vollständig und nachvollziehbar ist.
2. **Release veröffentlichen:** Tag `v1.0.0` setzen und den Release-Workflow
   ausführen (oder das Release mit `scripts/build-release.sh` lokal bauen), so
   dass `vlowstate-v1.0.0.apk` und die `.sha256`-Datei unter
   `https://github.com/tobuff/vlowstate/releases/download/v1.0.0/` liegen.
   Vorher die GitHub-Secrets für den Release-Keystore setzen; keine Secrets
   ins Repository schreiben.
3. **Sechs-Monats-Regel prüfen:** Ohne anerkannte Ausnahme ist die Einreichung
   erst ab **16. Juni 2027** möglich. Die Policy zu diesem Zeitpunkt erneut
   prüfen (insbesondere Änderungen an Build-/Metadatenanforderungen).
4. **Reproduzierbarkeit erneut prüfen:**
   `scripts/verify-reproducible-build.sh` mit den Release-Signaturwerten aus
   der Umgebung ausführen und den Hash mit dem veröffentlichten APK vergleichen.
   Bei einer neuen Version `versionCode`/`versionName` im Rezept, in den
   Fastlane-Changelogs (`changelogs/<versionCode>.txt`) und in den
   `Binaries`-Variablen aktualisieren.
5. **Rezept in `fdroiddata` übernehmen:** `f-droid/io.github.tobuff.vlowstate.yml`
   als Vorlage nach `metadata/io.github.tobuff.vlowstate.yml` kopieren,
   `commit:` auf den konkreten Tag/Commit setzen und in einer aktuellen
   `fdroiddata`-Umgebung
   `fdroid rewritemeta io.github.tobuff.vlowstate` sowie
   `fdroid lint io.github.tobuff.vlowstate` ausführen und die Formatierung
   übernehmen.
6. **Merge-Request/RFP stellen:** Mit dem Quellcode-Link, der Beschreibung aus
   den Fastlane-Dateien, der Lizenz, dem Hinweis auf die Nur-Lese-Funktion,
   der Reproduzierbarkeitsprüfung und der Bestätigung, dass der Entwickler die
   Einreichung unterstützt. Die Maintainer-Nachricht kann sich an der
   Beschreibung unten orientieren.

## Einreichungstext (Vorschlag)

Vlowstate ist eine schlanke, native Android-App (Kotlin/Compose) zur
Nur-Lese-Überwachung von Victron-Energieanlagen über die Victron VRM Cloud.
Der Nutzer hinterlegt seinen eigenen VRM Access Token; die App zeigt
Batterie-Ladezustand, PV-Leistung, Verbrauch und Netzleistung ereignisgesteuert
per MQTT (REST-Snapshot als Start/Fallback), kennzeichnet fehlende oder
veraltete Werte klar und zeigt eine Tages-/24-h-Energieübersicht in kWh. Drei
Homescreen-Widgets (Battery, Solar, Energy Overview) nutzen 15-Minuten-Daten.
Die App enthält kein Tracking, keine Werbung, keine Analyse, keine Telemetrie,
keine Google Play Services und keinen eigenen Server; sie steuert keine Geräte
und ändert keine Anlageneinstellungen. Sie ist unter GPL-3.0-or-later
lizenziert, unabhängig von Victron Energy und nicht mit einer anderen App
identisch. Build-Werkzeuge und Abhängigkeiten sind frei lizenziert; der
Release-Build ist mit Build-Tools 34.0.0 reproduzierbar und die
Entwickler-Signatur ist über `AllowedAPKSigningKeys` freigegeben. Das
Fastlane-Material liegt im Quellcode-Repository.

## Vorbereitete Dateien

- `fastlane/metadata/android/en-US/{title,short_description,full_description}.txt`
  und `fastlane/metadata/android/en-US/changelogs/1.txt`
- `fastlane/metadata/android/de-DE/{title,short_description,full_description}.txt`
  und `fastlane/metadata/android/de-DE/changelogs/1.txt`
- `f-droid/io.github.tobuff.vlowstate.yml` (Rezeptvorlage, nicht Teil des
  App-Builds)
- `scripts/verify-reproducible-build.sh` (bitgenauer Nachbau)
- `docs/etappe-18-f-droid-vorbereitung.md` (Prüfbericht mit Lizenz- und
  Policy-Prüfung)
- `docs/release-signing.md` (Signaturstrategie, reproduzierbare Builds,
  Signaturwechselhinweis)

## Hinweise

- **Keine Zugangsdaten:** Weder Token noch Keystore oder Passwörter gehören in
  Einreichung, Repository, Logs oder APK.
- **Screenshots:** In dieser Umgebung stand kein Gerät/Emulator zur Verfügung;
  Screenshots/Feature-Grafik sind optional und können später ergänzt werden.
- **Keine Zusage:** Alle Aussagen zur Aufnahme, zu Anti-Features oder zur
  Reproduktion auf dem F-Droid-Buildserver trifft F-Droid selbst.
