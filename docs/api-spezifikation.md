# Vlowstate – API-Spezifikation (Etappe 1)

**Stand:** 16. Dezember 2026
**Status:** Abgeschlossen – offizielle Dokumentation und Live-Verifikation mit persönlichem VRM-Access-Token durchgeführt. Der Token selbst und alle personenbezogenen/anlagenbezogenen Rohdaten sind nicht Teil dieses Repositories; alle Beispiele sind anonymisiert bzw. synthetisch.

## Quellen

Offizielle Grundlage ist die aktuelle offizielle Victron-VRM-API-Dokumentation:

- Dokumentation: <https://vrm-api-docs.victronenergy.com/>
- OpenAPI-Beschreibung: <https://vrm-api-docs.victronenergy.com/docs/docs/openapi.yaml> (OpenAPI 3.1.0, Titel „VRM API“, Version „2“)
- Eingebundene Command-Beschreibungen und Komponenten unter `https://vrm-api-docs.victronenergy.com/docs/…`
- Abgerufen und geprüft am 16. Dezember 2026.

Zusätzlich wurden am 16. Dezember 2026 schonende GET-Aufrufe gegen `https://vrmapi.victronenergy.com/v2` mit einem persönlichen Access Token durchgeführt (siehe Abschnitt 10). Nichtoffizielle Quellen dienten nur als Hinweis auf Prüfpunkte und werden nicht als bestätigte API-Felder übernommen.

## 0. Verbindliche Sicherheits- und Nur-Lese-Regeln

Diese Regeln gelten ausnahmslos – bei jeder Recherche, Entwicklung, jedem Test, in der App, in Widgets, in der CI und in jeder sonstigen Situation:

- **Die Victron-Installation wird niemals verändert.** Es dürfen keinerlei Einstellungen, Werte, Geräte, Ladeprofile, Betriebsmodi, Alarme oder sonstige Zustände der Anlage geändert werden.
- **Ausschließlich lesende GET-Endpunkte** verwenden. Kein POST, PUT, PATCH oder DELETE – auch nicht „nur zum Testen“ oder in deaktiviertem Code. Insbesondere nicht verwendet: `/installations/{idSite}/settings`, Token-Erstellungs- oder -Widerrufsendpunkte, Daten-Download, Steuerungs- oder Aktionsendpunkte.
- **Keine neuen Endpunkte ohne Prüfung:** Jeder zusätzliche Endpunkt muss vor Nutzung in der offiziellen Dokumentation eindeutig als lesend bestätigt und in dieser Spezifikation dokumentiert werden. Im Zweifel wird der Aufruf nicht ausgeführt.
- **Live-Tests** gegen die echte Anlage sind ausschließlich lesende GET-Abfragen mit schonender Frequenz und ausschließlich mit einem gültigen persönlichen Access Token des Auftraggebers.
- **Token niemals veröffentlichen:** Der Token wird nicht in das Repository, in Logs, Fehlermeldungen, Crash-Ausgaben, Screenshots, Test-Fixtures, Commits, Releases, CI-Artefakte, Issues oder den Chat geschrieben. Die Tokendatei liegt außerhalb des Git-Repositories.
- **Automatisierte Tests** dürfen ausschließlich simulierte Antworten (Fixtures) oder read-only GET-Mocks verwenden; Live-Tests dürfen keine mutierenden Aufrufe enthalten. In Tests und im Client dürfen keine Methoden für schreibende HTTP-Verben implementiert werden.
- **App und Widgets** implementieren ausschließlich Monitoring-Lesefunktionen (GET). Es gibt keine Steuerungsfunktionen und keine Schaltflächen, die Änderungen an der Anlage auslösen könnten.
- **Fehlende Werte:** Gemäß Auftraggeber-Entscheidung werden nicht verfügbare Werte als „nicht verfügbar“ dargestellt bzw. grau markiert – niemals als `0` und niemals durch erfundene Ersatzwerte.
- **In-App-Token-Anleitung:** In der Token-Etappe (Etappe 5) wird in der App eine verständliche Anleitung eingebaut, wie der persönliche Access Token in der Victron-Weboberfläche erstellt wird (`Preferences → Integrations → Access tokens`). Der Token wird dort nur einmal angezeigt und muss sofort sicher kopiert werden; Vlowstate fordert niemals das VRM-Passwort an.

## 1. Grundlagen

- **API-Basisadresse:** `https://vrmapi.victronenergy.com/v2`
- **Transport:** ausschließlich HTTPS; REST mit JSON-Antworten.
- **Vlowstate v1.0:** ausschließlich lesende GET-Aufrufe. Keine mutierenden Endpunkte, keine Steuerungsfunktionen, kein eigener Server.
- Die offizielle Dokumentation weist darauf hin, dass Victron für Drittanwendungen grundsätzlich keinen allgemeinen Endkunden- oder Entwicklersupport zusagt. API-Fehler müssen sauber behandelt und dürfen nicht durch erfundene Ersatzwerte kaschiert werden.

## 2. Authentifizierung

### 2.1 Verfahren

Persönliche VRM Access Tokens werden im HTTP-Header übergeben:

```http
x-authorization: Token <ACCESS_TOKEN>
```

- Kein Bearer-Token verwenden. Laut offizieller Dokumentation ist das Bearer-Verfahren seit dem 1. Juni 2026 deprecated.
- Der Nutzer erstellt den Token selbst im VRM-Portal unter `Preferences → Integrations → Access tokens`.
- Der Token wird beim Erstellen angezeigt. Die offizielle Beschreibung des Token-Erstellungsendpunkts hält ausdrücklich fest, dass der Token danach nicht erneut abgerufen werden kann. Vlowstate muss diesen Hinweis in der Einrichtung erklären.
- Vlowstate fordert und speichert weder das VRM-Passwort noch führt es eine Passwortanmeldung durch.
- Ein kompromittierter Token kann im VRM-Portal widerrufen werden.

### 2.2 Token-Validierung

- Dokumentierter Endpunkt: `GET /users/me`.
- HTTP 200 mit `success: true` und Benutzerobjekt: Token gültig.
- HTTP 401: Token ungültig, abgelaufen oder nicht berechtigt.

Live am 16. Dezember 2026 verifiziert:

| Aufruf | HTTP-Status | Antwort (gekürzt) |
|---|---|---|
| Ohne Token bzw. ohne gültige Anmeldung | 401 | `{"success":false,"errors":"Login required","error_code":"invalid_credentials"}` |
| Mit erfundenem Token (`invalid-test-token-vlowstate`) | 401 | `{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}` |
| Mit gültigem persönlichem Token | 200 | `success: true`, `user` mit `id`, `name`, `email`, `country`, `accessLevel`, `idAccessToken` |

Beide 401-Fälle sind unterscheidbar (`invalid_credentials` ohne/ungültige Anmeldung, `invalid_token` bei formal übergebenem, aber ungültigem Token). Die App zeigt in beiden Fällen eine verständliche Meldung zur Token-Prüfung an.

### 2.3 Umgang mit dem Token

