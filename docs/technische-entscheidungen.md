# Vlowstate – Technische Entscheidungen (Etappe 2)

**Stand:** 16. Dezember 2026

## Android-Grundkonfiguration

- **Application ID / Namespace:** `io.github.tobuff.vlowstate` (endgültig festgelegt; basiert auf dem GitHub-Konto `tobuff`, keine erfundene Domain).
- **App-Name:** Vlowstate
- **minSdk 26 (Android 8.0):** vom Auftraggeber freigegeben. Begründung: breite Geräteabdeckung, moderne Compose-/Material-3-Unterstützung, Android Keystore mit AES-GCM für die spätere Token-Verschlüsselung ohne Legacy-Fallbacks. Ältere Geräte unter Android 8.0 werden nicht unterstützt.
- **targetSdk / compileSdk 35 (Android 15):** entspricht der installierten stabilen SDK-Plattform und den Build-Tools 35.0.0 der lokalen Toolchain und wird von AGP 8.7.2 vollständig unterstützt. `targetSdk = compileSdk = 35` stellt sicher, dass das aktuelle Verhalten (u. a. Edge-to-Edge, Berechtigungsmodell) geprüft wird.
- **Sprache/UI:** Kotlin, Jetpack Compose, Material 3.
- **Buildsystem:** Gradle 8.9 (Kotlin DSL) mit Version Catalog `gradle/libs.versions.toml`.
- **Java-Ziel:** Java 17 (compileOptions, jvmTarget, JDK 17).

## Versionen

| Komponente | Version | Begründung |
|---|---|---|
| Gradle | 8.9 | lokal vorhandene, kompatible Distribution; unterstützt von AGP 8.7.2 |
| Android Gradle Plugin | 8.7.2 | stabile, lokal verfügbare Version; unterstützt compileSdk 35 |
| Kotlin | 2.0.21 | stabile, lokal verfügbare Version; Compose-Compiler-Plugin enthalten |
| Compose Compiler Plugin | 2.0.21 | entspricht Kotlin-Version |
| Compose BOM | 2024.10.01 | stabile, lokal verfügbare Compose-Versionen |
| activity-compose | 1.9.3 | stabile Basis für eine einzelne Compose-Activity |
| material3 | über BOM | Material-3-Oberfläche |
| compose-ui | über BOM | Compose-UI-Abhängigkeit |

Alle Versionen sind stabile Releases ohne Preview-/Alpha-Kennzeichnung. Weitere Bibliotheken (z. B. HTTP, JSON, DataStore, WorkManager) werden erst in den dafür vorgesehenen Etappen nach Bedarfs- und Lizenzprüfung ergänzt.

## Abhängigkeiten und Berechtigungen

- Aktuell nur die für die Startansicht nötigen Compose-/AndroidX-Bibliotheken.
- **Keine nutzerrelevanten Berechtigungen** in Etappe 2: Das Manifest enthält keinen `<uses-permission>`-Eintrag; insbesondere ist die Internet-Berechtigung noch nicht gesetzt (keine API-Anbindung). Die Bibliothek `androidx.core` (transitiv über activity-compose) ergänzt automatisch die app-interne Signature-Berechtigung `io.github.tobuff.vlowstate.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; sie schützt nur dynamische Broadcast-Receiver innerhalb der eigenen App und ist keine zusätzliche System- oder Nutzerberechtigung.
- `android:allowBackup="false"` als sichere Grundeinstellung; detaillierte Backup-Ausschlussregeln für den Token folgen in Etappe 5.
- Keine Google-Play-Services-Abhängigkeit, keine Tracking-/Analytics-Bibliotheken.

## Projektstruktur (Etappe 2)

- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`
- `gradle/libs.versions.toml`, Gradle-Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/…`)
- `app/build.gradle.kts`, `app/proguard-rules.pro`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/io/github/tobuff/vlowstate/MainActivity.kt`
- `app/src/main/java/io/github/tobuff/vlowstate/ui/theme/Theme.kt`
- Ressourcen: `app/src/main/res/values/strings.xml`, `themes.xml`, `values-night/themes.xml`

## Build lokal

Mit JDK 17 und Android SDK 35:

```bash
ANDROID_HOME=/pfad/zum/android-sdk ./gradlew :app:assembleDebug
```

APK-Ausgabe: `app/build/outputs/apk/debug/app-debug.apk`.

Hinweis: In dieser Umgebung sind JDK/SDK/Gradle unter `.tools/` außerhalb des Repositories installiert; die Pfade sind nicht Teil des Projekts. Der Gradle-Wrapper verwendet die offizielle Gradle-8.9-Distribution.

## VRM-API-Client (Etappe 4)

- Isoliertes Paket `io.github.tobuff.vlowstate.data.vrm`: `VrmApiConfig`, `VrmApiClient`, `VrmApiResult`, `VrmApiError`, `VrmUser`.
- Zentrale Basisadresse `https://vrmapi.victronenergy.com/v2/` in `VrmApiConfig`.
- Authentifizierung ausschließlich per Header `x-authorization: Token <TOKEN>`; kein Bearer, keine Anmeldung mit Passwort.
- In Etappe 4 ist nur der dokumentierte, ungefährliche GET-Aufruf `GET /users/me` implementiert. Es gibt keine POST/PUT/PATCH/DELETE-Methoden und keine Steuerungsfunktionen.
- JSON mit Kotlin Serialization, unbekannte Felder werden ignoriert; sensible Felder wie Name/E-Mail werden nicht in das Modell übernommen.
- Timeouts: 10 s Connect, 15 s Read, 10 s Write, 20 s Call; begrenzte Wiederholungen (max. 3 Versuche) bei 429, 5xx, Timeout und Netzwerkfehlern; bei 429 wird `Retry-After` beachtet (auf 60 s begrenzt).
- Keine Logging-Interceptoren und keine Token-Ausgabe; Fehlermeldungen maskieren den Token zusätzlich als `[redacted]`.
- Unit-Tests mit MockWebServer (GET + Header, 401, 403, 429, 5xx, Timeout, Offline, ungültiges JSON, Redaktion, Basis-URL).
- Der Client ist noch nicht an die Oberfläche angebunden; Token-Eingabe/-Speicherung folgt in Etappe 5.

## CI (Etappe 3)

- GitHub-Actions-Workflow `.github/workflows/ci.yml` läuft bei Push und Pull Request.
- Schritte: JDK 17 (Temurin), Android-SDK 35 mit Build-Tools 35.0.0, Debug-Build (`:app:assembleDebug`), Unit-Tests (`:app:testDebugUnitTest`), Android Lint (`:app:lintDebug`).
- Keine Release-Signatur, keine Secrets, keine produktiven Zugangsdaten; Workflow-Berechtigungen auf `contents: read` beschränkt.
- Schlägt ein Schritt fehl, endet der Job mit Fehlerstatus.
- Aktuell sind noch keine Unit-Tests vorhanden; der Test-Task läuft mit `NO-SOURCE` durch. Erste Tests folgen in Etappe 4 (API-Client).

## Sicherheitsgrundsatz

Siehe `docs/api-spezifikation.md`, Abschnitt 0: Ausschließlich lesende GET-Aufrufe; die Victron-Anlage wird niemals verändert. Der Access Token wird niemals veröffentlicht und bleibt außerhalb des Git-Repositories.
