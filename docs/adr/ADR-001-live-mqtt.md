# ADR-001: Live-Messwerte über Victron Cloud MQTT

**Status:** Angenommen (Neue Etappe C, 16. Dezember 2026); Umsetzung des isolierten Clients in Neuer Etappe D, der Repository-Integration in Neuer Etappe E, der UI-/Vordergrund-Anbindung in Neuer Etappe F, von Lifecycle/Netzwerkwechsel/Fehlerfällen in Neuer Etappe G, der Regression bestehender REST-/Widget-Grundlagen in Neuer Etappe H, der ausdrücklich freigegebenen read-only GX-Keepalive-Nachbesserung (16. Dezember 2026) und der Sicherheits-, Ressourcen- und Gesamtprüfung in Neuer Etappe I (17. Dezember 2026)

**Gültig für:** Etappen D–I der Anweisung „Live-MQTT“

**Entscheidungsträger:** Auftraggeber / Entwicklung

## 1. Kontext

Die geöffnete App soll Messwerte ereignisgesteuert über den Victron-Cloud-MQTT-Broker aktualisieren. Die Widgets behalten ihren 15-Minuten-Rhythmus über REST `/stats` und WorkManager. Die bestehende REST-Architektur (Etappen 1–10) bleibt erhalten und wird nicht ersetzt.

In **Neue Etappe B** wurde die Verbindung außerhalb der App nachgewiesen (Zugangsdaten nie in Repository, Logs oder Berichten):

- Broker dynamisch aus `GET /users/{idUser}/installations?extended=1`: `mqtt_host = mqtt50.victronenergy.com`, Port `8883`.
- TLS 1.3, Hostname- und Zertifikatsprüfung aktiv. Die Kette wird von System-CAs abgelehnt und von der offiziellen `venus-ca.crt` aus `victronenergy/dbus-flashmq` verifiziert.
- Authentifizierung mit VRM-E-Mail als Username und `Token <ACCESS_TOKEN>` als Passwort: `CONNACK rc=0`; Abo nur auf `N/<portal-id>/...` (ohne globale Wildcards, ohne `W/`-Topics).
- Keine retained Messages (0 Nachrichten nach Abo, bis Keep-alive ausgelöst wurde).
- `R/<portal-id>/keepalive` wurde mit dem **Owner-/Vollzugriffstoken** akzeptiert; `full_publish_completed`-Echo (Venus OS ≥ 3.50) funktionierte. Ein `Monitor Only`-Test war mit dem vorhandenen Token nicht möglich. Ursprünglich wurde deshalb kein GX-`R/keepalive` in der App implementiert. Da `dbus-flashmq` ohne Keepalive keine laufenden Wertänderungen veröffentlicht, hat der Auftraggeber am 16. Dezember 2026 einen eng begrenzten, strikt lesenden Keepalive-Request ausdrücklich freigegeben (siehe Abschnitte 4.5 und 13); der Initial-Snapshot kommt weiterhin über REST.
- Live-Änderungen trafen im Sekundenbereich ein (Netzleistung ca. 1 s, Verbrauch ca. 1–3 s); MQTT-Payloads enthalten keinen Messzeitstempel.

## 2. Entscheidung

### 2.1 Wiederverwendete bestehende Bausteine

| Bereich | Bestehendes Element | Verwendung |
|---|---|---|
| Token | `data.token.TokenRepository` | Einzige Tokenquelle. Liefert den Token im Arbeitsspeicher an die MQTT-Sitzung; keine zweite Tokenverwaltung, keine Persistierung des MQTT-Passworts. |
| Anlagenwahl | `InstallationSelectionStorage`, `InstallationCoordinator` | Gewählte `idSite` und Anzeigename; kein MQTT-Zustand in der Auswahl gespeichert. |
| REST-API | `VrmApiClient` | Weiterhin ausschließlich lesende GETs für Benutzer, Anlagen inkl. `extended=1`, aktuellen Snapshot und `/stats`. `VrmUser` wird um das nur im Speicher gehaltene Feld `email` ergänzt; `VrmInstallation` um `identifier` und `mqttHost` (`@SerialName("mqtt_host")`). Diese Werte werden weder geloggt noch im Cache/SharedPreferences gespeichert. `mqtt_webhost` bleibt zunächst ungenutzt. |
| REST-Übersetzung | `VrmLiveMeasurementsTranslator` | Übersetzt weiterhin `extended[]` für den Initial-Snapshot und den kontrollierten Fallback. |
| Datenhaltung | `MeasurementRepository` | Bleibt die gemeinsame Datenquelle und der einzige Weg in den UI-State. Erhält eine klar begrenzte Eingabemethode für normalisierte Live-Updates (z. B. `applyLiveUpdates(siteId, updates)`) mit Anlagenprüfung und Merge-Regeln; REST-Refresh und Single-Flight bleiben erhalten. |
| Cache | `MeasurementCacheCodec`, `MeasurementCacheStorage` | Wird in Etappe E auf Version 3 erweitert (Quelle und Empfangszeit); keine Zugangsdaten. Version-2-Daten werden beim Lesen sicher auf `VRM_REST_LIVE` migriert oder bei Inkonsistenz verworfen; niemals als MQTT-Wert gekennzeichnet. |
| Domain-Modell | `Measurement`/`MeasurementSeries`, `MeasurementKind`, `DataStatus`, `Timestamp` | `MeasurementKind` trennt weiterhin `CURRENT` (MQTT/REST-Live) von `AVERAGE_15_MIN` (Widgets). Geplante minimale Erweiterung: `MeasurementSource` (`VRM_REST_LIVE`, `VRM_MQTT`, `VRM_STATS`) sowie `receivedAt: Timestamp?` getrennt vom bestehenden `timestamp` (Messzeitpunkt). Bei MQTT ohne Gerätezeit bleibt `timestamp = null`, `receivedAt` ist die lokale Empfangszeit. |
| App-Verdrahtung | `VlowstateApplication` | Hält weiterhin die gemeinsamen Instanzen. Die neue MQTT-Sitzung wird als eine app-weite Instanz ergänzt, nicht in Composables erzeugt. |
| Widgets | `VrmStatsTranslator`, `/stats`-Pfad | Unverändert den Widgets vorbehalten. MQTT schreibt nur `CURRENT`-Werte, niemals 15-Minuten-Mittelwerte; Widgets bleiben unabhängig von der MQTT-Verbindung. |

### 2.2 Neue, getrennte Schichten (Paket `data.live`)

1. **`VrmMqttTransport`** – dünner Adapter um die MQTT-Bibliothek. Kapselt TLS-Verbindung, Authentifizierung, CONNECT/SUBSCRIBE/DISCONNECT und eingehende Roh-Nachrichten. Öffentliche API nur typisiert und eng begrenzt (`connect(...)`, `subscribeToInstallation(portalId, topicFilters)`, `requestKeepAlive(portalId, suppressRepublish)`, `disconnect()`; keine generische Methode `publish(topic, payload)`). Kein `W/`-Support und keine beliebigen `R/`-Topics; der freigegebene Keepalive sendet ausschließlich `R/<portal-id>/keepalive`. In Etappe D wurde die Operation noch nicht implementiert; sie folgte nach ausdrücklicher Freigabe in der Nachbesserung nach Etappe H (Abschnitt 13).
2. **`VrmNotificationTopicParser`** – parst und validiert `N/<portal-id>/<service-type>/<device-instance>/<D-Bus-path>` gegen die aktuell gewählte Portal-ID und die erlaubten Topic-Muster. Ignoriert fremde Portal-IDs, unbekannte Pfade, `W/`- und `R/`-Topics und malformed Topics. Akzeptiert nur `N/`-Notifications der aktiven Anlage.
3. **`VrmNotificationTranslator`** – reine Normalisierung von Topic + JSON-Payload + lokaler Empfangszeit in `LiveMeasurementUpdate(dataPoint, value, unit, status, topic, receivedAt)`:
   - JSON-Objekt mit `value`; Zahl (auch `0.0`) gültig;
   - `null`, fehlendes `value`, leerer Payload, nichtnumerische Werte und kaputtes JSON werden nie zu `0`;
   - `null`/leerer Payload bedeutet „Quelle nicht verfügbar“; malformed/unerwartete Payloads überschreiben keinen gültigen Wert;
   - Topic-Pfade und Instanznummern werden nicht aus der Referenzanlage fest verdrahtet; `+` ist nur innerhalb der installationsbezogenen Filter erlaubt.
