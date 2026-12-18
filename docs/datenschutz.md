# Vlowstate – Datenschutzinformationen

**Stand:** 18. Dezember 2026 · **Version:** 1.0.0

Vlowstate ist eine reine Monitoring-App für Victron-Anlagen. Sie verarbeitet
Daten ausschließlich auf deinem Gerät und überträgt sie nur direkt an die
Victron-Dienste, die du selbst mit deinem VRM-Konto nutzt. Es gibt keinen
Server des Projekts, kein Tracking, keine Werbung, keine Analyse und keine
Weitergabe an Dritte.

## Welche Daten werden verarbeitet?

- **VRM Access Token:** Der persönliche Token wird ausschließlich
  AES-256-GCM-verschlüsselt mit einem nicht exportierbaren Schlüssel im
  Android Keystore gespeichert (private SharedPreferences
  `vlowstate_token.xml`). Er wird nicht geloggt, nicht in Backups oder
  Geräteübertragungen übernommen und nicht an Dritte gesendet. Bei der
  Eingabe wird er im Klartext angezeigt, damit er zuverlässig eingefügt
  werden kann; die App warnt dabei vor Mitlesern.
- **VRM-E-Mail und Anlagen-Metadaten:** Für die MQTT-Anmeldung wird die
  E-Mail-Adresse deines VRM-Kontos und die Portal-ID/Host der gewählten
  Anlage nur im Arbeitsspeicher gehalten und nicht gespeichert oder geloggt.
- **Messwerte, Anlagenauswahl, Einstellungen und Widget-Zuordnungen:** Sie
  werden lokal auf dem Gerät gespeichert (private SharedPreferences bzw.
  lokaler Messwert-Cache), damit die App nach einem Neustart und offline
  den letzten Stand anzeigen kann. Sie enthalten keine Zugangsdaten.
- **Sprache und Darstellung:** Die gewählte Sprache und das Theme werden
  lokal gespeichert.

## Welche Verbindungen werden aufgebaut?

- **Victron VRM API** (`https://vrmapi.victronenergy.com/v2/`): ausschließlich
  lesende `GET`-Aufrufe für Tokenprüfung, Anlagenliste, Momentanwerte,
  Energieübersicht und Widget-Daten. Authentifizierung per
  `x-authorization: Token …`.
- **Victron Cloud-MQTT-Broker** (`ssl://<mqtt_host>:8883`, Host dynamisch aus
  deiner VRM-Anlagenantwort): nur bei sichtbarem Dashboard im Vordergrund,
  TLS mit der mitgelieferten Victron-CA, ausschließlich Abos auf
  `N/<portal-id>/...` und der eng begrenzte read-only Keepalive
  `R/<portal-id>/keepalive`. Keine Verbindung im Hintergrund.
- **Externe Browser-Links** (VRM-Portal, GPL-3.0-Lizenztext): nur nach
  ausdrücklichem Tippen; die App selbst kontaktiert diese Seiten nicht.

Es werden keine Daten an einen eigenen Server, an Werbe- oder Analyseanbieter
oder an sonstige Dritte übermittelt. Es gibt keine Google-Play-Services-,
Firebase-, Crashlytics- oder Tracking-Abhängigkeit.

## Berechtigungen

- `INTERNET`: für die oben genannten HTTPS-/TLS-Verbindungen.
- `ACCESS_NETWORK_STATE`: ausschließlich zur Erkennung von Netzwerkwechseln
  während der Vordergrund-Live-Sitzung.
- WorkManager-Berechtigungen (`WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`) für die
  periodische Widget-Aktualisierung (mindestens 15 Minuten). Kein
  Foreground-Service, keine Benachrichtigungen, kein Standort, keine Kamera,
  kein Mikrofon, kein Speicherzugriff.

## Backups und Löschung

- `android:allowBackup="false"` deaktiviert Cloud-Backups; alle privaten
  SharedPreferences sind zusätzlich von Cloud-Backup und Geräteübertragung
  ausgeschlossen.
- Beim Löschen des Tokens in der App werden Token und Keystore-Schlüssel
  entfernt. Beim Deinstallieren entfernt Android die lokalen App-Daten.
- Der Token kann jederzeit im VRM-Portal widerrufen werden.

## Unabhängigkeit und Lizenz

Vlowstate ist ein unabhängiges Open-Source-Projekt und steht in keiner
Verbindung zu Victron Energy. „Victron“, „VRM“ und zugehörige Bezeichnungen
sind Marken ihrer jeweiligen Inhaber und werden nur beschreibend verwendet.
Der Quellcode steht unter GPL-3.0-or-later; siehe `LICENSE`.

## English summary

Vlowstate stores your VRM access token encrypted on-device using the Android
Keystore and excludes all private preferences from cloud backup and device
transfer. It connects directly to the Victron VRM API (read-only GET requests)
and, only while the dashboard is visible in the foreground, to the Victron
cloud MQTT broker (TLS, read-only subscriptions plus the narrow read-only
keepalive). There is no project server, no tracking, no advertising, no
analytics and no data sharing with third parties. Deleting the token or
uninstalling the app removes local data. Vlowstate is an independent
open-source project, not affiliated with Victron Energy, licensed under
GPL-3.0-or-later.