- Niemals veröffentlichen: nicht in Logs, Fehlermeldungen, Crash-Ausgaben, Test-Fixtures, Screenshots, Repository-Dateien, Commits, Releases, CI-Artefakte, Issues oder den Chat schreiben.
- Authentifizierungsheader in sämtlichen Ausgaben maskieren.
- Nur kurzzeitig im Arbeitsspeicher halten; dauerhafte Speicherung erst ab Etappe 5 verschlüsselt über Android Keystore (AES-GCM).
- Der für die Recherche verwendete Token lag außerhalb des Git-Repositories und wurde weder committet noch veröffentlicht.
- In der App wird ab Etappe 5 eine Anleitung zur Token-Erstellung in der Victron-Weboberfläche (`Preferences → Integrations → Access tokens`) angezeigt.
- Bei Verlust oder Kompromittierung kann der Token im VRM-Portal widerrufen werden.

## 3. Rate Limits und Fehlerbehandlung

Laut offizieller Dokumentation:

- Die meisten Endpunkte haben ein rollierendes Limit von maximal 200 Requests; etwa alle 0,33 Sekunden fällt ein Request aus dem Fenster (durchschnittlich etwa 3 Requests pro Sekunde).
- Abweichende Limits einzelner Endpunkte sind möglich.
- Bei HTTP 429 kann der Header `Retry-After` die Wartezeit in Sekunden angeben.
- Fehlerantworten folgen dem Schema `generalError`:

```json
{
  "success": false,
  "errors": "Fehlertext oder Objekt mit Fehlermeldungen",
  "error_code": "string oder null"
}
```

Live beobachtete Fehler (anonymisiert, ohne Zugangsdaten):

```json
{"success":false,"errors":"Login required","error_code":"invalid_credentials"}
```

```json
{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}
```

```json
{"success":false,"errors":"You don't have sufficient rights to perform this action.","error_code":"forbidden"}
```

- HTTP 403 (`forbidden`) wurde live für eine fremde Anlage (`GET /installations/1/stats`) und einen fremden Benutzer (`GET /users/1/installations`) verifiziert.
- **Nicht live provoziert:** HTTP 429 und `Retry-After`, um das Rate Limit der Referenzinstallation nicht zu strapazieren. Die Angaben stammen ausschließlich aus der offiziellen Dokumentation; die App muss 429 und `Retry-After` dennoch implementieren.
- Keine endlosen Wiederholungen; begrenzte Wiederholungen mit Backoff; bei 429 `Retry-After` beachten.
- Bei 401/403 eine verständliche Meldung anzeigen; Netzwerkfehler und Timeouts sauber darstellen.
- Abfragen bündeln bzw. wiederverwenden; keine parallelen doppelten Abfragen für dieselben Widget-Daten.

## 4. Geprüfte GET-Endpunkte

Alle Angaben stammen aus der offiziellen OpenAPI-Beschreibung; die Spalte „Live-Status“ dokumentiert die am 16. Dezember 2026 mit gültigem Token durchgeführten Prüfungen.

| Zweck | Methode und Pfad | Parameter | Zentrale Antwortfelder | Live-Status |
|---|---|---|---|---|
| Benutzeridentität und Token-Prüfung | `GET /users/me` | nur Header | `success`, `user.id`, `user.name`, `user.email`, `user.country`, `user.accessLevel`, `user.idAccessToken` | **200 verifiziert**; 401 ohne/mit ungültigem Token verifiziert |
| Anlagenliste | `GET /users/{idUser}/installations` | Pfad: `idUser` (string); Query optional: `extended` (integer, `1` = alle optionalen Felder), `idSite` (integer) | `success`, `records[]` mit u. a. `idSite`, `name`, `timezone`, `hasMains`, `hasGenerator`, `device_icon`; mit `extended=1` zusätzlich u. a. `last_timestamp`, `current_time`, `timezone_offset`, `is_on_grid`, `minimum_soc`, `current_alarms`, `extended[]` | **200 verifiziert** (1 zugängliche Anlage); 403 für fremden Benutzer verifiziert |
| Geräte einer Anlage | `GET /installations/{idSite}/system-overview` | Pfad: `idSite` | `success`, `records.devices[]` mit u. a. `name`, `customName`, `productCode`, `productName`, `firmwareVersion`, `lastConnection`, `instance`, `idDeviceType` | **200 verifiziert** (5 Geräte) |
| Zeitreihen / Messwerte | `GET /installations/{idSite}/stats` | Pfad: `idSite`; Query: `start`, `end` (integer), `type` (enum), `interval` (enum), `attributeCodes[]` (string, wiederholbar), `show_instance` (boolean) | `success`, `records` (Statistik je Attributcode oder je Instanz gruppiert), `totals` | **200 verifiziert** für `venus`, `live_feed`, `custom` mit `interval=15mins` und `hours`; 403 für fremde Anlage verifiziert |
| Attributkatalog | `GET /data-attributes` | nur Header | JSON-Objekt mit `idDataAttribute` als Schlüssel; Werte: `code`, `dataType`, `description`, `formatWithUnit` | **200 verifiziert** (1196 Einträge) |
| Diagnose-/Logdaten | `GET /installations/{idSite}/diagnostics` | Pfad: `idSite`; Query optional: `count` (Standard 100), `page` (Standard 1) | `success`, `records` (Logfelder u. a. `timestamp`, `Device`, `instance`, `idDataAttribute`, `description`, `formatWithUnit`, `code`, `formattedValue`, `rawValue`), `num_records` | **200 verifiziert** (338 Datensätze bei `count=100` über zwei Seiten; `count=1` geprüft) |

Nicht für Vlowstate v1.0 vorgesehen:

- `GET /installations/{idSite}/diagnostics`: liefert u. a. IP-Adressen, Geräte-Seriennummern, Standortkoordinaten und Systemeinstellungen. Wird nicht regelmäßig abgefragt, nicht gespeichert und nicht geloggt. Nur zur Entwicklungsrecherche verwendet.
- `GET /installations/{idSite}/overallstats`: aggregierte Jahressummen usw.; für die geplanten Anzeigen nicht erforderlich.
- `GET /installations/{idSite}/data-download`: in der offiziellen Spezifikation als `deprecated` markiert; nicht verwenden.
- `POST /installations/{idSite}/settings` und alle weiteren POST/PUT/DELETE-Endpunkte: mutierend, nicht verwenden.
- Token-Erstellung per `POST /users/{idUser}/accesstokens`: nicht Teil der App; der Nutzer erzeugt den Token im VRM-Portal.

## 5. Detailbeschreibung der verwendeten Endpunkte

### 5.1 `GET /users/me`

Zweck: Token validieren und `idUser` für die Anlagenabfrage ermitteln.

Antwort 200 (dokumentierte und live beobachtete Felder):

- `success`: boolean
- `user`: Objekt
  - `id`: integer
  - `name`: string
  - `email`: string
  - `country`: string
  - `accessLevel`: integer (live: `1`)
  - `idAccessToken`: integer (in der Live-Antwort vorhanden; für Vlowstate nicht relevant und nicht zu speichern)

Für Vlowstate genügt die Verarbeitung von `success` und `user.id`; Name/E-Mail/Land/Zugangs-Token-ID werden nicht gespeichert und nicht geloggt.

Anonymisiertes Beispiel (synthetische Werte):

```json
{
  "success": true,
  "user": {
    "id": 123456,
    "name": "Beispiel",
    "email": "beispiel@example.invalid",
    "country": "XX",
    "accessLevel": 1,
    "idAccessToken": 999999
  }
}
```