4. **`LiveMqttSession` / `ForegroundLiveCoordinator`** – Lifecycle- und Verbindungszustandesmaschine (siehe Abschnitt 4), Reconnect mit begrenztem Backoff und Jitter, Tokenwechsel, Anlagenwechsel und REST-Resync. Gibt Verbindungsstatus als eigenen Flow aus; Messwerte werden über den normalisierten Eingang an `MeasurementRepository` weitergegeben.
5. **`VrmMqttConfig`** – Konstanten (Port 8883, Protokoll-Keepalive 30 s, Connect-Timeout, Backoff-Parameter). Kein fester Broker-Hostname im Code.
6. **TLS-Vertrauensanker** – die offizielle `venus-ca.crt` wird in Etappe D als Ressource (z. B. `app/src/main/res/raw/venus_ca.crt`) mit Provenienz- und Lizenzangabe eingebunden und über `TrustManagerFactory`/`SSLContext` für den Broker-Socket verwendet. Herkunft: `victronenergy/dbus-flashmq`, Master-Commit `88d485fe45a0573940a0d7ab84fa2827a467bb9d` (14. Dezember 2026), Repo-Lizenz MIT, Datei-SHA-256 `cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710`, Zertifikat gültig 2014-09-17 bis 2114-08-24 (CCGX Certificate Authority, Victron Energy B.V.).

### 2.3 MQTT-Bibliothek

**Gewählt:** Eclipse Paho Java Client, Maven `org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5`.

| Kriterium | Feststellung |
|---|---|
| Lizenz | Dual **EPL-2.0 / EDL-1.0** (EDL-1.0 entspricht BSD-3-Clause); kompatibel mit GPL-3.0-or-later und F-Droid. |
| Abhängigkeiten / Größe | Keine transitiven Laufzeitabhängigkeiten; Jar ca. 242 KB (Maven Central). |
| Wartung | Projekt nicht archiviert; letzte Veröffentlichung 1.2.5 (Juli 2020), letzter Push 2024, viele offene Tickets. Stabil und verbreitet, aber geringe Release-Frequenz. Mitigation: Kapselung in `VrmMqttTransport`; ein späterer Wechsel bleibt auf ein Paket begrenzt. |
| Android-Kompatibilität | Java-Client läuft auf JVM und Android; `minSdk 26` deckt die HTTPS-Endpunkt-Identifikation (`setEndpointIdentificationAlgorithm("HTTPS")`) ab. Kein Android-Service, keine Play-Services, kein Foreground-Service. |
| TLS | `MqttConnectOptions.setSocketFactory(...)` für eigenen, streng geprüften `SSLSocketFactory`; `setHttpsHostnameVerificationEnabled(true)` ist Standard und wird nicht deaktiviert; kein Trust-all, kein permissiver `HostnameVerifier`. |
| Protokoll | MQTT 3.1.1 (Protokolllevel 4), wie im PoC verifiziert; QoS 0; Clean Session; automatischer Paho-Reconnect deaktiviert (eigene begrenzte Backoff-Logik). |
| Client-ID | Eindeutig pro App-Instanz/Sitzung, z. B. `vlowstate-<siteId>-<kurze Zufallskennung>`; genau eine aktive Verbindung pro Vordergrundsitzung. |

**Verworfene Alternativen:**

- **HiveMQ MQTT Client 1.4.2** (Apache-2.0, aktiv gepflegt): bringt Netty, RxJava2, Reactive Streams, Dagger, JCTools u. a. mit; für wenige Abos und niedrige Nachrichtenrate unnötig groß und komplex (Android-Packaging-Zusatzregeln nötig).
- **Paho Android Service**: ältere Service-/Broadcast-Architektur, nicht benötigt und ungeeignet für die Vordergrundbeschränkung.
- **Eigene MQTT-Implementierung auf OkHttp**: OkHttp ist ein HTTP-Client und implementiert kein MQTT; eine Eigenimplementierung wäre fehleranfällig und unnötig.
- **WebSocket-MQTT (`mqtt_webhost`)**: zunächst nicht implementiert; nur erneut prüfen, falls TLS-TCP auf 8883 sich in relevanten Mobilfunknetzen als nicht nutzbar erweist.

Die Abhängigkeit wird erst in **Etappe D** in `gradle/libs.versions.toml` und `app/build.gradle.kts` aufgenommen; Etappe C ändert ausschließlich die Dokumentation.

## 3. Topic- und Datenpunktzuordnung

Abonnements werden ausschließlich nach erfolgreichem CONNECT für die aktive Portal-ID gesetzt. Kein `#`, kein `N/#`, keine installationsübergreifenden Filter. `+` wird nur innerhalb der Installation für dynamische Geräteinstanzen verwendet.

| Datenpunkt | Erlaubter Filter (Portal-ID gebunden) | Beobachtetes Topic (Etappe B) | Einheit / Bedeutung |
|---|---|---|---|
| Batterie-SoC | `N/<portal-id>/system/0/Dc/Battery/Soc` | `N/<portal-id>/system/0/Dc/Battery/Soc` → `{"value":71.0}` | %; passt zu REST `bs` |
| Batterieleistung | `N/<portal-id>/system/0/Dc/Battery/Power` | `system/0/Dc/Battery/Power` (nicht in Etappe B beobachtet; offizieller Venus-/dbus-Pfad, am 17. Dezember 2026 durch den Auftraggeber angefordert) | W, vorzeichenbehaftet: positiv = Laden, negativ = Entladen; `DataPoint.BATTERY_POWER`, nur MQTT-Live (kein REST-Code bestätigt) |
| PV-Leistung | `N/<portal-id>/pvinverter/+/Ac/Power`, `N/<portal-id>/system/0/Dc/Pv/Power` | `pvinverter/20/Ac/Power` → `{"value":0.0}` (Instanz 20 dynamisch); `system/0/Dc/Pv/Power` → `{"value":null}` | W; AC-gekoppelter PV-Wechselrichter bzw. DC-Aggregat; keine feste Instanznummer |
| Verbrauch | `N/<portal-id>/system/0/Ac/Consumption/+/Power` | `Consumption/L1/Power` `{"value":210.19}`, L2/L3 analog | W je Phase; kein Gesamt-Topic beobachtet. Seit der Nachbesserung wird der Gesamtwert aus den bekannten Phasen addiert, solange alle gültig sind; bei fehlender/nicht verfügbarer Phase bleibt der REST-Wert stehen (Abschnitt 14) |
| Netzleistung (signed) | `N/<portal-id>/grid/+/Ac/Power`; Fallback `N/<portal-id>/system/0/Ac/Grid/+/Power` | `grid/40/Ac/Power` → `{"value":18.52}`; `system/0/Ac/Grid/L1..L3/Power` | W, vorzeichenbehaftet: positiv = Bezug, negativ = Einspeisung; entspricht `DataPoint.GRID_NET_POWER`, **nicht** reinem Netzbezug |

Regeln:

- Alle Beobachtungen stammen aus Etappe B; es werden keine nicht beobachteten Topic-Namen erfunden. Ausnahme ist der am 17. Dezember 2026 vom Auftraggeber ausdrücklich zur Anzeige der Batterielade-/entladeleistung angeforderte offizielle Venus-/dbus-Pfad `system/0/Dc/Battery/Power` (Abschnitt 16). Für andere Anlagenkonfigurationen bleiben der REST-Snapshot und die generische Fehlerbehandlung aktiv.
- Topic-Muster mit dynamischen Instanzen werden gegen die erlaubten Muster geprüft; unbekannte Topics werden ignoriert und nicht an die UI weitergereicht.
- Payloads mit `{"value": null}`, leerem Payload, fehlendem `value`, nichtnumerischem Typ oder kaputtem JSON werden sicher behandelt und nie als `0` dargestellt. Ein explizites `null`/Geräteverschwinden markiert die betroffene Quelle als nicht verfügbar; ein ungültiger Payload überschreibt keinen gültigen Stand.
- Mehrere Quellen für denselben Datenpunkt werden nicht ungeprüft aufsummiert. Prioritäts-/Aggregationsregeln werden in Etappe E festgelegt und getestet (insbesondere Verbrauchsphasen und mehrere PV-/Meter-Geräte).
- Notification-Payloads enthalten keinen Messzeitstempel: Im Modell bleibt `timestamp = null`, `receivedAt` ist die lokale Empfangszeit. REST-Werte behalten ihren VRM-Zeitstempel.

