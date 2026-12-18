# Vlowstate – Sicherheits-, Datenschutz- und Berechtigungsprüfung

**Roadmap-Etappe 14 · Stand: 17. Dezember 2026**

Geprüft wurden Quellcode, Quellmanifest, zusammengeführtes Debug-Manifest,
Backup-Regeln, Build-Konfiguration und die aufgelöste Laufzeitabhängigkeiten
(`:app:dependencies --configuration debugRuntimeClasspath`).
Ein realer Netzwerk-Mitschnitt auf einem Gerät und ein Live-Broker-/Anlagentest
waren mangels Gerät/Emulator und wegen des grundsätzlichen Token-Verbots nicht
möglich.

## Berechtigungen

| Berechtigung / Komponente | Herkunft | Bewertung |
|---|---|---|
| `android.permission.INTERNET` | Quellmanifest | Erforderlich für die ausschließlich lesenden HTTPS-Aufrufe an die VRM-API und die TLS-MQTT-Verbindung. |
| `android.permission.ACCESS_NETWORK_STATE` | Quellmanifest | Erforderlich für die Netzwerkwechsel-Erkennung der reinen Vordergrund-Live-Sitzung (`ConnectivityManager`-Callback). |
| `android.permission.WAKE_LOCK` | WorkManager (zusammengeführtes Manifest) | Erforderlich, damit der periodische Widget-Worker seine kurze Arbeit auch bei schlafendem Gerät abschließen kann. Im App-Code werden keine eigenen WakeLocks erworben. |
| `android.permission.RECEIVE_BOOT_COMPLETED` | WorkManager (zusammengeführtes Manifest) | Erforderlich, damit WorkManager die 15-Minuten-Widget-Aktualisierung nach einem Neustart wieder einplant. |
| `android.permission.FOREGROUND_SERVICE` | WorkManager (zusammengeführtes Manifest) | **Entfernt** per `tools:node="remove"`: Die App nutzt kein Foreground-Work und keinen Foreground-Service. |
| `androidx.work.impl.foreground.SystemForegroundService` | WorkManager | **Entfernt** per `tools:node="remove"` im Quellmanifest. |
| `io.github.tobuff.vlowstate.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | `androidx.core` | Interne Signatur-Berechtigung für nicht exportierte dynamische Receiver der eigenen App; keine System- oder Nutzerberechtigung. |
| WorkManager-/Glance-/AndroidX-Komponenten | Bibliotheken | Nicht exportierte Dienste/Receiver oder durch Systemberechtigungen (`BIND_JOB_SERVICE`, `BIND_REMOTEVIEWS`, `DUMP`) geschützt; die App startet sie nur über WorkManager bzw. den Launcher. |

Es gibt keine gefährlichen Laufzeitberechtigungen (kein Standort, keine Kamera,
kein Mikrofon, keine Kontakte, kein Speicher, keine Benachrichtigungen, kein
SMS/Telefon). Der Quellmanifest enthält weiterhin ausschließlich `INTERNET` und
`ACCESS_NETWORK_STATE` sowie die beiden Entfernungsanweisungen.

## Netzwerkverkehr

| Ziel | Protokoll / Methode | Zweck und Auslöser |
|---|---|---|
| `https://vrmapi.victronenergy.com/v2/` | HTTPS, ausschließlich `GET` | Dokumentierte Endpunkte `/users/me`, `/users/{idUser}/installations?extended=1` und `/installations/{idSite}/stats?type=venus|live_feed&interval=15mins`. Auslöser: Tokenprüfung, Anlagenliste, REST-Snapshot/Fallback/Resync, 1-Minuten-Energieblock bei sichtbarem Dashboard, manueller Refresh, Widget-Worker. Keine POST/PUT/PATCH/DELETE-Aufrufe. |
| `ssl://<mqtt_host>:8883` (`mqtt_host` dynamisch aus der VRM-Antwort) | MQTT 3.1.1 über TLS mit `venus_ca.crt`, QoS 0 | Nur bei sichtbarem Dashboard im Vordergrund. Abos ausschließlich auf die belegten `N/<portal-id>/...`-Filter; einziger Publish ist der freigegebene typisierte Read-Request `R/<portal-id>/keepalive` (nicht retained, initial leer, danach alle 30 s `suppress-republish`). Keine Hintergrundverbindung. |
| `https://vrm.victronenergy.com` | Externer Browser (System-Intent) | Nur nach ausdrücklichem Tippen auf die Token-Anleitung; die App selbst kontaktiert diese Seite nicht. |
| `https://www.gnu.org/licenses/gpl-3.0.html` | Externer Browser (System-Intent) | Nur nach ausdrücklichem Tippen auf „GPL-3.0 im Browser öffnen“; die App selbst kontaktiert diese Seite nicht. |