### 5.2 `GET /users/{idUser}/installations`

Zweck: alle für den Token zugänglichen Anlagen abrufen.

- `idUser` ist die aus `/users/me` ermittelte Benutzer-ID.
- Mit `extended=1` liefert die API zusätzliche Felder. Die Spezifikation kennzeichnet diese Felder als nur bei `extended` vorhanden.
- Die Antwort enthält `success` und `records` (Array; leer, wenn keine Anlage zugänglich ist).
- Zugriffsfehler: 403 mit `success`, `errors`, `error_code` (live verifiziert).

Dokumentierte Felder je Anlage (Basis):

`idSite` (integer), `accessLevel` (integer), `owner` (boolean), `is_admin` (boolean), `name` (string), `identifier` (string), `idUser` (integer), `pvMax` (integer), `timezone` (string), `phonenumber` (string|null), `notes` (string|null), `geofence` (string|null), `geofenceEnabled` (boolean), `realtimeUpdates` (boolean), `restrictNodeRed` (boolean), `hasMains` (integer, 1 = Netz vorhanden, sonst 0), `hasGenerator` (integer, 1 = Generator vorhanden, sonst 0), `noDataAlarmTimeout` (integer|null), `alarmMonitoring` (integer), `invalidVRMAuthTokenUsedInLogRequest` (integer), `syscreated` (integer, UNIX-Timestamp in Sekunden), `shared` (boolean), `device_icon` (string).

Dokumentierte Zusatzfelder bei `extended=1`:

`alarm` (boolean), `last_timestamp` (integer, UNIX-Timestamp in Sekunden der zuletzt empfangenen Daten), `current_time` (string, lokale Zeit der Anlage im 24h-Format `hh:mm`), `timezone_offset` (integer, Sekunden, um die die Anlage der UTC voraus ist), `demo_mode` (boolean), `mqtt_webhost` (string), `mqtt_host` (string), `high_workload` (boolean), `is_on_grid` (boolean), `minimum_soc` (integer, Prozent), `current_alarms` (Array von Strings), `num_alarms` (integer), `avatar_url` (string|null), `tags` (Array), `images` (Array), `view_permissions` (Objekt), `extended` (Array).

Live zusätzlich beobachtete Felder, die in der OpenAPI-Beschreibung nicht aufgeführt sind (nur zur Kenntnis dokumentiert, von Vlowstate nicht verwendet): `GUIv`, `currency`, `favorite`, `guiHash`, `inverterChargerControl`, `isPaygo`, `isSystem`, `last_location_timestamp`, `new_tags`, `nodered_running`, `paygoCurrency`, `paygoTotalAmount`, `premium_features`, `prices_unavailable`, `remoteConsoleChoice`.

Einträge in `extended[]` sind laut Spezifikation entweder ein Datenattribut oder eine Anlagenzusammenfassung. Live wurden in einer Antwort 32 Einträge je Anlage geliefert (Kontrolle: 1 zugängliche Anlage). Dokumentierte Felder eines Datenattributs:

`idDataAttribute` (integer), `code` (string), `description` (string), `formatWithUnit` (string), `dataType` (enum: `string`, `float`, `enum`), `textValue` (string), `instance` (string), `timestamp` (string, UNIX-Timestamp in Sekunden), `dbusServiceType` (string), `dbusPath` (string), `rawValue` (string), `formattedValue` (string), `dataAttributeEnumValues[]` mit `nameEnum`, `valueEnum`.

Anlagenzusammenfassung: `code`, `description`, `rawValue` (number|null), `formattedValue`, `textValue` (string|null), `formatWithUnit`, `idDataAttribute` (integer|null), `dataAttributes[]`.

Live bestätigte Einträge der Referenzanlage (Werte synthetisiert/anonymisiert):

| `extended`-Typ | `code` | `description` | `formatWithUnit` | Beispiel `rawValue`/`formattedValue` | Anmerkung |
|---|---|---|---|---|---|
| Datenattribut | `bs` | `Battery SOC` | `%.1F %%` | `57` / `57.0 %` | `idDataAttribute` 144, `instance` 0, `timestamp` in Sekunden |
| Datenattribut | `bv` | `Voltage` | `%.2F V` | `50.1` / `50.10 V` | Batteriespannung |
| Datenattribut | `bst` | `Battery state` | `%s` | `1` / `charging` | Enum mit `dataAttributeEnumValues` |
| Zusammenfassung | `consumption` | `Consumption` | `%.0F W` | `730.2001` / `730 W` | `idDataAttribute` fehlt/null, `instance` fehlt |
| Zusammenfassung | `solar_yield` | `Solar_yield` | `%.0F W` | `2139.2` / `2139 W` | Leistung |
| Zusammenfassung | `from_to_grid` | `From_to_grid` | `%.0F W` | `11.16` / `11 W` | vorzeichenbehaftet |
| Zusammenfassung | `ac_out` | `Ac_out` | `%.0F W` | `2139.2` / `2139 W` | Leistung |
| Zusammenfassung | `generator` | `Generator` | leer | `null` / `""` | Kein Wert vorhanden |
| Zusammenfassung | `ac_in` | `Ac_in` | leer | `null` / `""` | Kein Wert vorhanden |
| Zusammenfassung | `soc_status` | `SOC Status` | fehlt | `50` / `Aufladen` | Textzustand |

Wichtig für die App:

- `extended=1` liefert die aktuellen Anlagenwerte einschließlich Zeitstempel in **Sekunden**; `last_timestamp` ist der letzte Datenzeitpunkt der Anlage.
- Fehlende Werte erscheinen als `null`, leerer String oder fehlender Eintrag und werden nicht als `0` interpretiert.
- Feldnamen, die in der offiziellen OpenAPI-Beschreibung fehlen, werden nicht verwendet.

Anonymisiertes Beispiel (gekürzt, synthetische Werte):

```json
{
  "success": true,
  "records": [
    {
      "idSite": 1,
      "name": "Beispielanlage",
      "timezone": "Europe/Berlin",
      "timezone_offset": 3600,
      "current_time": "12:00",
      "last_timestamp": 1700000000,
      "hasMains": 1,
      "hasGenerator": 0,
      "device_icon": "solar",
      "accessLevel": 3,
      "owner": true,
      "is_admin": false,
      "extended": [
        {"idDataAttribute": 144, "code": "bs", "dataType": "float", "description": "Battery SOC",
         "formatWithUnit": "%.1F %%", "rawValue": "55", "formattedValue": "55.0 %",
         "instance": "0", "timestamp": "1700000000"},
        {"idDataAttribute": null, "code": "consumption", "description": "Consumption",
         "formatWithUnit": "%.0F W", "rawValue": 800.0, "formattedValue": "800 W",
         "timestamp": 1700000000},
        {"idDataAttribute": null, "code": "solar_yield", "description": "Solar_yield",
         "formatWithUnit": "%.0F W", "rawValue": 1500.0, "formattedValue": "1500 W",
         "timestamp": 1700000000},
        {"idDataAttribute": null, "code": "from_to_grid", "description": "From_to_grid",
         "formatWithUnit": "%.0F W", "rawValue": -40.0, "formattedValue": "-40 W",
         "timestamp": 1700000000}
      ]
    }
  ]
}
```