## 4. Datenfluss, Lifecycle, Reconnect und REST-Fallback

### 4.1 Datenfluss

```text
VlowstateApplication
  ├─ TokenRepository ───────────────┐ (Token nur im Speicher)
  ├─ InstallationCoordinator ───────┤ idSite / Name
  ├─ VrmApiClient (nur GET) ────────┼─> REST-Snapshot / extended=1 / Fallback
  ├─ MeasurementCache ──────────────┘
  │
  ├─ ForegroundLiveCoordinator
  │    ├─ TokenRepository + VrmInstallation (mqtt_host, identifier, email transient)
  │    ├─ VrmMqttTransport (TLS 8883, Paho)  ──> eingehende N/<portal-id>/...
  │    ├─ VrmNotificationTopicParser         ──> nur aktive Portal-ID, erlaubte Muster
  │    └─ VrmNotificationTranslator          ──> normalisierte LiveMeasurementUpdate
  │
  └─ MeasurementRepository (einzige gemeinsame Datenquelle)
       ├─ Merge: REST-Snapshot + MQTT-Updates (Quelle, receivedAt, timestamp, kind)
       ├─ StateFlow<MeasurementRepositoryState> ──> UI (Etappe F)
       └─ MeasurementCache (Version 3, keine Zugangsdaten)

Widgets (später, Etappe 11/12): WorkManager -> /stats (AVERAGE_15_MIN) -> eigener Pfad
keine Abhängigkeit von MQTT; kein MQTT im Hintergrund
```

### 4.2 Initialisierung und Merge

1. Beim Öffnen der Live-Ansicht wird zuerst der vorhandene Cache-Stand angezeigt.
2. `MeasurementRepository` lädt den aktuellen REST-Snapshot (`/users/me` bei Bedarf, `/users/{idUser}/installations?extended=1`). Daraus stammen Initialwerte, `mqtt_host`, `identifier` und (nur im Speicher) die E-Mail für den MQTT-Username.
3. `ForegroundLiveCoordinator` startet die einzelne MQTT-Verbindung nur bei Vordergrund, gewählter Anlage und gültigem Token. Nach erfolgreichem CONNACK werden die erlaubten installationsbezogenen Filter abonniert. Anschließend aktiviert ein typisierter Read-Request auf `R/<portal-id>/keepalive` (initial leer, danach alle 30 s mit `suppress-republish`) den GX-„alive“-Zustand, damit laufende `N/`-Wertänderungen veröffentlicht werden.
4. Nach jedem (Wieder-)Verbindungsaufbau wird genau ein REST-Snapshot angestoßen (nicht periodisch), damit keine retained Messages vorausgesetzt werden. Der REST-Snapshot wird nicht parallel in mehrfachen Schleifen ausgeführt (Single-Flight).
5. Merge-Regel: Ein gültiger MQTT-Wert mit lokalem `receivedAt` ersetzt für denselben Datenpunkt einen älteren REST-Wert; ein REST-Snapshot überschreibt keinen MQTT-Wert, der nach Beginn dieses REST-Abrufs empfangen wurde (Vergleich über lokale Empfangs-/Abrufzeit). Unvollständige MQTT-Updates überschreiben keine vollständigen REST-Werte. Ein `null`/Geräteverschwinden entfernt nur die MQTT-Quelle; ohne verbleibende gültige Quelle wird der Punkt nicht verfügbar (kein `0`).
6. Es gibt **keine** 3-Sekunden- oder 1-Sekunden-REST-Polling-Schleife mehr; die bisherige `AUTO_REFRESH_INTERVAL_MILLIS`-Schleife wird in Etappe F/G entfernt. Manueller Refresh bleibt als bewusster REST-Abruf erhalten; bei MQTT-Verbindungsverlust bleiben letzte Werte sichtbar, werden aber als nicht live/möglicherweise veraltet gekennzeichnet.

### 4.3 Verbindungszustände

- `IDLE` (nicht gestartet / Hintergrund)
- `CONNECTING` (TLS/CONNECT läuft)
- `LIVE` (CONNACK + SUBACK erfolgreich)
- `RECONNECTING` (vorübergehender Fehler, Backoff aktiv)
- `AUTH_FAILED` (CONNACK 4/5 oder eindeutiger Authentifizierungsfehler; kein aggressives Retry, Tokenwechsel/manueller Neustart nötig)
- `OFFLINE`/`UNAVAILABLE` (Netzwerk nicht verfügbar) und Meldung „Daten nicht verfügbar“ in der UI, getrennt von der Wertalterung.

### 4.4 Reconnect, Token, Anlage und Hintergrund

- **Backoff:** exponentiell mit Jitter, Start 1 s, Faktor 2, Deckel 60 s, Jitter ±20 %; Reset erst nach erfolgreichem CONNACK + SUBACK. Keine endlosen Retries bei ungültigem Token (`AUTH_FAILED`).
- **Netzwerkwechsel:** Erkennung über `ConnectivityManager`/`NetworkCallback` nur im Vordergrund (normale Berechtigung `ACCESS_NETWORK_STATE` wird erst in Etappe G ergänzt); löst kontrollierten Reconnect mit Re-Subscribe und REST-Snapshot aus. Keine Reconnects im Hintergrund.
- **Tokenwechsel:** laufende Sitzung abbrechen, Verbindung schließen, neuen Token aus `TokenRepository` laden, neue Verbindung mit neuen Zugangsdaten; alte Zugangsdaten nicht weiterverwenden. Ein `401`/`403` der REST-Seite und ein MQTT-Authentifizierungsfehler werden getrennt behandelt.
- **Anlagenwechsel:** alte Sitzung vollständig beenden (DISCONNECT, Socket schließen, Callback/Coroutine abbrechen, alte Filters verwerfen), dann neue Anlage initialisieren; keine Vermischung von Topics/Werten verschiedener Anlagen.
- **Hintergrund/Prozessende:** Verbindung kontrolliert schließen, Abos verwerfen, keine Keepalives senden, keine Reconnects; kein Foreground Service, keine Benachrichtigungen, keine dauerhafte Verbindung. Nach Prozessneustart wird keine Verbindung vorausgesetzt.

### 4.5 GX-Keep-alive

`dbus-flashmq` veröffentlicht ohne Keepalive keine laufenden Wertänderungen („alive“ ist standardmäßig `false`; erst ein Read-Request auf `R/<portal-id>/keepalive` aktiviert es für 60 Sekunden). Nachdem die Live-Anzeige ohne diesen Request keine Änderungen erhielt, hat der Auftraggeber am 16. Dezember 2026 eine eng begrenzte, strikt lesende Keepalive-Operation ausdrücklich freigegeben und die `Monitor Only`-Vorbehaltsregel für genau diesen Request ersetzt.

- Einziger zulässiger Publish ist der typisierte Read-Request `requestKeepAlive(portalId, suppressRepublish)` auf exakt `R/<portal-id>/keepalive`; keine generische `publish`-API, kein `W/`, keine Steuerung, keine weiteren `R/`-Topics.
- Nach erfolgreichem CONNACK + SUBACK wird einmalig der leere Payload gesendet (weckt den GX und veröffentlicht den aktuellen Bestand); danach alle 30 s `{"keepalive-options":["suppress-republish"]}`.
- Immer QoS 0, kein retained Flag. Der Keepalive läuft nur im Vordergrund, nur bei Status `LIVE` und nur innerhalb der aktiven Sitzung; bei `stop()`, Hintergrund, Disconnect, Anlagen-/Tokenwechsel oder nicht wiederholbaren Fehlern wird er beendet. Nach jedem Reconnect wird erneut initial leer gesendet.
- Der REST-Snapshot bleibt der Initial-/Fallback-Datenweg. Bei Konten, für die der Broker `R/`-Requests nicht erlaubt, wird keine umfassendere Berechtigung verlangt; die App zeigt dann weiter den REST-Snapshot und den Verbindungsstatus. Ein realer Geräte-/`Monitor Only`-Test steht weiterhin aus.