Es gibt keinen eigenen Server, keine WebView, kein Klartext-HTTP
(`android:usesCleartextTraffic="false"`), keine weiteren fest verdrahteten
Hostnamen und keine Verbindungen zu nicht dokumentierten Drittservern.
Der Broker-Hostname wird auf gültige Hostnamen geprüft; die MQTT-Verbindung
nutzt die mitgelieferte Victron-CA mit Zertifikats- und Hostnameprüfung
(`isHttpsHostnameVerificationEnabled = true`, kein Trust-all).

## Logs und Token

- Im gesamten Produktionscode (`app/src/main/java`) gibt es keine Aufrufe von
  `android.util.Log`, `Log.`, `println`, `printStackTrace`, `System.out`,
  `System.err` oder `Timber`; `LiveLayerSecurityTest.mainSourcesContainNoLoggingCalls`
  sichert das statisch ab.
- `VrmUser`, `VrmMqttCredentials` und `ResolvedLiveConnection` redigieren
  E-Mail und Token in `toString()`; der REST-Client maskiert einen etwaigen
  Tokenfund in Fehlertexten als `[redacted]`.
- Der Access Token wird ausschließlich AES-256-GCM-verschlüsselt mit einem
  nicht exportierbaren Android-Keystore-Schlüssel in privaten
  SharedPreferences (`vlowstate_token.xml`) abgelegt. Es gibt keinen
  Klartext-Fallback.
- Messwert- und Widget-Caches sowie Einstellungen enthalten ausschließlich
  Messwerte, Zeitbezüge, Anlagen-IDs und Anzeigeeinstellungen; keine
  Zugangsdaten, Tokens oder Authentifizierungsheader.
- Das Eingabefeld zeigt den Token auf ausdrücklichem Wunsch im Klartext an und
  warnt vor Mitlesern; der Wert wird nicht in `rememberSaveable` gehalten und
  nach erfolgreichem Speichern geleert. Tests und Fixtures enthalten keine
  echten Tokens.

## Backup-Regeln

- `android:allowBackup="false"` deaktiviert Cloud-Backups.
- `res/xml/backup_rules.xml` und `res/xml/data_extraction_rules.xml` schließen
  **alle** privaten SharedPreferences (`domain="sharedpref" path="."`) von
  Cloud-Backup und Geräteübertragung aus. Das umfasst Token, Messwert- und
  Widget-Caches, Einstellungen, Anlagenauswahl, Widget-Zuordnungen und
  Energieblock-Auswahl.
- Der Keystore-Schlüssel ist nicht exportierbar und nicht Teil von Backups.
- `ManifestAndBackupRulesTest` prüft Manifest, Berechtigungen und beide
  Backup-Regeldateien statisch. Ein echter Backup-/Restore-Lauf auf einem
  Gerät steht aus.

## Abhängigkeiten und Lizenzen

Direkte Abhängigkeiten (alle Laufzeitabhängigkeiten außer JUnit/MockWebServer):

| Bibliothek | Version | Lizenz | Zweck |
|---|---|---|---|
| Jetpack Compose BOM / UI / Material 3 | BOM 2024.10.01, UI 1.7.5, Material 3 1.3.1 | Apache-2.0 | Oberfläche |
| `androidx.activity:activity-compose` | 1.9.3 | Apache-2.0 | Compose-Activity |
| `androidx.glance:glance-appwidget` | 1.1.1 | Apache-2.0 | Widgets |
| `androidx.work:work-runtime-ktx` | 2.10.1 | Apache-2.0 | 15-Minuten-Widget-Aktualisierung |
| `com.squareup.okhttp3:okhttp` (+ Okio) | 4.12.0 (+ 3.6.0) | Apache-2.0 | Lesende HTTPS-Aufrufe |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.7.3 | Apache-2.0 | JSON-Verarbeitung |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.9.0 | Apache-2.0 | Asynchrone Abläufe |
| Kotlin Standardbibliothek | 2.0.21 | Apache-2.0 | Sprache/Laufzeit |
| Eclipse Paho Java Client `org.eclipse.paho.client.mqttv3` | 1.2.5 | EPL-2.0 **oder** EDL-1.0 (Dual-Lizenz) | MQTT-Transport; keine transitiven Abhängigkeiten; Kapselung in `PahoVrmMqttTransport` |
| `com.google.guava:listenablefuture` | 1.0 | Apache-2.0 | Transitiv über AndroidX |
| `org.jetbrains:annotations` | 23.0.0 | Apache-2.0 | Transitiv über Kotlin |
| JUnit | 4.13.2 | EPL-1.0 | Nur Test |
| OkHttp MockWebServer | 4.12.0 | Apache-2.0 | Nur Test |

