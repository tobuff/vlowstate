# Vlowstate – Kompatibilitäts- und Robustheitstests (Roadmap-Etappe 15)

**Stand:** 18. Dezember 2026

## Ziel und Vorgehen

Etappe 15 prüft das Verhalten bei unterschiedlichen Victron-Anlagenkonfigurationen und den zusätzlichen Fehlerfällen. Da in der Entwicklungsumgebung weder ein Android-Gerät/Emulator noch das echte VRM-Token verwendet werden darf, wurden die Anlagenvarianten als anonymisierte Fixtures und synthetische Testantworten abgebildet und automatisiert gegen Übersetzer, Repository, Cache, Widget-Auswertung und Dashboard-Logik geprüft. Ein Live-Test gegen echte, abweichende Anlagen und ein Gerätetest stehen aus und sind unten als Einschränkung dokumentiert.

Neue Fixture: `app/src/test/resources/fixtures/installations_variants_extended.json` (sieben anonymisierte Anlagenvarianten, keine echten Anlagendaten, kein Token).

Neue Testsuite: `app/src/test/java/io/github/tobuff/vlowstate/compatibility/InstallationVariantsCompatibilityTest.kt`.

## Kompatibilitätsmatrix

| Konfiguration / Fehlerfall | Automatisierte Prüfung | Ergebnis | Einschränkung / Hinweis |
|---|---|---|---|
| Anlage mit Batteriespeicher (Referenzähnlich, netzgekoppelt) | `gridConnectedWithBattery_hasAllLiveValues` | SoC, PV, Verbrauch und vorzeichenbehaftete Netzleistung werden korrekt als `CURRENT` geliefert. | Kein Live-Gerätetest. |
| Anlage ohne Batteriespeicher | `withoutBattery_staysUnavailableAndNeverZero`, `widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero` | SoC bleibt `UNAVAILABLE` mit `value = null`; im Widget „Nicht verfügbar“ statt `0`. | – |
| Mehrere MPPT-Regler | `multipleMppt_usesAggregatedPdcFallbackAndKeepsTrueZero`, `widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero` | Bei `solar_yield = false` wird der bestätigte Fallback `Pdc` verwendet; aggregierter VRM-Wert wird nicht aufsummiert. Echter `0.0`-Wert bleibt gültig. | Mehrere getrennte MPPT-Instanzen in `/stats` mit demselben Code werden konservativ als `INVALID` behandelt (bestehender Test in `VrmStatsTranslatorTest`); keine Aggregation ungeprüfter Teilwerte. |
| Mehrere Wechselrichter | `multipleInvertersViaMqtt_firstValidTopicWinsWithoutSumming` | REST liefert den aggregierten Anlagenwert; bei mehreren MQTT-PV-Topics gewinnt die erste gültige Topic, es wird nicht doppelt aufsummiert. | Mehrere PV-/Netzquellen werden bewusst nicht ungeprüft addiert (dokumentierte Einschränkung seit Etappe E). |
| Netzanschluss | `gridConnectedWithBattery_hasAllLiveValues`, `multipleMppt_usesAggregatedPdcFallbackAndKeepsTrueZero` | Positive und negative Netzleistung inklusive Vorzeichen sowie echter `0.0`-Wert werden erhalten. | – |
| Inselanlage ohne Netzanschluss | `offGridWithoutGridConnection_gridStaysUnavailableNeverZero`, `widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero` | Fehlende Netzwerte bleiben `UNAVAILABLE`/`null`; kein erfundener `0`-Wert in App oder Widget. | Kein realer Inselanlagen-Test. |
| Fehlender Verbrauchszähler | `missingConsumptionMeter_consumptionStaysUnavailableNeverZero`, `widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero` | Verbrauch bleibt `UNAVAILABLE` mit `value = null`; andere Werte bleiben gültig. | – |
| Generator | `generatorIsCapturedAsUnknownAndNeverShownAsSolarOrConsumption`, `widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero` | `generator` wird als unbekannter Code erfasst und weder als PV noch als Verbrauch fehlinterpretiert. | Eine Generator-Anzeige ist nicht Teil von Version 1.0. |
| Unbekannte/nicht unterstützte Geräte | `unknownDevices_doNotBreakKnownValues` | Unbekannte Codes (`evcharger_power`, `heatpump_power`, `ac_out`) landen in `unknownCodes`, bekannte Werte bleiben unverändert; kein Absturz. | – |
| Mehrere Anlagen | `multipleInstallations_doNotMixValuesOrCaches` | Anlagenwerte und Caches bleiben getrennt; Live-Updates einer nicht angezeigten Anlage werden verworfen. | Mehr als eine zugängliche Anlage war live nicht verfügbar (API-Recherche); Test mit Fixture. |
| Ungültiger Token | `invalidToken_returnsUnauthorizedWithoutValuesOrCrash`, bestehender `VrmApiClientTest`/`InstallationCoordinatorTest` | `UNAUTHORIZED`, keine Werte, kein Tokenleck, kein Absturz. | Kein Live-Token-Test. |
| Widerrufener/nicht ausreichend berechtigter Token | `revokedOrForbiddenToken_returnsForbiddenWithoutValues`, bestehender `InstallationCoordinatorTest` | `FORBIDDEN` bei 403, keine Werte, kein Absturz. | Kein Live-Token-Test. |
| API nicht erreichbar | `apiUnreachable_returnsOfflineWithoutValuesOrCrash` | `OFFLINE`, keine erfundenen Werte, Ladezustand beendet. | – |
| HTTP 429 | `rateLimited_honorsRetryAfterAndStopsAtMaxAttempts`, bestehender `VrmApiClientTest` | Beachtet `Retry-After`, begrenzte Wiederholung bis `maxAttempts`, danach `RATE_LIMITED`; keine Endlosschleife. | – |
| Kein Internet | `noInternetAfterRestart_restoresCachedValuesAsStaleNeverCurrentOrZero`, bestehender `MeasurementRepositoryTest` | Gespeicherter Stand wird nach Neustart als `STALE` mit Originalzeitstempel angezeigt, niemals als `CURRENT` oder `0`; Cache enthält kein Token. | – |
| App-Neustart | `noInternetAfterRestart_restoresCachedValuesAsStaleNeverCurrentOrZero`, bestehende Cache-/Installationstests | Cache und Anlagenauswahl werden über eine neue Repository-Instanz wiederhergestellt. | Echter Prozessneustart auf Gerät steht aus. |
| Widgets nach längerer Inaktivität | `widgetsAfterLongInactivity_stayStaleAndKeepCacheOnFailedRefresh` | Nach zwei Stunden Inaktivität werden Werte als `STALE`/„Letzter Wert“ gekennzeichnet; ein fehlgeschlagener Refresh lässt den Cache unverändert, kein `0`. | WorkManager-Verzögerung durch Android-Energiesparfunktionen nicht auf Gerät messbar. |
| Keine Live-Daten nach Sleep / beim Verbindungsaufbau | `dashboardConnectingMessageIsLocalizedAndAnimated` sowie `DashboardScreen` | Im oberen Bereich erscheint bei fehlenden Live-Daten (z. B. nach Sleep/Neustart oder Fehler ohne Daten) „Verbinde …“ (EN: „Connecting …“) mit kleiner Fortschrittsanimation. Sobald Werte vorliegen, bleibt die bestehende Dashboard-Darstellung erhalten. | Sichtbare Darstellung/Animation nur statisch geprüft; kein Emulator/Gerät. |

