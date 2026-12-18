# Etappe 17 – GitHub-Release 1.0

**Stand:** 18. Dezember 2026

## Ziel

Eine installierbare und dokumentierte erste öffentliche Version
veröffentlichen.

## Umgesetzt

- **App-Name und Kennung final:** App-Name `Vlowstate` in der Oberfläche,
  Application ID `io.github.tobuff.vlowstate`, Repository
  <https://github.com/tobuff/vlowstate>, Version `1.0.0` (`versionCode 1`).
- **Eigenes App-Icon:** Adaptives Icon   (`mipmap-anydpi-v26/ic_launcher.xml`
  und `ic_launcher_round.xml`) mit selbst gezeichnetem Vektor-Vordergrund
  (weißer Ring mit Blitz) und blauem Hintergrund. Keine fremden Grafiken oder
  Marken; Nutzungsrechte liegen beim Projekt (GPL-3.0-or-later). Im Manifest
  als `android:icon`/`android:roundIcon` eingebunden; der bisherige
  Lint-Hinweis `MissingApplicationIcon` entfällt.
- **Dokumentation:** README mit vollständigem Funktionsumfang, Status,
  Installationshinweis, Datenschutz- und Signaturhinweis; neue
  Installationsanleitung `docs/installation.md`, Datenschutzinformationen
  `docs/datenschutz.md`, Release Notes `docs/release-notes-1.0.0.md`.
- **Lizenz:** Vollständiger GPL-3.0-or-later-Text in `LICENSE`, SPDX-Kopfzeilen
  in Quellen und Workflows, Lizenzhinweis in App, README und Release Notes.
- **Release-Signatur:** Langfristiger RSA-4096-Schlüssel (PKCS#12, Alias
  `vlowstate`, 10.000 Tage) außerhalb des Repositories erzeugt und
  passwortgeschützt gesichert. Signaturwerte werden nur über
  Umgebungsvariablen an Gradle übergeben; ohne sie entsteht ein unsigniertes
  Release-APK, niemals eine Debug-Signatur. SHA-256-Fingerprint in
  `docs/release-signing.md` und Release Notes dokumentiert.
- **GitHub-Release-Workflow:** `.github/workflows/release.yml` für Tags `v*`:
  Keystore aus Secret temporär bereitstellen, Release bauen/signieren,
  Signatur mit `apksigner` prüfen, SHA-256-Prüfsumme erzeugen, GitHub Release
  mit APK, Prüfsumme und Release Notes veröffentlichen, temporären Keystore
  löschen.
- **Lokales Release-Skript:** `scripts/build-release.sh` baut, prüft Signatur
  und Zip-Ausrichtung und gibt den APK-Hash aus.
- **Reproduzierbare Builds vorbereitet:** gepinnte Tool-/Bibliotheksversionen,
  feste Version, keine Debug-Konfiguration im Release, keine
  Abhängigkeitsmetadaten im APK (`dependenciesInfo`), `SOURCE_DATE_EPOCH` im
  Build-Skript, keine Secrets im Build. Bitgenauer Nachweis folgt in Etappe 18.
- **F-Droid-Signaturwechselhinweis:** In README, Installationsanleitung,
  Release Notes und `docs/release-signing.md` ausdrücklich dokumentiert, dass
  ein Wechsel auf einen F-Droid-Schlüssel kein In-place-Update erlaubt und
  eine Deinstallation lokale App-Daten entfernen kann.
- **Tests:** Neue statische Suite `ReleaseReadinessTest` prüft Version,
  Kennung, Icon-Ressourcen, Manifest-Icon, Lizenz, Dokumentation,
  Release-Workflow, Signaturkonfiguration und das Fehlen von Schlüsseldateien
  im Repository.

## Prüfungen und Ergebnisse

- `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`
  → erfolgreich: **315 Tests in 36 Suiten, 0 Fehler, 0 übersprungen**;
  **Lint: 0 Errors, 16 bekannte Warnungen** (Versionshinweise AGP/Compose/
  Activity/Glance/WorkManager sowie `ObsoleteSdkInt` für den
  `mipmap-anydpi-v26`-Ordner bei `minSdk 26`). Der frühere Hinweis
  `MissingApplicationIcon` ist entfallen.
- Release-Build mit lokalem Release-Schlüssel:
  `./scripts/build-release.sh` → erfolgreich; `apksigner verify --verbose
  --print-certs` und `zipalign -c -v 4` erfolgreich.
  Release-APK: 9.284.152 Bytes (ca. 8,9 MiB), SHA-256
  `3871782b7a6d3c25c6661e1e01fac24d00899c901e6542f567d44e53968435a1`.
- Signatur-Fingerprint (SHA-256):
  `88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`
- Release-APK mit `aapt dump badging` geprüft: Paket
  `io.github.tobuff.vlowstate`, Version `1.0.0`, Icon vorhanden, keine
  Debug-Kennzeichnung.
- Keine Secrets im Repository oder APK: keine Keystore-/Passwortdateien im
  Git-Baum, keine Zugangsdaten in Quellcode/Fixtures/Doku; APK-Inhalt auf
  Keystore-/Passwortdateien geprüft.
- Kein Live-Broker-/Anlagentest; das echte Token und die echte Anlage wurden
  nicht verwendet.

## Offene Punkte / Grenzen

- **Clean Install und Update einer älteren Version:** In dieser Umgebung
  steht kein Android-Gerät/Emulator (kein KVM) zur Verfügung; der reale
  Installations-, Update- und Signaturprüflauf auf einem Gerät steht aus.
  Die Signatur wurde mit `apksigner` geprüft, die Update-Fähigkeit ergibt sich
  aus derselben Application ID und demselben langfristigen Schlüssel.
- **Sichtbare Oberfläche/Icon auf Gerät:** nicht visuell geprüft.
- **Bitgenaue Reproduzierbarkeit:** in Etappe 18 mit unabhängigem Nachbau zu
  verifizieren.
- **GitHub-Release-Veröffentlichung:** Der Workflow ist vorbereitet; das
  tatsächliche Pushen des Tags und Veröffentlichen des Releases erfolgt erst
  nach ausdrücklicher Freigabe durch den Auftraggeber (in dieser Umgebung
  wurde nichts gepusht).