Aufgelöste transitive AndroidX-Gruppen (alle Apache-2.0, Versionen aus dem
`debugRuntimeClasspath`): `androidx.activity` 1.9.3, `androidx.annotation`
1.8.1/1.4.1, `androidx.arch.core` 2.2.0, `androidx.autofill` 1.0.0,
`androidx.collection` 1.4.4, `androidx.compose.*` 1.7.5, `androidx.concurrent`
1.1.0, `androidx.core` 1.13.1 (+ `core-remoteviews` 1.1.0),
`androidx.customview` 1.0.0, `androidx.datastore` 1.0.0, `androidx.emoji2`
1.3.0, `androidx.glance` 1.1.1, `androidx.graphics` 1.0.1,
`androidx.interpolator` 1.0.0, `androidx.lifecycle` 2.8.3,
`androidx.profileinstaller` 1.3.1, `androidx.room` 2.6.1, `androidx.savedstate`
1.2.1, `androidx.sqlite` 2.4.0, `androidx.startup` 1.1.1, `androidx.tracing`
1.2.0, `androidx.versionedparcelable` 1.1.1, `androidx.work` 2.10.1.
Insgesamt löst `debugRuntimeClasspath` 110 Koordinaten auf (inklusive BOMs und
`-jvm`-Varianten); keine davon ist ein proprietäres oder Tracking-SDK.

Weitere Bestandteile:

- `app/src/main/res/raw/venus_ca.crt`: offizielle Victron-CA aus
  `victronenergy/dbus-flashmq` (MIT-Lizenz, Commit
  `88d485fe45a0573940a0d7ab84fa2827a467bb9d`, SHA-256
  `cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710`).
- Keine gebündelten Schriftarten, keine fremden Grafiken, keine App-Icons von Dritten. Das eigene adaptive App-Icon (selbst gezeichneter Vektor-Ring mit Blitz auf Blau) wurde in Roadmap-Etappe 17 ergänzt; der frühere Lint-Hinweis `MissingApplicationIcon` entfällt.
- Build-Werkzeuge (nicht Teil der App): Gradle 8.9 (Apache-2.0), Android Gradle
  Plugin 8.7.2 (Apache-2.0), Kotlin-Plugin 2.0.21 (Apache-2.0), JDK 17
  (GPL-2.0 mit Classpath-Exception), Android SDK/Build-Tools gemäß Android
  SDK License.

Alle Laufzeitlizenzen sind mit GPL-3.0-or-later vereinbar. Die
Abhängigkeits- und Lizenzliste ist damit vollständig dokumentiert.

## Tracking und Google Play

- Keine Google-Play-Services-, Firebase-, Crashlytics-, Analytics-, Werbe- oder
  Telemetrie-Abhängigkeit.
- Keine Tracking- oder Analyseaufrufe im Quellcode.
- `SecurityAuditTest` prüft statisch, dass Build-Konfiguration und Quellcode
  weder Tracking-/Play-SDK-Namen noch `WebView`/`loadUrl` enthalten und dass
  ausschließlich die drei dokumentierten HTTPS-Hosts verwendet werden.
- Die Repositories `google()`/`mavenCentral()` dienen ausschließlich dem Bezug
  der AndroidX-/Kotlin-/OkHttp-/Paho-Artefakte; `com.google.guava:listenablefuture`
  ist eine kleine Future-Schnittstelle und kein Play-Services-Paket.

## Prüfergebnis