### 5.3 `GET /installations/{idSite}/system-overview`

Zweck: verbundene Geräte und deren Metadaten abrufen (z. B. für dynamische Erkennung oder Plausibilisierung; keine feste Geräteannahme im Code).

Antwort 200: `success`, `records.devices[]`.

Live wurden 5 Geräte geliefert, u. a. die Klassen `device-gateway` (GX-Gerät), `device-ve-bus` (Wechselrichter/Ladegerät), `device-battery-monitor`, `device-pv-inverter` und `device-grid-meter`. Enthalten waren u. a. `name`, `customName`, `productCode`, `productName`, `firmwareVersion`, `lastConnection` (Sekunden-Timestamp), `instance` und `idDeviceType`; die Instanznummern des Grid Meters und der PV-Anlage wurden auch in den `stats`-Instanzgruppen wiedergefunden.

Dokumentierte Gerätefelder (Auswahl der für Vlowstate relevanten):

- `name`, `customName` (string|null), `productCode`, `productName`
- `idSite` (integer), `firmwareVersion` (string)
- `lastConnection` (string oder `false`, wenn kein Zeitstempel verfügbar)
- `class`, `connection`, `instance` (integer), `idDeviceType` (integer)
- `settings[]` (Array von Objekten mit u. a. `description`, `idDataAttribute`, `idDeviceType`, `idSite`, `loggedTimestamp`, `loggedValue`, `timestamp`, `value`)
- Gateway-/Venus-/VE.Bus-spezifische Felder (u. a. `networkName`, `loggingInterval`, `identifier`, `lastPowerUpOrRestart`, `machineSerialNumber`, `remoteOnLan`, `autoUpdate`, `productId`, `vmc`, `vid`)

Hinweis: `identifier` und `machineSerialNumber` sind Gerätekennungen; sie werden von Vlowstate nicht gespeichert oder angezeigt. Antwort 403: nicht berechtigt für diese Anlage.

Anonymisiertes Beispiel (gekürzt, synthetische Werte):

```json
{
  "success": true,
  "records": {
    "devices": [
      {"name": "Gateway", "customName": null, "productCode": "C013", "productName": "Beispiel-GX",
       "firmwareVersion": "v3.50", "class": "device-gateway", "instance": null,
       "idDeviceType": null, "lastConnection": 1700000000},
      {"name": "Grid meter", "customName": "", "productCode": "b033", "productName": "Beispiel-Meter",
       "firmwareVersion": "B1.30.0", "class": "device-grid-meter", "instance": 40,
       "idDeviceType": 13, "lastConnection": 1700000000}
    ]
  }
}
```

### 5.4 `GET /installations/{idSite}/stats`

Zweck: Zeitreihen für die Anzeigen und Widgets. Dieser Endpunkt ist die zentrale Datenquelle.

Query-Parameter laut offizieller Spezifikation und live geprüft:

- `start` (integer, UNIX-Timestamp in **Sekunden**; Standard: ein Tag zuvor)
- `end` (integer, UNIX-Timestamp in **Sekunden**; Standard: jetzt)
- `type` (string; Standard `live_feed`):
  - `venus`: vollständige Energie-/Leistungsreihen des VRM-Dashboards
  - `dc_inputs`
  - `live_feed` (Standard): Übersichtsreihen
  - `consumption`
  - `solar_yield`
  - `kwh`
  - `generator`
  - `generator-runtime`
  - `custom`: mindestens ein `attributeCodes[]` erforderlich
  - `forecast`
- `interval` (string; Standard `hours`): `15mins`, `hours`, `2hours`, `days`, `weeks`, `months`, `years`
- `attributeCodes[]` (string, wiederholbar): Attributcodes für `type=custom` bzw. zur Filterung
- `show_instance` (boolean): Attribute nach Instanz gruppiert

Live geprüft wurden ausschließlich `type=venus`, `type=live_feed` und `type=custom` (mit `attributeCodes[]` und `show_instance=true`), `interval=15mins` und `hours`. Die übrigen `type`-Werte sind nicht live geprüft und für Vlowstate v1.0 nicht erforderlich.

Dokumentierte maximale Zeiträume je Intervall:

| Intervall | Maximaler Zeitraum pro Anfrage laut Dokumentation | Live-Hinweis |
|---|---|---|
| `15mins` | 31 Tage | Ein Aufruf über 32 Tage wurde live mit HTTP 200 beantwortet; die dokumentierte Grenze wird dennoch eingehalten (max. 31 Tage pro Anfrage) |
| `hours` | 31 Tage | 31 Tage = 744 Stundenpunkte live verifiziert; 24 Stunden Standardabfrage = 24 Punkte |
| `days` | 180 Tage | nicht geprüft |
| `weeks` | 140 Tage | nicht geprüft |
| `months` | 24 Monate | nicht geprüft |
| `years` | 5 Jahre | nicht geprüft |

Antwortschema (dokumentiert und live bestätigt):

- `success`: boolean
- `records`: entweder `statsList` (Objekt) oder bei Instanzgruppierung ein Array von `statsListWithInstance`:
  - `statsList`: Objekt, dessen Schlüssel Attributcodes sind. Wert je Schlüssel: Array von Datenpunkten oder `false` („Statistic without data within the given timeframe“).
  - Datenpunkt: Array `[timestamp, mean]` bzw. `[timestamp, mean, min, max]`; die Spezifikation beschreibt: „An array containing first the timestamp, then the mean value. If available, the minimum and then the maximum will be added to the end of this array.“
  - `statsListWithInstance`: `{ "stats": statsList, "instance": integer }`
- `totals`: `totalsList` (Schlüssel = Attributcode, Wert = Zahl oder `false`) bzw. analog instanzgruppiert.

**Live verifizierte Details:**

