# Etappe 18 – F-Droid-Vorbereitung und Einreichung

**Stand:** 18. Dezember 2026 · **Version:** 1.0.0

## Ziel

Das Projekt für eine mögliche Aufnahme ins offizielle
F-Droid-Hauptrepository vorbereiten. Die Aufnahme selbst entscheidet F-Droid;
sie ist keine Voraussetzung für die technische Fertigstellung von Version 1.0.
Es wurde nichts gepusht, kein Tag veröffentlicht und kein Einreichungs-Merge-Request
gestellt.

## Inclusion Policy erneut geprüft

Am 18. Dezember 2026 wurden die F-Droid Inclusion Policy
(<https://f-droid.org/docs/Inclusion_Policy/>), die Hinweise zu
reproduzierbaren Builds (<https://f-droid.org/docs/Reproducible_Builds/>),
die Build-Metadaten-Referenz
(<https://f-droid.org/docs/Build_Metadata_Reference/>) und die Angaben zu
Beschreibungen/Medien (<https://f-droid.org/en/docs/All_About_Descriptions_Graphics_and_Screenshots>)
erneut geprüft. Daraus ergibt sich für Vlowstate:

- **Freie Software:** GPL-3.0-or-later, vollständiger Lizenztext in `LICENSE`,
  SPDX-Kopfzeilen in den Quellen. Keine zusätzlichen Nutzungsbeschränkungen.
- **Build und Reproduzierbarkeit:** Der Build nutzt ausschließlich freie
  Werkzeuge (Gradle, Kotlin, OpenJDK 17, Android-SDK). Vorab gebaute
  Bibliotheken stammen aus vertrauenswürdigen Maven-Repositories (Google
  Maven/Maven Central); die offiziellen Android-SDK-Pakete sind für die
  Reproduktion zugelassen. Es gibt keine proprietären Build-Werkzeuge.
- **Keine proprietären Tracking-/Werbe-SDKs:** Keine Google Play Services,
  kein Firebase, kein Crashlytics, keine Werbe- oder Analysebibliotheken, keine
  Telemetrie. Die einzige Netzverbindung geht lesend an die Victron-Dienste des
  Nutzers (sowie optional der Browser-Link zum GPL-Lizenztext).
- **Eindeutige Application ID:** `io.github.tobuff.vlowstate`, abgeleitet vom
  öffentlichen GitHub-Konto; es wurde keine eigene Domain erfunden. Die
  Empfehlung der Policy, eine eigene Entwicklerdomain zu verwenden, ist damit
  nicht erfüllt; die ID ist dennoch eindeutig und bleibt dauerhaft bestehen.
- **Eigenständiger Nutzen:** schlanke native Oberfläche ohne WebView, gezielte
  Nur-Lese-Überwachung von Victron-Anlagen über den persönlichen VRM-Token,
  ereignisgesteuerte Live-Werte per MQTT mit REST-Fallback, transparente
  Kennzeichnung fehlender/veralteter Werte, Tages-/24-h-Energieübersicht und
  drei eigenständige Homescreen-Widgets; keine Werbung, kein Tracking, kein
  eigener Server. Keine bloße Umbenennung einer anderen App.
- **Keine nachgeladenen ausführbaren Dateien:** Die App lädt keine Plugins,
  Updater oder sonstigen ausführbaren Binärdateien nach.
- **Sechs Monate öffentliche Entwicklung:** Das öffentliche Repository wurde
  am 16. Dezember 2026 angelegt. Am 18. Dezember 2026 sind erst zwei Tage
  vergangen. Ohne eine von F-Droid akzeptierte Ausnahme (z. B. nachweisbare
  Nutzer oder Wartung anderer F-Droid-Apps) ist eine Einreichung ins
  Hauptrepository daher erst ab **16. Juni 2027** sinnvoll. Eine Ausnahme wird
  nicht vorausgesetzt. Zudem sind die späteren lokalen Commits in dieser
  Umgebung noch nicht nach GitHub gepusht; vor der Einreichung muss die
  öffentliche Historie vollständig veröffentlicht werden.
- **Weitere Qualitätsanforderungen:** Die App ist funktional, nützlich und
  wird aktiv gepflegt; die tatsächliche Aufnahme und eine erneute Prüfung der
  Policy zum Einreichungszeitpunkt bleiben F-Droid vorbehalten.

## Abhängigkeiten, Build-Werkzeuge und Assets

Geprüft wurden der aufgelöste Laufzeit-Klassenpfad (`releaseRuntimeClasspath`,
111 Maven-Koordinaten inklusive Transitiver), die Testabhängigkeiten, die
Build-Werkzeuge und alle Assets. Die Lizenzangaben stammen aus den
POM-/Modul-Metadaten der Gradle-Cache-Artefakte; dies ist eine technische
Bestandsaufnahme, keine Rechtsberatung.

| Bereich | Komponenten (Auswahl) | Lizenz | Bewertung |
|---|---|---|---|
| Laufzeit UI/AndroidX | Compose UI/Foundation/Material 3, Activity, Lifecycle, Glance, WorkManager, Core, DataStore, Room, SQLite, ProfileInstaller, Startup, Tracing, Graphics Path | Apache-2.0 | frei, GPL-kompatibel; in `app/build.gradle.kts` bzw. transitiv |
| Laufzeit Protobuf-Hilfsklasse | `androidx.glance:glance-appwidget-external-protobuf:1.1.1` | BSD-3-Clause | frei, GPL-kompatibel |
| Laufzeit Kotlin | Kotlin-Stdlib 2.0.21, Coroutines 1.9.0, Serialization 1.7.3 | Apache-2.0 | frei, GPL-kompatibel |
| Laufzeit HTTP/JSON | OkHttp 4.12.0, Okio 3.6.0 | Apache-2.0 | frei, GPL-kompatibel |
| Laufzeit MQTT | Eclipse Paho `org.eclipse.paho.client.mqttv3:1.2.5` | EPL-2.0 / EDL-1.0 (BSD-3-Clause-äquivalent) | frei, mit GPL-3.0-or-later kompatibel; im Transport-Adapter gekapselt |
| Laufzeit Future-Schnittstelle | `com.google.guava:listenablefuture:1.0` | Apache-2.0 | kleine Schnittstelle, kein Play-Services-Paket |
| Test | JUnit 4.13.2 | EPL-1.0 | nur Test, nicht im APK |
| Test | OkHttp MockWebServer 4.12.0 | Apache-2.0 | nur Test, nicht im APK |
| Test-Assets | TLS-Testzertifikate/PKCS#12 unter `app/src/test/resources/tls/` | selbst erzeugte Fixtures | nur Test, nicht im APK, kein Produktionsvertrauen |
| Build | Gradle 8.9 + Wrapper-JAR, Android Gradle Plugin 8.7.2, Kotlin-Plugin 2.0.21 | Apache-2.0 | freie Build-Werkzeuge, Versionen gepinnt |
| Toolchain | OpenJDK 17 (lokal Temurin, GPLv2+CE; F-Droid-Buildserver Debian-OpenJDK 17), Android SDK Plattform 35, Build-Tools 34.0.0 | freie Toolchain / offizielle SDK-Komponenten | zulässig; SDK-Binärdateien werden von F-Droid ausgenommen |
| Native Bibliothek | `libandroidx.graphics.path.so` (4 ABIs) aus `androidx.graphics:graphics-path:1.0.1` | Apache-2.0 | aus vertrauenswürdigem Maven-AAR, gestrippt, kein eigener NDK-Build |
| App-Assets | Eigenes adaptives Icon (`ic_launcher_foreground.xml`, Farben, `mipmap-anydpi-v26`) | GPL-3.0-or-later (Projekt) | selbst gezeichnet, keine fremden Grafiken, keine Schriftarten |
| TLS-Vertrauensanker | `app/src/main/res/raw/venus_ca.crt` aus `victronenergy/dbus-flashmq` (Commit `88d485fe45a0573940a0d7ab84fa2827a467bb9d`) | MIT | öffentliches CA-Zertifikat, Provenienz und SHA-256 in `docs/adr/ADR-001-live-mqtt.md` dokumentiert |

Es gibt keine Abhängigkeit von Google Play Services, Firebase, Crashlytics,
Werbe-, Analyse- oder Telemetrie-SDKs und keine proprietären Komponenten im
APK. Paho 1.2.5 ist die einzige Laufzeitkomponente außerhalb von
Apache-2.0/BSD-3-Clause; die Lizenzlage und das Wartungsrisiko sind bereits in
`docs/adr/ADR-001-live-mqtt.md` und `docs/technische-entscheidungen.md`
dokumentiert.

## Reproduzierbare Builds und F-Droid-Signaturübernahme

- **Gepinnte Toolchain:** Gradle 8.9 (Wrapper), AGP 8.7.2, Kotlin 2.0.21,
  Java 17, Compose BOM 2024.10.01 und alle Bibliotheksversionen im Version
  Catalog; keine dynamischen Versionen.
- **Build-Tools 34.0.0:** Die aktuelle F-Droid-Doku zu reproduzierbaren Builds
  weist darauf hin, dass `apksigner` aus Build-Tools ab 35.0.0 RC1 APKs
  erzeugt, deren Signatur sich mit `apksigcopier` nicht zuverlässig auf einen
  F-Droid-Nachbau übertragen lässt. Deshalb ist `buildToolsVersion = "34.0.0"`
  fest gesetzt (AGP-8.7-Standard); CI, Release-Workflow und
  `scripts/build-release.sh` installieren bzw. verwenden Build-Tools 34.0.0.
- **VCS-Metadaten deaktiviert:** `vcsInfo.include = false` im Release-Build
  entfernt `META-INF/version-control-info.textproto` (Commit/Revision und
  Pfadabhängigkeit). Dadurch sind Builds aus Git-Checkout und Quellarchiv
  unabhängig vom Auscheckpfad und vom `.git`-Verzeichnis.
- **Weitere Einstellungen:** `dependenciesInfo.includeInApk = false`,
  `isDebuggable = false`, `isJniDebuggable = false`, kein R8/Resource-Shrinker,
  feste `versionCode`/`versionName`, `SOURCE_DATE_EPOCH` im Release-Skript,
  keine Secrets/Build-Umgebung im Build.
- **Nachweis:** `scripts/verify-reproducible-build.sh` kopiert den Quellbaum
  zweimal getrennt (ohne `.git`, Build- und IDE-Artefakte), baut beide Male
  mit demselben `SOURCE_DATE_EPOCH` und demselben Release-Schlüssel und
  vergleicht die signierten APKs bitgenau. Ergebnis am 18. Dezember 2026:
  Beide Nachbauten ergaben dieselbe SHA-256-Prüfsumme:
  `426c18bfe77642a0db510695e9b526784c611b00643e9dba0723fb1bfb16bff6`. Damit sind die APKs byteidentisch (stärker als ein
  einzelner Diff); `diffoscope` war in der Umgebung nicht installiert.
- **`apksigcopier`/Signaturübernahme:** `apksigcopier compare --unsigned` mit `apksigner` 34.0.0 übertrug die Signatur der signierten Release-APK erfolgreich auf eine unsignierte Release-APK desselben Quellstands und verifizierte sie (Exit 0).
  Die Voraussetzungen für die Übernahme der vom Entwickler signierten APK
  durch F-Droid (`Binaries`, `AllowedAPKSigningKeys`, `apksigner` 34,
  reproduzierbarer Build) sind damit geprüft. Ob F-Droid den Nachbau tatsächlich
  akzeptiert, entscheidet erst der F-Droid-Buildserver.
- **Grenzen:** Die Bitgleichheit wurde mit derselben Toolchain auf demselben
  Linux-System geprüft, nicht gegen einen unabhängigen F-Droid-Debian-Build.
  Da die App keinen eigenen Native-Code baut (die einzige `.so` ist eine
  gestrippte, vorab gebaute Apache-2.0-Bibliothek aus einem Maven-AAR) und auf
  Java/Kotlin basiert, sind die üblichen Pfad-/NDK-/R8-Ursachen ausgeschlossen;
  der externe Nachweis bleibt dem F-Droid-Buildserver vorbehalten.

## F-Droid-Metadaten und Beschreibung

- **Fastlane-Metadaten:** `fastlane/metadata/android/en-US/` (F-Droid-Fallback)
  und `fastlane/metadata/android/de-DE/` mit `title.txt`,
  `short_description.txt`, `full_description.txt` und `changelogs/1.txt`
  (entspricht `versionCode 1`). Längen innerhalb der F-Droid-Grenzen
  (Titel ≤ 50, Kurzbeschreibung ≤ 80 Zeichen ohne Schlusspunkt, Langtext
  ≤ 4000, Changelog ≤ 500 Zeichen).
- **Keine Screenshots/Feature-Grafik:** In dieser Umgebung steht kein
  Android-Gerät/Emulator zur Verfügung; es werden keine gefälschten
  Screenshots eingereicht. Screenshots sind bei F-Droid optional und können
  später von einem Gerät ergänzt werden.
- **Build-Rezept-Vorlage:** `f-droid/io.github.tobuff.vlowstate.yml` enthält
  Kategorien, Lizenz, Quellcode-/Issue-/Changelog-URLs, `RepoType`/`Repo`,
  `Binaries`-URL (`vlowstate-v%v.apk`), Builds (`versionName`, `versionCode`,
  `commit: v1.0.0`, `gradle: yes`), `AllowedAPKSigningKeys` (SHA-256 ohne
  Doppelpunkte, Kleinschreibung), AutoUpdate-/UpdateCheck-Modus und
  `CurrentVersion`/`CurrentVersionCode`. Die Datei dokumentiert außerdem die
  Voraussetzungen (sechs Monate, Tag/Release, Reproduzierbarkeit) und ist nicht
  Teil des App-Builds.
- **Eigenständigkeit im Text:** Die Beschreibungen nennen ausdrücklich den
  Nur-Lese-Grundsatz, die Live-Werte per MQTT mit REST-Fallback, die
  Widgets, die transparente Datenkennzeichnung, den Verzicht auf Tracking/
  Werbung/Google Play Services und die Unabhängigkeit von Victron Energy.

## Sechs Monate öffentliche Entwicklung und offene Punkte

- **Öffentliche Entwicklungsdauer:** Das Repository wurde am 16. Dezember 2026
  öffentlich erstellt. Die Policy verlangt grundsätzlich mindestens sechs
  Monate aktive öffentliche Entwicklung; die früheste reguläre Einreichung ist
  damit der **16. Juni 2027**, sofern F-Droid keine Ausnahme akzeptiert. Eine
  Ausnahme wird nicht vorausgesetzt und nicht beantragt.
- **Öffentliche Historie:** Die in dieser Umgebung erstellten Commits sind
  lokal auf `main` und wurden nicht gepusht; auch das GitHub-Release und der
  Tag `v1.0.0` sind noch nicht veröffentlicht. Vor einer Einreichung müssen
  Repository-Historie, Tag, Release-APK und Prüfsumme veröffentlicht werden.
- **F-Droid-Werkzeuge:** `fdroidserver`/`diffoscope` waren in dieser Umgebung
  nicht verfügbar; ein `fdroid build` und ein `fdroid rewritemeta`-Lauf konnten
  daher nicht ausgeführt werden. Der Gradle-Release-Build, die Signaturprüfung,
  die Zip-Ausrichtung und der doppelte Nachbau waren erfolgreich. Das Rezept
  sollte vor dem Merge-Request in einer aktuellen `fdroiddata`-Umgebung mit
  `fdroid rewritemeta`/`fdroid lint` geprüft werden.
- **Offen – kein Gerät-/Live-Test:** Kein Emulator/KVM/Gerät und kein Live-Broker-/
  Anlagentest (Token wird nicht verwendet). Geräteprüfungen bleiben offen.

## Signaturstrategie und Auswirkungen

- **Entwickler-signierte APK übernehmen:** `AllowedAPKSigningKeys` im Rezept
  enthält den SHA-256-Fingerprint des langfristigen Release-Schlüssels
  (`88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`).
  F-Droid kann damit nach erfolgreicher Reproduktionsprüfung dieselbe, vom
  Entwickler signierte APK veröffentlichen; Nutzer können zwischen GitHub- und
  F-Droid-Version wechseln, ohne die App zu deinstallieren.
- **Falls F-Droid mit eigenem Schlüssel signiert:** Android erlaubt kein
  In-place-Update über unterschiedliche Signaturen. Vor der Installation der
  F-Droid-Version muss die bisherige App deinstalliert werden; dabei können
  lokale App-Daten (verschlüsselter Token, Einstellungen, Caches, Widgets)
  verloren gehen. Dieser Hinweis steht in README, Installationsanleitung,
  Release Notes und `docs/release-signing.md`.

## Prüfungen und Ergebnisse

- Debug-Abschlusslauf:
  `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`
  → Exit 0; 324 Tests in 38 Suiten, 0 Fehler, 0 übersprungen; Lint: 0 Errors, 19 bekannte Warnungen (Versionshinweise zu AGP/Compose/Activity/Lifecycle/Glance/WorkManager sowie `ObsoleteSdkInt` für `mipmap-anydpi-v26`).
- Release-Build mit lokalem Release-Schlüssel und Build-Tools 34.0.0:
  `./scripts/build-release.sh` → Exit 0; Signatur v2, RSA 4096, Fingerprint
  `88c3f05aa9317eb3e298deaf39db4d899b91b124dc26bfa45b3b5fa58662c2f3`;
  `zipalign -c -v 4` erfolgreich.
- Reproduzierbarkeitsnachweis:
  `SOURCE_DATE_EPOCH=1797600000 ./scripts/verify-reproducible-build.sh` →
  Exit 0; beide Nachbauten identisch (`426c18bfe77642a0db510695e9b526784c611b00643e9dba0723fb1bfb16bff6`).
- Keine Schlüssel-/Passwortdateien im Repository/APK; keine Secrets im Build.
- Kein Live-Broker-/Anlagentest; das echte Token und die echte Anlage wurden
  nicht verwendet.
