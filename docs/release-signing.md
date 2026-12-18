# Vlowstate – Release-Signatur und F-Droid-Strategie

**Stand:** 18. Dezember 2026 · **Version:** 1.0.0

## Langfristiger Release-Schlüssel

- **Algorithmus:** RSA 4096 Bit, PKCS#12-Keystore (`.jks`), Alias `vlowstate`,
  Gültigkeit 10.000 Tage.
- **Aufbewahrung:** Der Keystore und die zugehörigen Passwörter liegen
  **außerhalb des Git-Repositories** unter
  `/home/tobias/freebuff/vlowstate-release/` (Verzeichnisrechte `700`,
  Dateirechte `600`). Der Keystore selbst ist mit einem zufälligen,
  langen Passwort verschlüsselt. Es werden keine Schlüssel, Passwörter oder
  `keystore.properties` im Repository oder im APK abgelegt; `.gitignore`
  schließt `*.jks`, `*.keystore`, `keystore.properties` und `.env*` aus.
- **Sicherung:** Der Keystore und das Passwort müssen getrennt und sicher
  gesichert werden (z. B. verschlüsseltes Backup/Passwortmanager). Bei Verlust
  des Schlüssels sind keine Updates mit derselben Signatur mehr möglich.
- **Zertifikatsfingerprint (SHA-256):**
  `88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`
- **Zertifikatsinhaber:** `CN=Vlowstate Release, OU=Vlowstate, O=tobuff, C=DE`.

Der Fingerprint wird nach jedem Release mit `apksigner verify --print-certs`
gegen die veröffentlichte APK geprüft.

## Lokaler Release-Build

Die Signaturwerte werden ausschließlich über Umgebungsvariablen übergeben:

```bash
source ../vlowstate-release/release.env
export JAVA_HOME=... ANDROID_HOME=...
./scripts/build-release.sh
```

Das Skript baut `:app:assembleRelease`, prüft die Signatur mit `apksigner`,
prüft die Zip-Ausrichtung mit `zipalign` und gibt den SHA-256-Hash der APK
aus. Die Ausgabe liegt unter
`app/build/outputs/apk/release/app-release.apk`.

Ohne die Umgebungsvariablen erzeugt Gradle ein unsigniertes Release-APK; es
wird niemals automatisch mit dem Debug-Schlüssel signiert.

## GitHub-Release-Workflow

`.github/workflows/release.yml` läuft bei Tags `v*` und benötigt folgende
Repository-Secrets:

| Secret | Inhalt |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Base64-kodierter Inhalt des Release-Keystores |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore-Passwort |
| `RELEASE_KEY_ALIAS` | `vlowstate` |
| `RELEASE_KEY_PASSWORD` | Schlüssel-Passwort |

Der Workflow dekodiert den Keystore nur temporär auf dem Runner, baut und
signiert das Release-APK, prüft die Signatur mit `apksigner`, erzeugt eine
SHA-256-Prüfsumme, veröffentlicht APK und Prüfsumme als GitHub Release und
löscht den temporären Keystore anschließend wieder. Es werden keine Secrets
in das Repository, in Logs oder in das APK geschrieben.

## Reproduzierbare Builds

- Alle Tool- und Bibliotheksversionen sind im Version Catalog bzw. in den
  Wrapper-Dateien fest gepinnt; es gibt keine dynamischen Versionen.
- `versionCode` und `versionName` sind fest im Buildskript gesetzt.
- Der Release-Build enthält keine Debug-Konfiguration
  (`isDebuggable = false`, `isJniDebuggable = false`, keine Debug-Signatur)
  und keine Abhängigkeits-/Build-Metadaten im APK
  (`dependenciesInfo.includeInApk = false`).
- `scripts/build-release.sh` setzt `SOURCE_DATE_EPOCH` auf den Zeitpunkt des
  letzten Commits, sofern nicht vorgegeben.
- Die App enthält keine Build-Zeitstempel, keine dynamisch erzeugten
  Versionsstrings und keine Umgebungsabhängigkeiten zur Laufzeit.
- Eine bitgenaue Reproduzierbarkeit (z. B. mit `diffoscope`) wird in
  Roadmap-Etappe 18 gegen einen unabhängigen Nachbau geprüft. Die
  Voraussetzungen dafür (gepinnte Toolchain, keine Secrets im Build,
  dokumentierter Build-Befehl) sind mit Etappe 17 geschaffen.

## F-Droid und Signaturwechsel

- Ziel ist, dass F-Droid nach erfolgreicher Prüfung möglichst dieselbe, vom
  Entwickler signierte APK veröffentlichen kann (reproduzierbarer Build).
- **Falls F-Droid später mit einem eigenen Schlüssel signiert:** Android
  erlaubt kein In-place-Update über unterschiedliche Signaturen. Nutzer
  müssen die bisherige App dann deinstallieren, bevor die F-Droid-Version
  installiert werden kann. Eine Deinstallation kann lokale App-Daten
  (verschlüsselter Token, Einstellungen, Caches, Widget-Zuordnungen)
  entfernen. Dieser Hinweis steht auch in den Release Notes, in der
  Installationsanleitung und im README.
- Die Entscheidung über die Aufnahme trifft F-Droid; sie ist nicht
  Bestandteil der technischen Fertigstellung von Version 1.0.