## Bestehende ergänzende Tests

- `VrmLiveMeasurementsTranslatorTest`: fehlende/`false`/`null`/leere Werte, echter Nullwert, Fallback-Codes, ungültige Werte, doppelte Codes, Zeitstempel-Fallback.
- `MeasurementRepositoryTest`: 401/403/429/5xx, Offline, Netzwerkunterbrechung, Cache-Erhalt, Wiederverbindung, paralleles Single-Flight.
- `VrmStatsTranslatorTest`: fehlende Reihen, unbekannte Codes, Instanzgruppen.
- `WidgetMetricsCalculatorTest`: letzter vollständiger Bucket, „Letzter Wert“, 45-Minuten-Alterung, echte Null, Lücken, DST.
- `WidgetDataRepositoryTest`: Venus-/Live-Feed-Fehler, Cache-Erhalt, fehlendes Token.
- `ManifestAndBackupRulesTest`, `SecurityAuditTest`: unveränderte Sicherheits-/Berechtigungsgrundlage.

## Abnahme

- **Keine kritischen Abstürze:** Alle automatisierten Fälle liefern saubere Fehler- oder Verfügbarkeitszustände ohne Exception.
- **Keine falschen Messwerte oder erfundenen Nullwerte:** Fehlende Werte bleiben durchgehend `UNAVAILABLE`/`null`; echte `0.0`-Werte bleiben gültig.
- **Fehlende Daten korrekt behandelt:** App-Kacheln, Dashboard-Energieblock und Widgets kennzeichnen fehlende bzw. veraltete Werte gemäß den Regeln; `unknownCodes` werden erfasst.
- **Einschränkungen dokumentiert:** Kein Live-Test mit echten abweichenden Anlagen, kein realer Geräte-/Emulator-Test, kein WorkManager-/Doze-Lauf, kein Prozessneustart auf Gerät; Token und echte Anlage wurden nicht verwendet.

## Abschlusslauf

`./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`: **305 Tests in 35 Suiten, 0 Fehler, 0 übersprungen; Lint 0 Errors, 16 bekannte Warnungen** (Versionshinweise zu AGP/Compose/Activity/Glance/WorkManager sowie `MissingApplicationIcon`).

## Offene manuelle Prüfungen auf einem Gerät

1. Anlage ohne Batterie/Verbrauchszähler/Netz (z. B. Inselanlage) anbinden und Anzeige „–“/„Nicht verfügbar“ statt `0` prüfen.
2. Mehrere MPPT-/Wechselrichter-Quellen live beobachten und mit dem VRM-Portal plausibilisieren.
3. Fehlerfälle mit Flugmodus, ungültigem/widerrufenem Token und Rate-Limit testen.
4. App nach längerer Inaktivität/Neustart öffnen: zunächst „Verbinde …“ mit Animation, danach Live-Werte bzw. korrekt gekennzeichnete veraltete Werte prüfen.
5. Widgets nach langer Inaktivität und mit fehlenden Daten prüfen (Status „Veraltet“/„Nicht verfügbar“, kein `0`).