## 5. Sicherheits- und Nur-Lese-Invarianten

- Ausschließlich `N/<portal-id>/...` abonnieren; kein `W/`, kein Steuerbefehl, keine generische Publish-API in UI-/ViewModel-Nähe. Einziger Publish ist der typisierte, strikt lesende Keepalive-Request auf `R/<portal-id>/keepalive` (Abschnitt 4.5).
- Zugangsdaten (Token, `Token <ACCESS_TOKEN>`, E-Mail, Auth-Header) werden niemals geloggt, in Exceptions abgebildet, in Dateien/Cache/SharedPreferences/Backups geschrieben oder in Berichte/Commits übernommen. E-Mail bleibt nur während der Sitzung im Speicher; kein VRM-Passwort, keine VRM-Passwortabfrage.
- TLS strikt: `ssl://<mqtt_host>:8883`, `CERT_REQUIRED`, Hostnameprüfung an, CA ausschließlich aus geprüfter eingebundener `venus-ca.crt`; kein Trust-all, kein deaktivierter Hostname-Check, kein Klartext-MQTT.
- Keine Foreground-Services, keine Benachrichtigungen, kein Hintergrund-Reconnect, keine Analytics/Tracking/Telemetrie.
- Bestehende Berechtigung bleibt `INTERNET`; `ACCESS_NETWORK_STATE` wurde in Etappe G für den reinen Vordergrund-Netzwerk-Callback ergänzt (normale Berechtigung, kein Hintergrunddienst).
- Widgets bleiben unabhängig: WorkManager/`/stats`/15-Minuten-Mittel werden nicht von MQTT gesteuert und nicht mit Momentanwerten überschrieben.

## 6. Testszenarien für die Folgeetappen

### Etappe D – isolierter MQTT-Client
- CONNECT mit TLS 8883, gültiger CA und Hostname; falsche CA, falscher Hostname und abgelaufenes/ungültiges Zertifikat werden abgelehnt.
- Authentifizierungsfehler (`CONNACK` 4/5) wird als `AUTH_FAILED` gemappt; keine Endlos-Retries.
- Parser: gültige Topics der aktiven Portal-ID, dynamische Instanzen (`pvinverter/+/...`), fremde Portal-ID, `W/`, `R/`, unbekannte Pfade, malformed Topics.
- Übersetzer: Zahlenwert, `0.0` gültig, `null`, fehlendes `value`, leerer Payload, nichtnumerische Werte, kaputtes JSON, doppelte Nachrichten, unbekannte Topics ohne sichtbare Änderung.
- Kein `W/`-Publish und keine generische Publish-Methode; Token/E-Mail/Header erscheinen nicht in Logs oder Testartefakten.
- `disconnect()` beendet Socket, Abos und Callbacks; keine Timer/Threads übrig.

### Etappe E – Repository-Integration
- Gültiges MQTT-Update ersetzt den korrekten Datenpunkt; andere Datenpunkte bleiben unverändert.
- Nicht zugeordnete Topics und unvollständige/ungültige Payloads ändern keine sichtbaren Werte; kein fehlender Wert wird zu `0`.
- `source`, `receivedAt` und `timestamp` werden korrekt gesetzt und im Cache Version 3 gespeichert/gelesen; Version-2-Migration ist sicher.
- REST-Snapshot und MQTT-Merge: neuerer MQTT-Wert wird nicht durch älteren REST-Wert überschrieben; nach Reconnect wird REST erneut geladen.
- Mehrere Anlagen werden nicht vermischt; Anlagenwechsel trennt alte Zuordnung; `AVERAGE_15_MIN`/Widgets bleiben unberührt.
- Phasen-Summen-/PV-/Mehrquellen-Regeln sind gegen reale REST-Werte plausibilisiert oder bleiben konservativ deaktiviert.

### Etappe F/G – UI und Lifecycle
- Wertänderung erscheint ohne manuelles Neuladen; wiederholte Änderungen aktualisieren nur den betroffenen State; unveränderte Werte erzeugen keine künstlichen Änderungen.
- Status „Verbinde“, „Live“, „Wiederverbindung“, „Offline“, „Daten nicht verfügbar“ getrennt von Wertalterung; Empfangszeit wird nicht als Messzeit ausgegeben.
- Keine REST-Polling-Schleife im Dashboard; manueller Refresh funktioniert weiter.
- Vordergrund → Hintergrund trennt sauber; Wiederöffnen verbindet neu + REST-Snapshot; WLAN/Mobilfunk-Wechsel, Netzwerkausfall, Token ungültig/ersetzen, Anlagenwechsel und Prozessneustart wie in Abschnitt 4.
- Kein Foreground Service/keine Benachrichtigung; Manifest-/Backup-Regeln bleiben korrekt.

### Etappe H/I – Regression und Gesamtprüfung
- Alle bisherigen 117 Unit-Tests sowie REST-, Token-, Cache- und Anlagenfunktionen bleiben grün; `/stats`-Pfad und 15-Minuten-Logik bleiben unverändert für Widgets.
- Keine Zugangsdaten in Logs/Exceptions/Artefakten; keine unsichere TLS-Konfiguration; keine `W/`-Topics; keine zu breiten Abos; keine Hintergrundverbindung/Threads; begrenzter Speicher; realistische Dokumentation der Verzögerung.

## 7. Konsequenzen und offene Punkte

- **TLS/Android-Risiko:** Die offizielle `venus-ca.crt` hat `Basic Constraints: CA:TRUE` ohne `critical`-Flag; Python 3.14 lehnt sie im Strict-Modus ab, OpenSSL akzeptiert sie. Ob Android/Conscrypt die Kette ohne Zusatzmaßnahmen akzeptiert, muss in Etappe D/I auf einem echten Gerät geprüft werden. Keine Umgehung der Zertifikats-/Hostnameprüfung; falls Android die CA ablehnt, wird die Ursache geklärt und eine strenge, dokumentierte Lösung mit dem Auftraggeber abgestimmt.
- **`Monitor Only`/`R/keepalive`:** Der Auftraggeber hat den read-only Keepalive am 16. Dezember 2026 ausdrücklich freigegeben. Ein realer Test mit `Monitor Only`-Berechtigung steht weiterhin aus; falls der Broker `R/`-Requests für solche Konten ablehnt, bleibt der REST-Snapshot als Fallback aktiv, ohne umfassendere Berechtigungen zu verlangen.
- **MQTT-Zeitstempel:** Payloads liefern keinen Messzeitpunkt; die App speichert und kennzeichnet nur die lokale Empfangszeit. Keine Genauigkeitsversprechen.
- **Datenpunkte:** Verbrauchssumme aus Phasen, dynamische PV-/Meter-Instanzen und mehrere Quellen sind in Etappe E zu plausibilisieren; PV war im Referenztest 0 W (Nacht/keine Erzeugung), ein Nicht-null-Tageswert ist noch zu beobachten.
- **Bibliothekswartung:** Paho 1.2.5 ist stabil, aber alt; der Adapter bleibt klein und austauschbar. Sicherheits-/Wartungslage wird in Etappe I erneut geprüft.
- **Keine Geräte-/Emulatorprüfung:** In dieser Entwicklungsumgebung stehen kein Emulator/KVM und kein Android-Gerät zur Verfügung; sichtbare UI, Android-Keystore, echte TLS-/Netzwerkwechsel und Hintergrundverhalten müssen manuell auf einem Gerät geprüft werden.

## 8. Umsetzungsstand Neue Etappe D