- Abschlusslauf: `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → Exit 0.
- **288 Tests in 34 Suites, 0 Fehler, 0 übersprungen.**
- Android Lint: **0 Errors, 16 bekannte Warnungen** (Versionshinweise zu AGP/Compose/Activity/Glance/WorkManager sowie der bekannte `MissingApplicationIcon`-Hinweis, da das eigene Icon in Etappe 17 folgt).
- Zusammengeführtes Debug-Manifest geprüft: nur `INTERNET`, `ACCESS_NETWORK_STATE` sowie die WorkManager-Berechtigungen `WAKE_LOCK` und `RECEIVE_BOOT_COMPLETED` (plus die interne Signatur-Berechtigung von `androidx.core`); `FOREGROUND_SERVICE` und `SystemForegroundService` sind entfernt.

## Offene Punkte

- Kein realer Netzwerk-Mitschnitt (z. B. mit Proxy/VPN) auf einem Gerät und
  kein Live-Broker-/Anlagentest in dieser Umgebung; die Prüfung ist statisch
  und über Unit-Tests/MockWebServer/lokalen TLS-Testserver belegt.
- Echter Backup-/Restore- bzw. Geräteübertragungslauf und echte
  Keystore-/Conscrypt-Prüfung stehen auf einem Android-Gerät aus.
- Das zusammengeführte Manifest wurde aus dem Debug-Build geprüft; der
  Release-Build wird in Etappe 17 final geprüft.
- Paho 1.2.5 ist die aktuelle Java-Release (Stand Juli 2020) ohne bekannte
  offene Schwachstelle für diese Version; das Wartungsrisiko bleibt und wird
  durch die Kapselung im Transport-Adapter begrenzt.

## Nachtrag Etappe 17 (18. Dezember 2026)

- Eigenes adaptives App-Icon ohne fremde Grafiken ergänzt (`res/mipmap-anydpi-v26/ic_launcher*.xml`, `res/drawable/ic_launcher_foreground.xml`, `res/values/colors.xml`); Rechte beim Projekt unter GPL-3.0-or-later.
- Release-Build-Konfiguration geprüft: `isDebuggable = false`, `isJniDebuggable = false`, keine Debug-Signatur, `dependenciesInfo` nicht im APK. Signaturwerte ausschließlich aus Umgebungsvariablen/GitHub-Secrets; Keystore und Passwörter liegen außerhalb des Repositories, keine Schlüssel-/Passwortdateien im Git-Baum.
- Release-APK mit `apksigner verify --verbose --print-certs` und `zipalign -c -v 4` geprüft; SHA-256-Fingerprint in `docs/release-signing.md` dokumentiert. Keine Secrets im APK oder Repository.
- Offen bleiben die manuellen Geräteprüfungen (Clean Install, Update einer älteren Version, sichtbare Oberfläche/Icon, TLS/Conscrypt, Keystore, WorkManager/Doze, Backup-/Geräteübertragung).
- Abschlusslauf Etappe 17: 315 Tests in 36 Suiten, 0 Fehler, 0 übersprungen; Lint 0 Errors, 16 bekannte Warnungen (Versionshinweise und `ObsoleteSdkInt` für `mipmap-anydpi-v26`; `MissingApplicationIcon` entfallen).

## Nachtrag Etappe 18 (18. Dezember 2026)

- **Reproduzierbarkeit:** Der Release-Build ist mit Build-Tools 34.0.0 und deaktivierten VCS-Metadaten (`vcsInfo.include = false`) bitgenau reproduzierbar; zwei getrennte Nachbauten ergaben dieselbe SHA-256-Prüfsumme (`426c18bfe77642a0db510695e9b526784c611b00643e9dba0723fb1bfb16bff6`). Die F-Droid-Doku empfiehlt Build-Tools 34, weil `apksigner` ab 35 für `apksigcopier` problematisch ist. `apksigcopier compare --unsigned` mit `apksigner` 34.0.0 übertrug die Signatur der signierten Release-APK erfolgreich auf eine unsignierte Release-APK desselben Quellstands und verifizierte sie (Exit 0).
- **Abhängigkeiten:** Zusätzlich explizit eingebunden ist `androidx.lifecycle:lifecycle-runtime-compose:2.8.3` (Apache-2.0); sie war bereits transitiv über Activity/Compose vorhanden und wird für die pausierbare Dashboard-Animation (`LocalLifecycleOwner`) genutzt. Die vollständige Lizenzübersicht steht in `docs/etappe-18-f-droid-vorbereitung.md`; weiterhin keine Tracking-/Play-Services-/Werbe-SDKs.
- **Animation:** Die pulsierende Dashboard-Darstellung wurde mit 10 statt 60 Aktualisierungen pro Sekunde und Pause im Hintergrund wieder eingebaut; Details in `docs/etappe-16-performance-stabilitaet.md` (Nachtrag) und `docs/technische-entscheidungen.md`. Eine reale CPU-/Akku-Messung auf einem Gerät steht weiterhin aus.
