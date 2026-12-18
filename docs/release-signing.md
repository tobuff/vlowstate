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
- **Build-Tools 34.0.0:** `buildToolsVersion = "34.0.0"` ist fest gesetzt.
  Laut F-Droid-Doku erzeugt `apksigner` aus Build-Tools ab 35.0.0 RC1 APKs,
  deren Signatur sich mit `apksigcopier` nicht zuverlässig auf einen
  F-Droid-Nachbau übertragen lässt; Build-Tools 34.0.0 ist die empfohlene
  Version und entspricht dem AGP-8.7-Standard.
- **Keine VCS-Metadaten im Release:** `vcsInfo.include = false` entfernt
  `META-INF/version-control-info.textproto`; damit hängt das APK nicht von
  `.git`/Commit-Revision oder vom Auscheckpfad ab.
- `scripts/build-release.sh` setzt `SOURCE_DATE_EPOCH` auf den Zeitpunkt des
  letzten Commits, sofern nicht vorgegeben.
- Die App enthält keine Build-Zeitstempel, keine dynamisch erzeugten
  Versionsstrings und keine Umgebungsabhängigkeiten zur Laufzeit.
- **Bitgenauer Nachweis (Etappe 18):** `scripts/verify-reproducible-build.sh`
  kopiert den Quellbaum zweimal getrennt ohne `.git`/Build-Artefakte, baut
  beide Male signiert mit demselben `SOURCE_DATE_EPOCH` und vergleicht die
  SHA-256-Prüfsummen. Am 18. Dezember 2026 waren beide Nachbauten bitgenau
  identisch (`426c18bfe77642a0db510695e9b526784c611b00643e9dba0723fb1bfb16bff6`). `diffoscope` war nicht installiert; bei
  identischer SHA-256 ist ein Diff ohnehin leer. Der Nachweis erfolgte mit
  derselben Toolchain auf demselben Linux-System; der unabhängige Nachbau auf
  dem F-Droid-Buildserver bleibt F-Droid vorbehalten.
- **F-Droid-Übernahme:** Im Rezept `f-droid/io.github.tobuff.vlowstate.yml`
  sind `Binaries` (GitHub-Release-APK) und `AllowedAPKSigningKeys`
  (SHA-256-Fingerprint ohne Doppelpunkte:
  `88c3f05aa9317eb3e298deaf39db4d899b91b124dc26bfa45b3b5fa58662c2f3`)
  vorbereitet. Damit kann F-Droid nach erfolgreicher Reproduktionsprüfung die
  vom Entwickler signierte APK veröffentlichen. `apksigcopier compare --unsigned` mit `apksigner` 34.0.0 übertrug die Signatur der signierten Release-APK erfolgreich auf eine unsignierte Release-APK desselben Quellstands und verifizierte sie (Exit 0).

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