Der isolierte Client ist im Paket `data.live` umgesetzt: `VrmMqttConfig`, `LiveBackoff`, `VrmMqttTls` (Ressource `res/raw/venus_ca.crt`), `VrmMqttTransport`/`VrmMqttConnectionConfig`/`VrmMqttCredentials`, `PahoVrmMqttTransport` (Paho 1.2.5, MQTT 3.1.1, QoS 0, Clean Session, kein Auto-Reconnect), `VrmNotificationTopicParser`, `VrmNotificationTranslator`, `VrmRestLiveConnectionResolver` und `ForegroundLiveCoordinator`. In Etappe D enthielt die öffentliche Transport-API keine Publish- und keine GX-Keep-alive-Methode; der typisierte Keepalive folgte nach ausdrücklicher Freigabe in der Nachbesserung nach Etappe H (Abschnitt 13). `foregroundLiveCoordinator` ist als app-weite Instanz in `VlowstateApplication` vorhanden und seit Etappe F/G an UI-Lifecycle und Repository-Live-Eingang angeschlossen. Der REST-Snapshot wird über den bestehenden `MeasurementRepository.refresh(siteId)`-Pfad angestoßen. Details und Testumfang stehen in `docs/technische-entscheidungen.md`.

## 9. Umsetzungsstand Neue Etappe E

Die Repository-Integration ist umgesetzt:

- **Domain und Cache:** `MeasurementSource` (`VRM_REST_LIVE`, `VRM_MQTT`, `VRM_STATS`), `source`/`receivedAt` auf `Measurement` und `MeasurementSeries` sowie `latestValue` für zeitstempellose MQTT-Werte. MQTT-Werte lassen `timestamp` `null`; REST-Werte setzen `receivedAt = fetchedAt` und behalten ihren VRM-Messzeitpunkt. Der Cache ist auf Version 3 erweitert; Version-2-Daten werden ausschließlich als `VRM_REST_LIVE` migriert oder bei Inkonsistenz verworfen. Es werden keine Zugangsdaten gespeichert.
- **Merge in `MeasurementRepository`:** Getrennte REST-/MQTT-Schichten pro Anlage und `applyLiveUpdates(siteId, updates)` mit Anlagen-/Auswahlprüfung. Ein gültiger MQTT-Wert ersetzt einen älteren REST-Wert; ein REST-Snapshot bewahrt gültige MQTT-Werte mit `receivedAt` nach Beginn des Abrufs und ersetzt ältere. MQTT `UNAVAILABLE` fällt auf eine gültige REST-Quelle zurück oder bleibt `UNAVAILABLE` ohne Wert (nie `0`). `AVERAGE_15_MIN` bleibt unberührt. `CONSUMPTION`-Phasenupdates sind konservativ deaktiviert; für PV/Netz gewinnt pro Datenpunkt die erste gültige Topic (keine Aufsummierung).
- **Anbindung:** `ForegroundLiveCoordinator` liefert die `siteId` an den Update-Callback; `VlowstateApplication` leitet Updates an `MeasurementRepository.applyLiveUpdates` weiter. UI-Lifecycle, Statusanzeige und das Entfernen der REST-Polling-Schleife bleiben Etappe F/G.
- **Tests:** Neue Suite `MeasurementRepositoryLiveMergeTest`, erweiterte `MeasurementCacheTest` und `ForegroundLiveCoordinatorTest` mit `siteId`-Prüfung. Etappe-E-Abschlusslauf: 187 Tests in 20 Suites, 0 Fehler, 0 übersprungen; `assembleDebug`/`lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Echte Geräte-/TLS-/Token-Prüfung steht mangels Gerät/Emulator weiterhin aus.

## 10. Umsetzungsstand Neue Etappe F

Die Live-Daten sind in der Dashboard-Oberfläche angebunden:

- **StateFlow/Controller:** `DashboardController` (`ui.dashboard`, reines Kotlin) kombiniert `MeasurementRepository.state`, `LiveSession.state` (Schnittstelle für `ForegroundLiveCoordinator`) und Anlagenmetadaten zu `StateFlow<DashboardUiState>`. Composables führen keine Netzwerkaufrufe aus; der manuelle Refresh ruft `controller.refresh()` auf.
- **Kein REST-Polling:** Die 1-Sekunden-Schleife (`AUTO_REFRESH_INTERVAL_MILLIS`) wurde aus `DashboardScreen` entfernt. Beim Sichtbarwerden im Vordergrund wird genau ein REST-Snapshot angestoßen, danach nur ereignisgesteuerte MQTT-Updates; manueller Refresh bleibt einmalig.
- **Lifecycle:** `MainActivity.onStart/onStop` und die Sichtbarkeit des Dashboard-Screens steuern `ForegroundLiveCoordinator.start(siteId)`/`stop()`. Hintergrund oder Verlassen des Dashboards beendet die Sitzung; beim Zurückkehren wird neu verbunden und der REST-Snapshot über die Sitzung erneuert. Kein Foreground Service, keine Benachrichtigung.
- **Status und Zeit:** Verbindungsstatus „Verbinde …“, „Live“, „Wiederverbindung …“, „Offline“ (plus „Daten nicht verfügbar“-Hinweis bei Auth-/Konfigurations-/Netzwerkfehlern) wird getrennt von der Wertalterung angezeigt. MQTT-Kacheln zeigen `Quelle: MQTT-Live` und `Empfangen: …` (lokale Empfangszeit), nie einen erfundenen Messzeitpunkt; REST-Kacheln behalten `Wert vom …` und zeigen `Quelle: VRM (REST)`.
- **Tests:** `DashboardControllerTest` prüft Statusabbildung, genau einen Snapshot ohne Polling, manuellen Refresh, Stopp im Hintergrund, MQTT-Wertänderungen ohne Neuladen (nur betroffener Datenpunkt, gleicher Wert ohne künstliche Änderung) und MQTT-Updates im UI-State während blockiertem REST-Abruf. Etappe-F-Abschlusslauf: 191 Tests in 21 Suites, 0 Fehler, 0 übersprungen; `assembleDebug`/`lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen).
- **In Etappe G umgesetzt:** `NetworkCallback`/Netzwerkwechsel, Tokenwiderruf/-wechsel im Vordergrund, vertiefte Anlagenwechsel-/Prozessneustart-Fälle; echte Geräte-/Compose-Prüfung bleibt mangels Emulator/Gerät offen.

## 11. Umsetzungsstand Neue Etappe G

Lifecycle, Netzwerkwechsel und Fehlerfälle sind umgesetzt:

