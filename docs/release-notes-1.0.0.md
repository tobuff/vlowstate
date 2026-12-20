# Vlowstate 1.0.0 – Release Notes

**Veröffentlicht:** 20. Dezember 2026

Vlowstate 1.0.0 ist die erste öffentliche Version der schlanken Android-App
zur Anzeige von Messwerten beliebiger Victron-Anlagen.

## Funktionen

- **Sichere Token-Verwaltung:** Persönlichen VRM Access Token einrichten,
  prüfen, ersetzen und löschen; Speicherung ausschließlich AES-256-GCM-
  verschlüsselt im Android Keystore, ohne Backups und ohne Klartext-Fallback.
- **Mehrere Anlagen:** Alle mit dem Token zugänglichen Anlagen abrufen und
  eine Standardanlage dauerhaft auswählen.
- **Live-Dashboard:** Batterie-Ladezustand, PV-Leistung, Verbrauch und
  vorzeichenbehaftete Netzleistung als ereignisgesteuerte Live-Werte über den
  Victron-Cloud-MQTT-Broker (TLS), mit REST-Snapshot als Start-/Fallback-Weg.
  Kein periodisches REST-Polling, keine Hintergrundverbindung.
- **Klare Datenkennzeichnung:** Fehlende oder veraltete Werte werden eindeutig
  gekennzeichnet und niemals als Nullwerte dargestellt. „Verbinde …“ erscheint,
  solange keine aktuellen Werte vorliegen, die Verbindung aufgebaut bzw.
  wiederhergestellt wird (z. B. nach WLAN-Verlust) oder die neuesten Daten
  älter als 3 Sekunden sind.
- **Verbrauchsphasen:** Tippen auf den Verbrauchskreis zeigt die Leistung der
  drei Phasen L1–L3 unter dem Kreis an (sofern die Anlage diese Werte liefert).
- **Energieübersicht:** Tages- und 24-Stunden-Energiewerte (Solarertrag,
  Netzbezug, Verbrauch) in kWh mit einer Nachkommastelle, im Vordergrund
  einmal pro Minute aktualisiert.
- **Drei Homescreen-Widgets:** Battery, Solar und Energy Overview mit
  15-Minuten-Daten, optionaler fester Anlagenzuordnung und Aktualisierung über
  WorkManager (mindestens 15 Minuten).
- **Einstellungen:** Deutsch und Englisch, System/Hell/Dunkel, Lizenz- und
  Datenschutzansicht.
- **Datenschutz und Unabhängigkeit:** Kein eigener Server, kein Tracking,
  keine Werbung, keine Analyse, keine Google-Play-Services-Abhängigkeit.
  Vlowstate ist ein unabhängiges Open-Source-Projekt und keine offizielle
  Victron-App.

## Sicherheit und Nur-Lese-Grundsatz

Vlowstate liest ausschließlich Daten und verändert keine Einstellungen oder
Zustände einer Victron-Anlage. Es gibt keine Steuerungsfunktionen und keine
schreibenden HTTP-Aufrufe. Der einzige MQTT-Publish ist der freigegebene,
typisierte read-only Keepalive `R/<portal-id>/keepalive` (nicht retained, nur
im Vordergrund).

## Installation

- Android 8.0 (API 26) oder neuer.
- APK von der GitHub-Release-Seite herunterladen und installieren; Details in
  [`docs/installation.md`](installation.md).
- Signatur-Fingerprint (SHA-256):
  `88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3`

## Hinweis zu F-Droid und Signaturwechsel

Falls F-Droid die App später mit einem eigenen Schlüssel signiert, ist kein
In-place-Update über die GitHub-Version möglich, da Android unterschiedliche
Signaturen ablehnt. Die bisherige App muss dann vor der Installation der
F-Droid-Version deinstalliert werden (Deinstallation); dabei können lokale
App-Daten (Token, Einstellungen, Caches) verloren gehen. Details in
[`docs/release-signing.md`](release-signing.md).

## Bekannte Einschränkungen

- Kein Live-Broker-/Anlagentest in der Entwicklungsumgebung; die Prüfung
  erfolgte statisch und über Unit-Tests, MockWebServer und einen lokalen
  TLS-Testserver.
- Geräteprüfungen (Kaltstart, RAM-/CPU-/Akkuverbrauch, sichtbare Oberfläche,
  TLS/Conscrypt, Keystore, WorkManager/Doze, Backup-/Geräteübertragung,
  Clean Install und Update einer älteren Version) stehen auf einem realen
  Android-Gerät aus.
- Die bitgenaue Reproduzierbarkeit des Release-Builds wurde in Etappe 18 mit
  zwei getrennten Nachbauten derselben Toolchain nachgewiesen; der unabhängige
  Nachbau auf dem F-Droid-Buildserver steht noch aus.

## Lizenz

GPL-3.0-or-later, Copyright (C) 2026 tobuff. Siehe [`LICENSE`](../LICENSE).