- **Zeitstempel-Einheit:** Millisekunden (13-stellige UNIX-Zeitstempel, z. B. `1700000100000`), im Gegensatz zu den Sekunden-Zeitstempeln in `installations?extended=1` und `system-overview`.
- **Zeitfenster-Ausrichtung:** Der Zeitstempel eines Datenpunkts kennzeichnet den **Beginn** des 15-Minuten-Fensters. Bei auf Vielfache von 900 Sekunden ausgerichteten `start`/`end`-Werten lagen alle Zeitstempel exakt auf Viertelstunden (`timestamp % 900000 == 0`) und die Schrittweite betrug 900000 ms. Bei nicht ausgerichteten Zeitfenstern sind die Fenster relativ zum Anfragezeitpunkt verschoben. **Empfehlung:** `start` und `end` ganzzahlig auf 15-Minuten-Grenzen ausrichten (Vielfache von 900 s), dann enthalten 24 Stunden 96 vollständige Buckets vom Start bis `end − 15 min`.
- **Datenpunkte:** Für `bs`, `bv`, `consumption`, `ac_loads` wurden live 4 Elemente `[ts, mean, min, max]` geliefert; für `solar_yield`, `pv_inverter`, `ac_out`, `hub_inverter`, `grid_meter`, `from_to_grid`, `consumption_input`, `consumption_output` und alle `live_feed`-Reihen nur 2 Elemente `[ts, mean]`. Min/Max sind also nicht für jedes Attribut vorhanden.
- **`false`-Werte:** `Pdc`, `ac_in`, `ac_genset`, `ac_meter`, `dc`, `evp`, `heat_pump`, `tsT`, `Pdc`, `iOI1`, `total_genset` lieferten live `false` (keine Daten im Zeitraum bzw. nicht vorhanden). Die App behandelt `false` als „nicht verfügbar“.
- **Fehlende Punkte:** Innerhalb von 48 Stunden (192 Buckets) lieferten `bs`, `consumption`, `grid_meter`, `from_to_grid` je 192 Punkte; `solar_yield`/`pv_inverter` 189 Punkte (3 fehlende Buckets). Die `live_feed`-Energiereihen enthielten nur Buckets mit Daten: `total_solar_yield` 63, `grid_history_from` 157, `grid_history_to` 17 von 192. Fehlende Einträge sind von echten Nullwerten nicht sicher unterscheidbar und werden nicht eigenmächtig mit `0` aufgefüllt.
- **Gesamtwerte `totals`:** Live entsprach `totals[code]` exakt der arithmetischen Summe der `mean`-Werte aller gelieferten Buckets (Verhältnis 1,000). Bei Leistungsreihen (W) ist `totals` daher die Summe von Leistungswerten ohne Zeitgewichtung und nicht als Energieanzeige geeignet. Vlowstate verwendet `totals` nicht für die Widgets.
- **`live_feed`-Energiereihen:** `total_consumption`, `total_solar_yield`, `grid_history_from`, `grid_history_to` sind Energiemengen je 15-Minuten-Bucket in **kWh** (Summe entspricht `totals`; `total_consumption` ist konsistent mit `consumption` × 0,25 h / 1000). Die Auflösung von `grid_history_from`/`grid_history_to` beträgt 0,01 kWh. Die OpenAPI-Beschreibung nennt für diese Reihen keine Einheiten; die Einheit wurde aus Live-Daten und Plausibilisierung gegen `formatWithUnit` (`%.0F W` bei den entsprechenden Leistungswerten) bestimmt.
- **Leistungsreihen in `venus`:** `consumption` (entsprach live `ac_loads`), `solar_yield` (entsprach `pv_inverter` und `hub_inverter`), `ac_out`, `from_to_grid`, `grid_meter`, `consumption_input`, `consumption_output` sind in **W**; `bs` in **%**. Bestätigt über `formatWithUnit` der Extended-Einträge und die Größenordnung.
- **`custom` mit `attributeCodes[]` und `show_instance=true`:** Lieferte bei der Referenzanlage ein Array mit Instanzgruppen:
  - `instance: 0` mit `bs`, `from_to_grid`, `total_consumption`
  - `instance: 40` mit `grid_meter` (Grid-Meter-Gerät)
  - Bei `type=live_feed` wurden im selben Zeitfenster 193 Punkte inklusive eines zusätzlichen, offenbar noch laufenden Buckets am Zeitfensterende geliefert; bei `type=venus` 192 vollständige Buckets. Die App wertet nur vollständige Buckets aus und kennzeichnet Aktualität separat über `last_timestamp`.
- **Standardwerte:** `GET /installations/{idSite}/stats` ohne Parameter lieferte `live_feed` mit `interval=hours` und 24 Stundenpunkten; der letzte Punkt begann eine Stunde vor Abfragezeitpunkt.

Anonymisiertes Beispiel `type=venus`, `interval=15mins` (synthetische Werte, gekürzt):

```json
{
  "success": true,
  "records": {
    "bs": [[1700000100000, 55.2, 54, 56], [1700001000000, 55.4, 54, 56]],
    "consumption": [[1700000100000, 780.4, 650.2, 920.1], [1700001000000, 810.0, 700.0, 950.0]],
    "solar_yield": [[1700000100000, 1450.0], [1700001000000, 1380.0]],
    "grid_meter": [[1700000100000, 35.2], [1700001000000, -20.4]],
    "from_to_grid": [[1700000100000, 34.8], [1700001000000, -20.1]],
    "Pdc": false
  },
  "totals": {
    "bs": 110.6,
    "consumption": 1590.4,
    "solar_yield": 2830.0,
    "grid_meter": 14.8,
    "from_to_grid": 14.7,
    "Pdc": false
  }
}
```

Anonymisiertes Beispiel `type=live_feed`, `interval=15mins` (synthetische Werte, gekürzt):

```json
{
  "success": true,
  "records": {
    "bs": [[1700000100000, 55.2, 54, 56]],
    "total_consumption": [[1700000100000, 0.195]],
    "total_solar_yield": [[1700000100000, 0.362]],
    "grid_history_from": [[1700000100000, 0.01]],
    "grid_history_to": false
  },
  "totals": {
    "bs": 55.2,
    "total_consumption": 0.195,
    "total_solar_yield": 0.362,
    "grid_history_from": 0.01,
    "grid_history_to": 0
  }
}
```

Anonymisiertes Beispiel `type=custom`, `show_instance=true` (synthetische Werte, gekürzt):

```json
{
  "success": true,
  "records": [
    {
      "instance": 0,
      "stats": {
        "bs": [[1700000100000, 55.2, 54, 56]],
        "from_to_grid": [[1700000100000, 34.8]],
        "total_consumption": [[1700000100000, 0.195]]
      }
    },
    {
      "instance": 40,
      "stats": {
        "grid_meter": [[1700000100000, 35.2]]
      }
    }
  ],
  "totals": [
    {"instance": 0, "totals": {"bs": 55.2, "from_to_grid": 34.8, "total_consumption": 0.195}},
    {"instance": 40, "totals": {"grid_meter": 35.2}}
  ]
}
```

### 5.5 `GET /installations/{idSite}/diagnostics`

Zweck: Datenattribut-Codes, Beschreibungen und Einheiten auffinden/plausibilisieren; **kein periodisches Polling und nicht Teil der App-Laufzeit**.

Parameter: `count` (Standard 100), `page` (Standard 1).

Dokumentierte Antwortfelder:

- `success`: boolean
- `records` mit u. a.: `idSite` (integer), `timestamp` (integer), `Device` (string), `instance` (integer), `idDataAttribute` (integer), `description` (string), `formatWithUnit` (string), `dbusServiceType` (string|null), `dbusPath` (string|null), `code` (string), `bitmask` (integer), `formattedValue` (string), `rawValue` (string|integer), `id` (integer), optional `dataAttributeEnumValues[]`
- `num_records`: integer

Live verifiziert: `count=100` und `page=1` lieferten Antworten; `num_records` war 338. Da die Antworten sensible Systemdaten (u. a. IP-Adressen, Geräte-Seriennummern, Standortkoordinaten) enthalten, werden sie weder gespeichert noch geloggt noch in die App übernommen.

### 5.6 `GET /data-attributes`

Zweck: Katalog aller Datenattribute mit `idDataAttribute` als String-Schlüssel; je Eintrag:

- `code` (string)
- `dataType` (string)
- `description` (string)
- `formatWithUnit` (string)

Live verifiziert: 1196 Einträge. Relevante bestätigte Beispiele:

| `idDataAttribute` | `code` | `description` | `formatWithUnit` | `dataType` |
|---|---|---|---|---|
| 144 | `bs` | `Battery SOC` | `%.1F %%` | `float` |
| 51 | `SOC` | `State of charge` | `%.1F %%` | `float` |
| 39 | `VSOC` | `VE.Bus state of charge` | `%.0F %%` | `float` |
| 442 | `PVP` | `PV power` | `%d W` | `float` |
| 107 | `ScW` | `Battery watts` | `%.0F W` | `float` |
| 113 | `Pdc` | `PV - DC-coupled` | `%.0F W` | `float` |

Wichtig: Die in `stats` verwendeten Dashboard-/Summary-Codes `solar_yield`, `consumption`, `grid_meter`, `from_to_grid`, `total_consumption`, `total_solar_yield`, `grid_history_from`, `grid_history_to`, `ac_loads` sind **nicht** im Katalog `/data-attributes` enthalten. Ihre Einheiten wurden über `installations?extended=1` (`formatWithUnit`) und die Live-Zeitreihen bestimmt. Der Katalog dient zur Auflösung von Einheiten und Beschreibungen für echte Datenattribute (z. B. `bs`).

## 6. Zuordnung der benötigten Messwerte

Alle Werte wurden am 16. Dezember 2026 mit einer Referenzanlage live geprüft (1 zugängliche Anlage, `hasMains=1`, `hasGenerator=0`, Zeitzone `Europe/Berlin`, AC-gekoppelter PV-Wechselrichter, Grid Meter vorhanden). Die App darf keine Anlagen-ID, Geräteklasse oder Attributverfügbarkeit fest verdrahten, sondern muss `false`/fehlende Werte sauber behandeln.

| Anzeigewert | Datenquelle | Feld/Kennung (live bestätigt) | Einheit | Zeitbezug | Status |
|---|---|---|---|---|---|
| Batterie-Ladezustand (SoC) | `GET /installations/{idSite}/stats` mit `type=venus` (oder `live_feed`), `interval=15mins` | `bs` (`idDataAttribute` 144, `Battery SOC`, `%.1F %%`) | % | 15-Minuten-Mittel `[ts, mean, min, max]`; `ts` = Fensterbeginn in ms; alternativ aktueller Wert aus `extended`-Eintrag `bs` mit Sekunden-Timestamp | **Live bestätigt**; 15-Minuten-Mittel vorhanden |
| PV-Leistung | `GET /installations/{idSite}/stats` mit `type=venus`, `interval=15mins` | `solar_yield` (entsprach live `pv_inverter`/`hub_inverter` und `ac_out`); `Pdc` war `false`, weil kein DC-gekoppelter PV vorhanden war | W | 15-Minuten-Mittel `[ts, mean]`; `ts` = Fensterbeginn in ms; aktueller Wert aus `extended`-Eintrag `solar_yield` (W) mit Sekunden-Timestamp | **Live bestätigt**; Leistung als 15-Minuten-Mittel verfügbar |
| Verbrauch | `GET /installations/{idSite}/stats` mit `type=venus`, `interval=15mins` | `consumption` (entsprach live `ac_loads`); `consumption_input`/`consumption_output` sind weitere AC-seitige Größen | W | 15-Minuten-Mittel `[ts, mean, min, max]`; aktueller Wert aus `extended`-Eintrag `consumption` (W) mit Sekunden-Timestamp | **Live bestätigt**; 15-Minuten-Mittel vorhanden |
| Netzbezug (Import, nicht Netto-Netzfluss) | 15-min: `GET /installations/{idSite}/stats` mit `type=live_feed`, `interval=15mins` | `grid_history_from` (Energie **aus dem Netz** je Bucket), `grid_history_to` (Energie **ins Netz** je Bucket); vorzeichenbehaftete Nettofluss-Leistung: `type=venus` Codes `grid_meter` und `from_to_grid` (positiv = Bezug, negativ = Einspeisung; live über Nacht-/Mittagswerte verifiziert) | `grid_history_from`/`to`: kWh je 15-min-Bucket (0,01-kWh-Auflösung); `grid_meter`/`from_to_grid`: W (vorzeichenbehaftet) | 15-Minuten-Buckets mit ms-Zeitstempel; durchschnittliche Bezugsleistung = `grid_history_from` / 0,25 h (W); aktueller Wert: `extended`-Eintrag `from_to_grid` (W, vorzeichenbehaftet) | **Bedingt machbar** (siehe Abschnitt 7): Import ist über `grid_history_from` getrennt vom Nettofluss erfassbar, aber nur mit 0,01-kWh-Quantisierung und nicht als Min/Max; `grid_meter`/`from_to_grid` sind Nettofluss und dürfen nicht als reiner Bezug bezeichnet werden |
| Geräte-/Anlagenkontext | `GET /installations/{idSite}/system-overview`, `GET /users/{idUser}/installations?extended=1` | dokumentierte Felder siehe oben | – | `last_timestamp` (s), `lastConnection` (s), `timestamp` (s) | **Live bestätigt** |

Unterscheidung der Netz-/Energiegrößen (wichtig für „echter Netzbezug“):

- `grid_meter` und `from_to_grid` (in `venus`, W) sind **vorzeichenbehaftete Netto-Netzleistung**: positiv = Bezug aus dem Netz, negativ = Einspeisung ins Netz. Live lagen nachts (keine PV-Erzeugung) hohe positive Werte und mittags bei PV-Überschuss negative Werte vor; `totals` ist auch hier nur die Summe der Mittelwerte.
- `grid_history_from` (in `live_feed`, kWh je Bucket) ist die **vom Netz bezogene Energie**; `grid_history_to` die **ins Netz eingespeiste Energie**. Beide sind getrennte Register und daher nicht identisch mit dem positiven/negativen Teil des Nettoflusses. Live betrug die mittlere absolute Abweichung zu `max(grid_meter, 0) × 0,25 h / 1000` rund 0,005 kWh (maximal 0,033 kWh); die Werte sind auf 0,01 kWh quantisiert und erscheinen nur bei ausreichender Energiemenge. Fehlende Einträge können sowohl „kein Bezug/Einspeisung“ als auch „unter der Auflösungsgrenze“ bedeuten und sind von fehlenden Daten nicht sicher unterscheidbar.
- `consumption_input`, `consumption_output`, `ac_loads`, `ac_out`, `ac_in` sind AC-seitige bzw. Anlagen-Größen und **kein** Netzbezug. `consumption_input` und `from_to_grid` dürfen nicht verwechselt werden. `ac_in` war live `false`.

Grundsätze:

- `0` ist ein gültiger Messwert; fehlende Werte (`false`, `null`, fehlender Schlüssel, fehlender Bucket) werden niemals zu `0`.
- Nicht vorhandene Werte werden gemäß Auftraggeber-Entscheidung „nicht verfügbar“/grau dargestellt.
- Es werden keine API-Felder oder Attributcodes erfunden; alle in der Implementierung verwendeten Codes sind in dieser Spezifikation live bestätigt.

## 7. 15-Minuten-Durchschnittswerte

### 7.1 Dokumentierte und live bestätigte Grundlage