- **Netzwerkwechsel:** `NetworkMonitor`/`AndroidNetworkMonitor` registrieren `ConnectivityManager.registerDefaultNetworkCallback` ausschließlich während einer aktiven Vordergrund-Sitzung und melden `AVAILABLE`/`LOST`; die normale Berechtigung `ACCESS_NETWORK_STATE` ist im Manifest ergänzt. Es gibt weiterhin keinen Service, keine Benachrichtigung und keine Hintergrundverbindung.
- **Coordinator:** `ForegroundLiveCoordinator` reagiert auf Netzwerkereignisse nur bei aktiver Sitzung und nicht nach `stop()`/`AUTH_FAILED`/`UNAVAILABLE`: kontrollierter Neuaufbau mit Trennen, erneutem Auflösen, CONNECT, SUBSCRIBE und genau einem REST-Snapshot. Netzwerkverlust führt zu `RECONNECTING` mit `NETWORK_UNAVAILABLE` und begrenztem Backoff; Netzwerkrückkehr bricht die Wartezeit ab und verbindet sofort neu. Der Monitor wird bei `stop()` und bei nicht wiederholbaren Fehlern abgemeldet. Ein frischer Coordinator bleibt `IDLE` bis `start(siteId)`.
- **Token:** `TokenSetupCoordinator` meldet erfolgreiches Speichern/Löschen an die App; `MeasurementRepository.onTokenChanged()` verwirft Benutzer-ID/Schichten/Stand, `InstallationCoordinator.onTokenChanged()` den Anlagen-Cache und `DashboardController.onTokenChanged()` stoppt die Sitzung und lädt neu. `ForegroundLiveCoordinator.onTokenChanged()` trennt die alte Sitzung und verbindet mit dem neuen Token. `AUTH_FAILED` bleibt ohne Retry und zeigt den klaren Token-Hinweis.
- **Anlagenwechsel:** `DashboardController` stoppt die alte Sitzung vor dem Start der neuen; `MeasurementRepository` verwirft den sichtbaren Stand der alten Anlage und ignoriert alte Live-Updates; verspätete MQTT-Callbacks werden per Generationenzähler verworfen.
- **Status/UI:** Bei `RECONNECTING` mit Netzwerk-/Timeout-/Broker-/TLS-Fehler erscheint „Keine Netzwerkverbindung. Wiederverbindung läuft automatisch.“; der Auth-Hinweis nennt ungültigen/abgelaufenen/widerrufenen Token und die Tokenverwaltung.
- **Tests:** Erweiterte `ForegroundLiveCoordinatorTest`, `DashboardControllerTest`, `TokenSetupCoordinatorTest` und `ManifestAndBackupRulesTest`. Etappe-G-Abschlusslauf: 201 Tests in 21 Suites, 0 Fehler, 0 übersprungen; `assembleDebug`/`lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Echte Geräteprüfung von `NetworkCallback`, WLAN-/Mobilfunk-Wechsel, Prozessneustart und Compose-Darstellung steht mangels Emulator/Gerät aus; das echte Token und die echte Anlage wurden nicht verwendet.

## 12. Umsetzungsstand Neue Etappe H

Die Regression der bisherigen REST-Funktionen ist geprüft und abgesichert:

- **Widgets/WorkManager:** Es gibt im Projekt noch keine Widgets und keine WorkManager-Abhängigkeit; die Roadmap-Etappen 11/12 stehen aus. Die laufende 15-Minuten-Widget-Aktualisierung ist daher noch nicht prüfbar. Geprüft wurde die dafür reservierte Grundlage: `/stats` bleibt unverändert den Widgets vorbehalten (`VrmStatsTranslator` liefert `AVERAGE_15_MIN` mit `VRM_STATS`, `VrmApiClient.getStats` bleibt ein reiner GET-Pfad) und MQTT schreibt weiterhin nur `CURRENT`-Werte und nie 15-Minuten-Mittel.
- **Cache/Trennung:** Der Cache v3 speichert und liest `VRM_STATS`-15-Minuten-Reihen verlustfrei (neuer Test); MQTT überschreibt `AVERAGE_15_MIN` weiterhin nicht (bestehender Test).
- **MQTT-Ausfall:** Neue `DashboardControllerTest`-Fälle belegen, dass die App ohne Live-Sitzung (`liveSession = null`) sowie bei fehlgeschlagenem Sitzungsstart und `UNAVAILABLE` weiter den REST-Snapshot lädt, Werte anzeigt, „Offline“ mit Fehlerhinweis meldet und der manuelle Refresh funktioniert.
- **Kein Polling:** `DashboardScreen`, `DashboardController` und `MeasurementRepository` enthalten keinen Polling-Loop/kein `delay`/kein `while`/kein 3-Sekunden-Intervall; `RegressionGuardsTest` prüft das statisch zusammen mit der getrennten `/stats`-/MQTT-Grenze.
- **Bestehende Funktionen:** Anlagenliste, historische `/stats`-Daten, Tokenverwaltung und Offline-Cache bleiben über die vorhandenen Tests unverändert grün. Es wurde keine Produktionslogik geändert; das echte Token und die echte Anlage wurden nicht verwendet.
- Etappe-H-Abschlusslauf: 206 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Offen bleiben Widgets/WorkManager (Etappen 11/12) sowie Geräte-/Launcher-Prüfungen mangels Emulator/Gerät.

## 13. Umsetzungsstand Nachbesserung: read-only GX-Keepalive

Nach der manuellen Live-Prüfung durch den Auftraggeber (keine sichtbaren Wertänderungen trotz verbundener Sitzung) wurde die Ursache in der offiziellen `dbus-flashmq`-Dokumentation und im Quellcode bestätigt: Ohne Keepalive bleibt `alive == false` und der GX veröffentlicht keine laufenden Wertänderungen. Die folgende Nachbesserung ist am 16. Dezember 2026 ausdrücklich durch den Auftraggeber freigegeben worden:

- **Konfiguration/Transport:** `VrmMqttConfig` definiert `KEEPALIVE_INTERVAL_MILLIS = 30_000`, `keepAliveTopic(portalId) = R/<portal-id>/keepalive` (validierte Portal-ID) sowie die exakten Payloads leer und `{"keepalive-options":["suppress-republish"]}`. `VrmMqttTransport.requestKeepAlive(portalId, suppressRepublish)` ist die einzige Keepalive-Operation; `PahoVrmMqttTransport` sendet sie als QoS 0, nicht retained, über den verbundenen Client. Es gibt weiterhin keine generische Publish-API, kein `W/` und keine anderen `R/`-Topics.
- **Sitzung:** `ForegroundLiveCoordinator` sendet nach CONNACK + SUBACK und Status `LIVE` einmalig den leeren Keepalive (weckt den GX), danach alle 30 s die `suppress-republish`-Variante. Der Takt läuft nur in der aktiven Vordergrund-Sitzung, wird bei `stop()`, Hintergrund, Disconnect, Anlagen-/Tokenwechsel und nicht wiederholbaren Fehlern beendet und beginnt nach jedem Reconnect erneut mit dem leeren Payload. Fehler beim initialen Keepalive nutzen denselben begrenzten Backoff wie andere transiente Fehler; Auth-/Konfigurationsfehler beenden die Schleife. Der REST-Snapshot bleibt unverändert der Initial-/Fallback-Pfad.
- **Sicherheit:** Tests prüfen den exakten Topic-/Payload-Inhalt, QoS 0 und `retain = false` gegen den lokalen TLS-Testserver, die Begrenzung auf `requestKeepAlive` in `PahoVrmMqttTransport` (genau ein typisierter Publish, kein `W/`), die fehlende generische Publish-API, initiale/periodische Keepalives, Stopp mit der Sitzung, Backoff bei Initialfehler und frischen Initial-Keepalive nach Reconnect. `requestKeepAlive` wird nie als Notification verarbeitet. Keine Zugangsdaten in Logs oder Artefakten; das echte Token und die echte Anlage wurden nicht verwendet.
- **Abschlusslauf:** 213 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Offen bleibt der reale Geräte-/Broker-Test mit dem Auftraggeber-Token (zweite Bestätigung der Live-Anzeige) sowie das Verhalten bei `Monitor Only`; mangels Emulator/Gerät ist kein Laufzeittest möglich.

## 14. Nachbesserung: Live-Verbrauch aus Phasenwerten

Da VRM-MQTT den Verbrauch nur phasenweise (`system/0/Ac/Consumption/L1|L2|L3/Power`) und ohne beobachtetes Gesamt-Topic liefert, wurde die bisherige Verwerfung der Phasen-Updates durch eine sichere Summenbildung ersetzt:

- **Erkennung:** `VrmNotificationTranslator` markiert Verbrauchsphasen-Updates mit `consumptionPhase` (`L1`–`L3`); andere Datenpunkte tragen `null`. Die Topic-Allowlist bleibt unverändert.
- **Summenregel:** `MeasurementRepository` hält je Phase den letzten gültigen Wert. Der Live-Gesamtwert ist die Summe aller bekannten Phasen, solange alle bekannten Phasen `CURRENT` und endlich sind. Fehlt eine Phase oder ist sie `UNAVAILABLE`, wird kein Teilwert als Gesamtverbrauch gezeigt; die App fällt auf den REST-Gesamtwert bzw. „nicht verfügbar“ zurück. Einzelphasen-Anlagen funktionieren mit der jeweils bekannten Phase.
- **Zeit/Herkunft:** Der berechnete Wert hat `source = VRM_MQTT`, `kind = CURRENT`, keinen Messzeitpunkt (`timestamp = null`) und als `receivedAt` den spätesten lokalen Empfangszeitpunkt der beteiligten Phasen; `sourceCode` nennt die beteiligten Phasentopics. Er wird im bestehenden Cache v3 gespeichert.
- **Vorrang:** Ein REST-Snapshot unterdrückt einen älteren berechneten MQTT-Gesamtwert; Phasen-Updates, die nach Beginn des Snapshots eintreffen, setzen den Live-Wert fort. Token-/Anlagenwechsel verwerfen die Phasenschicht.
- **Aktualisierungstakt:** Es bleibt bei ereignisgesteuerten MQTT-Updates; weder ein 3-Sekunden-REST-Polling noch ein zusätzlicher Timer/Throttle wurde eingeführt (ein solcher Takt wäre technisch aufwändiger und würde Werte verzögern).
- **Tests/Abschlusslauf:** `VrmNotificationTranslatorTest` prüft die Phasenzuordnung, `MeasurementRepositoryLiveMergeTest` Summenbildung über L1–L3, Einzelphase, Fallback bei nicht verfügbarer Phase, ignorierte phasenlose/ältere Updates und REST-Vorrang nach Snapshot. 217 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Kein realer Broker-/Gerätetest möglich; das echte Token und die echte Anlage wurden nicht verwendet.

## 15. Nachbesserung: Dashboard-Umstrukturierung und Reconnect-Resync

Nach der manuellen Prüfung durch den Auftraggeber (nach einem Verbindungsausfall aktualisierten sich nur Verbrauch und Netz wieder automatisch, Batterie und PV scheinbar nicht) wurden zwei Punkte umgesetzt:

- **Reconnect-Resync:** Ursache ist die Keepalive-Semantik von `dbus-flashmq`: Nach einem GX-/Bridge-Ausfall ist `alive` abgelaufen; treffen danach nur noch `suppress-republish`-Keepalives ein, setzt der GX zwar `alive`, veröffentlicht aber keine unveränderten Werte neu. Sich ständig ändernde Werte (Netz, Verbrauch) laufen dadurch wieder ein, langsam ändernde Werte (Batterie, PV) bleiben bis zur nächsten Wertänderung stehen. `ForegroundLiveCoordinator` merkt sich daher den lokalen Zeitpunkt der letzten eingehenden MQTT-Nachricht; liegen mindestens `KEEPALIVE_RESYNC_SILENCE_MILLIS = 60_000` (zwei Intervalle, entsprechend dem 60-Sekunden-alive-Timeout des GX) ohne Nachricht zurück, sendet der nächste 30-Sekunden-Takt erneut den leeren Payload auf `R/<portal-id>/keepalive` und löst damit einen vollständigen Republish aus. Sobald wieder Nachrichten eingehen, folgt der Takt wieder `suppress-republish`. Es bleibt beim einzigen typisierten Read-Request; keine neuen Topics, keine Steuerung, kein Polling. Nach jedem MQTT-Reconnect bleibt zusätzlich der leere Initial-Keepalive und der REST-Snapshot-Resync bestehen.
- **Dashboard-Layout:** Die vier Datenkacheln sind jetzt oben PV-Leistung, in der Mitte links Netzleistung und rechts Verbrauch, unten Batterie-Ladezustand. Die beiden Schaltflächen („Jetzt aktualisieren“, „Anlagen wechseln“) stehen unter den Kacheln. Quellenangabe, „Wert vom“-/„Empfangen“-Zeitangaben und der bisherige Live-Infotext unter den Kacheln wurden entfernt; Status-Badge und Netzhinweis bleiben.
- **Tests/Abschlusslauf:** Neuer `ForegroundLiveCoordinatorTest`-Fall prüft, dass Datenstille den leeren Keepalive auslöst und eine eingehende Nachricht wieder auf `suppress-republish` zurückführt. 218 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Echter Geräte-/Broker-Test steht weiterhin aus; das echte Token und die echte Anlage wurden nicht verwendet.

## 16. Nachbesserung: Batterieleistung und neue Dashboard-Oberfläche

Am 17. Dezember 2026 hat der Auftraggeber die Anzeige der momentanen Batterielade-/entladeleistung in Watt sowie eine neue Kreis-Oberfläche angefordert:

- **Batterieleistung:** Neuer Datenpunkt `DataPoint.BATTERY_POWER` (W, positiv = Laden, negativ = Entladen) und neuer lesender MQTT-Filter `N/<portal-id>/system/0/Dc/Battery/Power`; der Parser akzeptiert ausschließlich den festen Pfad `system/0/Dc/Battery/Power` der aktiven Portal-ID, der Übersetzer übernimmt das Vorzeichen. Da kein REST-Code live bestätigt ist, bleibt der Punkt MQTT-only; der Cache v3 speichert ihn wie andere Live-Werte. Weiterhin kein `W/`, keine Steuerung, keine generische Publish-API, kein Polling.
- **Oberfläche:** Vier kreisförmige Bereiche oben mittig (PV), unten mittig (Batterie), links (Netz) und rechts (Verbrauch) um einen zentralen blauen Blitz, der ganz leicht pulsiert. Dezent farbige Symbole mit weichem Verlauf/3D-Effekt: Sonne (PV), Strommast (Netz), Haus mit Auto (Verbrauch), Batterie mit sechs Balken, von denen ein Balken erst bei vollständig geladenem Sechstel erscheint (Batterie-SoC); die Batteriekachel zeigt zusätzlich Laden/Entladen mit Watt. Fluss-Pfeile zwischen Außenbereich und Mitte richten sich nach Vorzeichen (PV/Netz-Einspeisung zur Mitte, Verbrauch/Laden von der Mitte weg), erscheinen erst bei mehr als 100 W und pulsieren leicht. Überschriften, „Aktuell“-Status, „Zuletzt aktualisiert“ und der bisherige Netzhinweis entfallen; nicht aktuelle Bereiche zeigen „Syncing…“. „Dashboard“ steht in der Zeile mit „Vlowstate“.
- **Tests/Abschlusslauf:** Erweiterte Tests prüfen den neuen Filter/Parser/Übersetzer, Vorzeichen, Batterieleistungs-Formatierung, Sechstel-Balken und die Flussrichtung inklusive 100-W-Schwelle. 223 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Echter Geräte-/Broker-Test und visuelle Prüfung stehen aus; das echte Token und die echte Anlage wurden nicht verwendet.

## 17. Nachbesserung: Dashboard-Feinschliff (17. Dezember 2026)

Am 17. Dezember 2026 hat der Auftraggeber weitere Anpassungen der Kreis-Oberfläche angefordert:

- **Darstellung:** Texte und Symbole in den vier Kreisen sind größer; der Anzeigebereich ist vertikal in der Bildschirmmitte zentriert. Das Batterie-Symbol ist um 90° gedreht und steht vertikal (Pol oben, Balken von unten nach oben gefüllt); bei höchstens einem Balken ist es rot, bei zwei Balken orange, sonst grün.
- **Kopf und Bedienung:** „Jetzt aktualisieren“, „Anlagen wechseln“ und der Live-Statusbalken entfallen. Stattdessen steht oben vor „Vlowstate“ ein Zurück-Pfeil, der zur Anlagenauswahl führt. Die zugehörigen Strings wurden aus `strings.xml` entfernt.
- **Tests/Abschlusslauf:** Keine Logikänderung an Formatter, MQTT oder Keepalive; 223 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Visuelle Geräteprüfung und realer Broker-/GX-Test stehen weiterhin aus; das echte Token und die echte Anlage wurden nicht verwendet.

## 18. Nachbesserung: Kreis-Anpassung und Verbrauchsbündelung (17. Dezember 2026)

- **Kreise und Pfeile:** Außenkreise auf 0,33, Innenkreis auf 0,16 der Dashboard-Breite angepasst; Fluss-Pfeile zeigen nur noch die Pfeilspitze (kein Strich). Texte in den Kreisen auf 20 sp/12 sp/11 sp vergrößert.
- **Batteriekachel:** Batterie-Symbol neben der Zahl, Lade-/Entladewert oben im Kreis.
- **Verbrauchsbündelung:** `ForegroundLiveCoordinator` fasst eingehende MQTT-Updates über `MQTT_UPDATE_BATCH_WINDOW_MILLIS = 150 ms` zu einer Liste zusammen und ruft `onLiveUpdates` einmal je Stapel auf; `VlowstateApplication` gibt die Liste direkt an `MeasurementRepository.applyLiveUpdates` weiter. Dadurch werden die nacheinander eintreffenden Phasenwerte L1–L3 gemeinsam verarbeitet und es erscheint keine Zwischensumme mehr. Bleibt ereignisgesteuert (kein Polling, keine neuen Topics/Keepalive-Änderung); die Verarbeitung bleibt geordnet und der Standardwert 0 hält Tests synchron.
- **Start:** Bei gespeichertem Token und gespeicherter Anlagenauswahl öffnet die App weiterhin direkt das Dashboard (bereits in `VlowstateApp` umgesetzt).
- **Tests/Abschlusslauf:** Neuer `ForegroundLiveCoordinatorTest`-Fall prüft die Bündelung von L1–L3; alle übrigen Tests bleiben unverändert. 224 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Keine visuelle Geräteprüfung möglich; das echte Token und die echte Anlage wurden nicht verwendet.

## 19. Nachbesserung: Gezogene Pfeile, Batterietemperatur und Layout-Feinschliff (17. Dezember 2026)

- **Pfeile:** Die Fluss-Pfeile sind keine Dreiecke mehr, sondern gezogene, leicht gerundete Pfeilspitzen (Chevron-Form): Die äußeren Flanken sind länger als die mittlere Einkerbung. Die Rundung entsteht über eine zusätzliche runde Kontur derselben Farbe; Farbe/Puls und die 100-W-Schwelle bleiben unverändert.
- **Batteriekachel:** Die Watt-Zahl ist etwas größer (23 sp) und sitzt etwas tiefer. Im unteren Bereich wird optional die Batterietemperatur angezeigt (`formatBatteryTemperature`, eine Nachkommastelle, z. B. „24,3 °C“). Fehlt die Information oder ist sie nicht verfügbar/ungültig, wird sie vollständig ausgeblendet; dann erscheint wie bisher ggf. „Syncing…“.
- **Batterietemperatur:** Neuer Datenpunkt `DataPoint.BATTERY_TEMPERATURE` (`MeasurementUnit.CELSIUS`) und neuer lesender Filter `N/<portal-id>/system/0/Dc/Battery/Temperature` (offizieller Venus-/dbus-Pfad der Systembatterie, am 17. Dezember 2026 durch den Auftraggeber angefordert; analog zu `Battery/Power`). Ein realer Broker-/Anlagentest war wegen der Regel „Token nicht verwenden“ nicht möglich; die App blendet den Wert automatisch aus, wenn die Anlage kein gültiges Topic liefert. Weiterhin kein `W/`, keine Steuerung, keine generische Publish-API, kein Polling.
- **Anzeigeposition:** Die gesamte Kreis-Anzeige ist um 24 dp nach oben verschoben.
- **Tests/Abschlusslauf:** Filter-Allowlist, Parser und Übersetzer für `Battery/Temperature` sowie die Celsius-Formatierung und das Ausblenden bei Nichtverfügbarkeit sind getestet. 226 Tests in 22 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Keine visuelle Geräteprüfung möglich, das echte Token und die echte Anlage wurden nicht verwendet.

## 20. Gesamtprüfung Neue Etappe I (17. Dezember 2026)

- **Sicherheit:** Keine Logging-Aufrufe im gesamten Produktionscode; E-Mail/Token werden in `toString()` und Fehlertexten redigiert; Cache und SharedPreferences enthalten keine Zugangsdaten außer dem verschlüsselten Token, Backups schließen `vlowstate_token.xml` aus. TLS bleibt strikt: REST nur HTTPS, MQTT `ssl://<mqtt_host>:8883` mit `venus-ca.crt`, `TrustManagerFactory` ohne Trust-all, Hostnameprüfung aktiv, Paho-Auto-Reconnect aus. Einziger Publish bleibt der typisierte Keepalive auf `R/<portal-id>/keepalive`; Abos sind auf die acht freigegebenen `N/`-Filter der aktiven Portal-ID begrenzt. Neue statische Wächter in `LiveLayerSecurityTest` prüfen Logfreiheit in `src/main` und die unveränderte TLS-/Protokollkonfiguration; `ManifestAndBackupRulesTest`, `LiveLayerSecurityTest.publicApiExposesNoWriteOrGenericPublishOperations` und `RegressionGuardsTest` bleiben grün.
- **Ressourcen/Lifecycle:** Nur `INTERNET` und `ACCESS_NETWORK_STATE` im Manifest, kein Service/Receiver/Foreground-Service/WorkManager/AlarmManager; keine eigenen Threads, Timer oder Executor. Die einzelne Vordergrund-Sitzung wird bei `stop()`, Hintergrund, Anlagen-/Tokenwechsel und nicht wiederholbaren Fehlern inklusive Keepalive-/Batch-Jobs und Netzwerk-Callback beendet; nach Disconnect bleiben keine Sitzungsjobs aktiv. Der Speicher ist durch die feste `DataPoint`-Menge, drei Verbrauchsphasen und das 150-ms-Sammelfenster begrenzt; der Cache hält einen kleinen Eintrag je Anlage. Ein gemeinsamer `OkHttpClient` vermeidet doppelte Pools. REST-Abfragen entstehen nur beim Öffnen/Refresh, bei der einmaligen Verbindungsauflösung, beim Energie-Summary-Abruf und nach Reconnect-Resync; kein periodisches Polling.
- **Regressionen/Bibliothek:** Widgets/WorkManager stehen weiterhin aus (Roadmap-Etappen 11/12); der `/stats`-Pfad bleibt reserviert und getrennt. Dark Mode folgt dem System, Deutsch ist bislang die einzige Sprache (Etappe 13). Paho 1.2.5 ist weiterhin die aktuelle Java-Release (Juli 2020); die geprüften Datenbanken nennen keine offene Schwachstelle für 1.2.5 – CVE-2025-10543 betrifft die Go-Bibliothek, CVE-2019-11777 Versionen vor 1.2.1. Das Wartungsrisiko bleibt; der Adapter kapselt die Bibliothek.
- **Datenverzögerung:** Beobachtet wurden ca. 1 s (Netzleistung) und ca. 1–3 s (Verbrauch) nach Wertänderung; eingehende Updates werden 150 ms gebündelt. Keepalive läuft alle 30 s, nach 60 s ohne Nachricht mit leerem Republish; initial und bei Wiedereintritt wird der REST-Snapshot geladen. Keine Garantie wegen Broker, Netz, Firmware und Android-Energiesparfunktionen; im Hintergrund keine Live-Aktualisierung.
- **Abschlusslauf:** Der timing-anfällige Batch-Test wartet nun auf das Sammelfenster, bevor er prüft. 237 Tests in 24 Suites, 0 Fehler, 0 übersprungen; `assembleDebug` und `lintDebug` erfolgreich (0 Errors, 10 bekannte Warnungen). Benutzer- und Entwicklerdokumentation (`README.md`, `docs/technische-entscheidungen.md`, diese ADR) sind aktualisiert. Offen bleiben reale Broker-/Gerätetests (Token wird in der Entwicklungsumgebung nicht verwendet): TLS/Conscrypt mit `venus-ca.crt`, Keystore, WLAN-/Mobilfunk-Wechsel, Hintergrund-Stopp, Prozessneustart, sichtbare Compose-Darstellung/Dark Mode und `Monitor Only` (REST-Fallback aktiv). Manuelle Prüfschritte sind in `docs/technische-entscheidungen.md` festgehalten.

## 21. Nachtrag: Widgets in den Etappen 11 und 12 (17. Dezember 2026)

Die in Abschnitt 12 für Etappe H als noch offen beschriebenen Widgets sind inzwischen umgesetzt: Etappe 11 lieferte den Glance/WorkManager-Prototyp, Etappe 12 die drei produktiven Widgets Battery, Solar und Energy Overview. Sie nutzen weiterhin ausschließlich den getrennten `/stats`-Pfad (`VRM_STATS`, `AVERAGE_15_MIN`, WorkManager-Periodik 15 Minuten) und sind vollständig von der Vordergrund-MQTT-Sitzung entkoppelt; MQTT schreibt weiterhin nur `CURRENT`-Werte. Details, Cache- und Sicherheitsgrenzen sowie Tests stehen in `docs/technische-entscheidungen.md` (Abschnitt „Drei Widgets und 15-Minuten-Daten“) und in `README.md`. Die grundsätzliche Trennung aus diesem ADR bleibt unverändert.