- Der Stats-Endpunkt unterstützt `interval=15mins` mit dokumentiert maximal 31 Tagen pro Anfrage (live wurden bei 32 Tagen noch Daten geliefert; die App hält die dokumentierten 31 Tage ein).
- Ein Datenpunkt ist `[timestamp, mean]` bzw. `[timestamp, mean, min, max]`; der zweite Wert ist ein von VRM gelieferter Mittelwert je 15-Minuten-Fenster.
- `timestamp` ist die UNIX-Zeit in **Millisekunden** und kennzeichnet den Beginn des 15-Minuten-Fensters. Bei auf 15-Minuten-Grenzen ausgerichteten `start`/`end`-Werten (Vielfache von 900 s) liegen die Buckets exakt auf Viertelstunden; ein 24-Stunden-Fenster liefert 96 vollständige Buckets.
- Fehlende Daten werden durch `false`, fehlende Schlüssel oder ausgelassene Buckets signalisiert.

### 7.2 Klassifikation

**Gesamtbewertung: bedingt machbar.**

Begründung: 15-Minuten-Mittelwerte werden von VRM direkt geliefert und sind für die zentralen Anzeigen live bestätigt. Einschränkungen bestehen bei der reinen Netzbezugsgröße (nur quantisierte Energie-Register bzw. vorzeichenbehafteter Nettofluss) und bei fehlender Datenpunkten (Lücken, `false`) sowie der Tatsache, dass einige Details (Zeitstempel-Einheit, Bucket-Ausrichtung, Einheiten der Summary-Codes) nicht in der offiziellen Spezifikation stehen, sondern live verifiziert wurden.

Differenzierung je Wert:

- **Batterie-SoC (`bs`):** machbar. 15-Minuten-Mittel inklusive Min/Max live bestätigt (192 von 192 Buckets über 48 Stunden). Der Mittelwert ist als „15-Minuten-Durchschnitt“ zu kennzeichnen; alternativ kann der letzte Wert aus `extended` als „Letzter Wert“ angezeigt werden (Entscheidung des Auftraggebers: vorzugsweise Mittelwert).
- **PV-Leistung (`solar_yield`):** machbar. 15-Minuten-Mittel in W live bestätigt (189 von 192 Buckets; 3 fehlende Buckets werden nicht aufgefüllt). `Pdc` war bei der Referenzanlage `false` (kein DC-gekoppelter PV); bei anderen Anlagen kann die Verfügbarkeit abweichen und muss über `false`/fehlende Schlüssel erkannt werden.
- **Verbrauch (`consumption`):** machbar. 15-Minuten-Mittel inklusive Min/Max in W live bestätigt (192 von 192 Buckets).
- **Netzbezug (Import):** bedingt machbar. Echter Bezug ist über `grid_history_from` (kWh je 15-Minuten-Bucket) als durchschnittliche Bezugsleistung `Wert / 0,25 h` ableitbar; Auflösung 0,01 kWh (entspricht 40 W über 15 Minuten). Fehlende Buckets sind nicht sicher von 0 unterscheidbar, `min/max` fehlen, und die Energie-Reihe ist nur in `type=live_feed` verfügbar. Der vorzeichenbehaftete Nettofluss `grid_meter`/`from_to_grid` (W, Mittel ohne Min/Max) unterscheidet nicht zwischen gleichzeitigem Bezug und Einspeisung innerhalb eines Fensters und wird daher nicht als reiner Netzbezug bezeichnet.
- **Keine eigenen Berechnungen aus unregelmäßigen Rohwerten:** keine zeitgewichtete Interpolation oder Ergänzung fehlender Intervalle als Messwert; fehlende Intervalle werden nicht mit `0` aufgefüllt.

### 7.3 Zeitbezug und Zeitzone

- Die Anlage liefert mit `extended=1` `timezone` (String, live `Europe/Berlin`), `timezone_offset` (Sekunden vor UTC, live `3600` im Winter) und `last_timestamp` (Sekunden).
- Für Zeitfenster wird – gemäß Auftraggeber-Entscheidung – die Anlagen-Zeitzone verwendet, wenn sie über die API verfügbar ist, sonst die lokale Gerätezeitzone.
- Zeitstempel der `/stats`-Punkte sind absolute UNIX-Millisekunden (UTC-basiert) und werden erst zur Anzeige und Fensterberechnung in die Zielzeitzone umgerechnet; Sommer-/Winterzeit (DST) ist zu berücksichtigen. Die Fensterausrichtung erfolgt in UTC auf Vielfache von 900 s; dadurch bleiben 15-Minuten-Fenster auch über DST-Wechsel konsistent (lokale Uhrzeit verschiebt sich um eine Stunde).
- Der angezeigte Durchschnitt bezieht sich immer auf ein nachvollziehbares Zeitfenster; Zeitfenster und Datenalter werden sichtbar gemacht.
- **Einheiten-Hinweis:** Zeitstempel in `stats` = Millisekunden; Zeitstempel in `installations?extended=1`, `system-overview` und in `extended[].timestamp` = Sekunden. Beim Parsen strikt trennen.

### 7.4 Live geprüfte Punkte

1. `stats`-Aufrufe für `type=venus`, `type=live_feed` und `type=custom` mit `interval=15mins` funktionierten über 48 Stunden (Datenreihen siehe Abschnitt 5.4).
2. Zeitstempel-Einheit (Millisekunden) und Ausrichtung auf Viertelstunden bei ausgerichteten Zeitfenstern wurden bestätigt; Fensterbeginn ist der Zeitstempel.
3. Attributcodes und Einheiten für SoC, PV-Leistung, Verbrauch, Netzbezug/Netzeinspeisung wurden live bestimmt (Abschnitt 6).
4. Vorzeichenkonvention der Netzflusswerte wurde live über Tages-/Nachtvergleich verifiziert (positiv = Bezug, negativ = Einspeisung); getrennte Energie-Register `grid_history_from`/`grid_history_to` wurden identifiziert.
5. Verhalten bei fehlenden Daten (`false`, fehlende Schlüssel/Buckets) wurde beobachtet; über DST-Wechsel konnte in der Kürze der Testdauer nicht live gemessen werden (nur konzeptionell über UTC-Fenster berücksichtigt).
6. `Retry-After`/429 wurde nicht live provoziert (nur Dokumentation); Antwortzeiten lagen bei ca. 0,2–10 s (Stats 15min/31 Tage 5–10 s, Live-Feed-Kurzfenster ca. 0,5 s).
7. Anlagenzugriff mit realem Token: 1 Anlage zugänglich, 403 für fremde Anlage und fremden Benutzer; 401 mit ungültigem Token. Mehrfachanlagen mit >1 zugänglicher Anlage konnten nicht live getestet werden.
8. Anonymisierte Beispielantworten sind in Abschnitt 5 dokumentiert.

## 8. Mehrfachanlagen und Token-Berechtigungen

- Die Anlagenliste wird dynamisch über `GET /users/me` → `idUser` und `GET /users/{idUser}/installations?extended=1` ermittelt. Es wird keine Anlagen-ID im Code hinterlegt.
- Der getestete Token hatte `accessLevel: 1` und Zugriff auf genau eine Anlage (`records`-Länge 1). Die Anlage hatte `hasMains=1`, `hasGenerator=0`.
- Zugriff auf eine fremde Anlage (`GET /installations/1/stats`) und einen fremden Benutzer (`GET /users/1/installations`) wurde mit HTTP 403 `forbidden` abgelehnt.
- Ein live-Test mit mehreren zugänglichen Anlagen war mit dem vorliegenden Token nicht möglich. Die App muss die Liste generisch auswerten und Anlagenwechsel/leere Liste/Teilzugriffe (403 je Anlage) vorsehen.
- Tokens sind persönliche Zugangsdaten; der Token wird niemals ausgegeben oder gespeichert (außer verschlüsselt ab Etappe 5) und kann im VRM-Portal widerrufen werden.

## 9. Offene Fragen und Einschränkungen

- **Referenzumfang:** Live geprüft wurde nur eine Anlage (netzgekoppelt, AC-gekoppelter PV-Wechselrichter, Grid Meter, Batterie). Off-Grid-/Inselanlagen, DC-gekoppelter PV (`Pdc`), Generatorbetrieb, Wärmepumpe/EV-Lader und Mehrfachanlagen sind nicht live verifiziert. Die App muss `false`/fehlende Codes generisch behandeln.
- **Dokumentationslücke:** Die offizielle OpenAPI-Beschreibung nennt weder die Einheit der `stats`-Zeitstempel noch die Einheiten/Bedeutung der Summary-Codes (`solar_yield`, `consumption`, `grid_meter`, `from_to_grid`, `total_consumption`, `grid_history_from`, `grid_history_to`) und keine festen Attributcodes. Alle diese Angaben wurden am 16. Dezember 2026 live an der Referenzanlage bestimmt und können sich bei API-/Firmware-Änderungen ändern. Vor Umsetzung der Etappen 4+ sollten sie erneut geprüft werden.
- **Fehlende vs. Nullwerte:** Bei `live_feed`-Energiereihen (`grid_history_from`, `grid_history_to`, `total_solar_yield`) ist ein fehlender Bucket nicht sicher von 0 unterscheidbar; die App darf fehlende Buckets nicht als `0` anzeigen. Wie mit „kein Bezug“ umgegangen wird, ist in der Widget-Umsetzung festzulegen und zu kennzeichnen.
- **Auflösungsgrenze Netzbezug:** `grid_history_from`/`grid_history_to` sind auf 0,01 kWh quantisiert; ein 15-Minuten-Mittel unter ca. 40 W ist dadurch nicht auflösbar. Für „echter Netzbezug“ im 15-Minuten-Mittel ist das die Genauigkeitsgrenze.
- **429/Retry-After:** nicht live provoziert; Verhalten nur laut Dokumentation bekannt. Die App muss 429 mit `Retry-After` und begrenztem Backoff behandeln.
- **Dokumentierte 31-Tage-Grenze:** Ein 32-Tage-Aufruf mit `interval=15mins` wurde live mit HTTP 200 beantwortet (Grenze offenbar nicht erzwungen). Die App bleibt vorsorglich bei maximal 31 Tagen pro Anfrage.
- **`custom`-Buckets:** Bei `custom`/`live_feed` kann ein zusätzlicher, noch laufender Bucket am Zeitfensterende erscheinen. Die App wertet nur vollständige Buckets aus und nutzt `last_timestamp` zur Aktualitätsanzeige.
- **`diagnostics`:** liefert sensible Systemdaten; nicht für die App-Laufzeit vorgesehen.
- **DST:** nicht live über einen Zeitwechsel getestet; Zeitfenster werden in UTC berechnet und zur Anzeige in die Anlagenzeitzone umgerechnet.

## 10. Durchgeführte Live-Prüfungen (16. Dezember 2026)

Alle Aufrufe waren lesende GET-Aufrufe, sequenziell und mit Pausen zwischen den Anfragen (Rate-Limit-schonend). Der Token wurde nur aus einer Datei außerhalb des Repositories gelesen und weder ausgegeben noch gespeichert.

| Prüfung | Ergebnis |
|---|---|
| `GET /users/me` ohne Token | 401 `invalid_credentials` |
| `GET /users/me` mit erfundenem Token | 401 `invalid_token` |
| `GET /users/me` mit gültigem Token | 200; `user.id` vorhanden, `accessLevel=1` |
| `GET /users/{idUser}/installations?extended=1` | 200; 1 Anlage; Zeitzone `Europe/Berlin`, `timezone_offset=3600`, `hasMains=1`, `hasGenerator=0`; 32 `extended`-Einträge |
| `GET /data-attributes` | 200; 1196 Attribute, u. a. `bs` (144), `SOC` (51), `VSOC` (39), `PVP` (442), `ScW` (107), `Pdc` (113) |
| `GET /installations/{idSite}/system-overview` | 200; 5 Geräte (Gateway, VE.Bus, Battery Monitor, PV Inverter, Grid Meter) |
| `GET /installations/{idSite}/diagnostics?count=100` und `count=1` | 200; 338 Datensätze insgesamt; Struktur bestätigt; wegen sensibler Inhalte nicht gespeichert |
| `GET /installations/{idSite}/stats` `type=venus`, `interval=15mins`, 48 h (ausgerichtet) | 200; 192 Buckets, Schrittweite 900 s, Zeitstempel in ms, Viertelstunden-Ausrichtung; `bs` mit min/max, `solar_yield` 189 Punkte, `grid_meter`/`from_to_grid` 192 Punkte; `Pdc` etc. `false` |
| `GET /installations/{idSite}/stats` `type=live_feed`, `interval=15mins`, 48 h | 200; `total_consumption` 193, `total_solar_yield` 63, `grid_history_from` 157, `grid_history_to` 17 Punkte; Energiewerte in kWh je Bucket, Summe = `totals` |
| `GET /installations/{idSite}/stats` `type=custom` mit `attributeCodes[]` und `show_instance=true` | 200; Instanzgruppen `instance: 0` und `instance: 40` (`grid_meter`) |
| `GET /installations/{idSite}/stats` `interval=hours`, 31 Tage | 200; 744 Punkte |
| `GET /installations/{idSite}/stats` `interval=15mins`, 32 Tage | 200 (Dokumentation nennt 31 Tage; Abweichung dokumentiert) |
| `GET /installations/{idSite}/stats` ohne Parameter | 200; Standard `live_feed`/`hours`, 24 Punkte |
| `GET /installations/1/stats` mit gültigem Token | 403 `forbidden` |
| `GET /users/1/installations` mit gültigem Token | 403 `forbidden` |

Nicht ausgeführt: 429/`Retry-After`-Provokation, nicht dokumentierte `type`-Werte (`dc_inputs`, `consumption`, `solar_yield`, `kwh`, `generator`, `generator-runtime`, `forecast`), weitere Intervalle (`2hours`, `days`, `weeks`, `months`, `years`), DST-Wechsel-Test, Mehrfachanlagen-Test.

## 11. Quellenverzeichnis

- VRM API Dokumentation: <https://vrm-api-docs.victronenergy.com/>
- VRM OpenAPI: <https://vrm-api-docs.victronenergy.com/docs/docs/openapi.yaml>
- VRM API Basis-URL: <https://vrmapi.victronenergy.com/v2>
- F-Droid Inclusion Policy: <https://f-droid.org/docs/Inclusion_Policy/>
- F-Droid Reproducible Builds: <https://f-droid.org/docs/Reproducible_Builds/>
- Android Keystore: <https://developer.android.com/privacy-and-security/keystore>
