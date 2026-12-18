# Vlowstate installieren

**Stand:** 18. Dezember 2026 · **Version:** 1.0.0

## Voraussetzungen

- Android 8.0 (API 26) oder neuer.
- Internetverbindung für den Datenabruf.
- Ein VRM-Konto mit Zugriff auf mindestens eine Victron-Anlage und ein
  persönlicher VRM Access Token (`VRM → Preferences → Integrations →
  Access tokens`).

## Installation über GitHub Releases

1. Öffne die Release-Seite des Projekts:
   <https://github.com/tobuff/vlowstate/releases>.
2. Lade die Datei `vlowstate-v1.0.0.apk` und die zugehörige
   `.sha256`-Prüfsumme herunter.
3. Optional die Prüfsumme vergleichen:
   `sha256sum -c vlowstate-v1.0.0.apk.sha256`.
4. Öffne die APK auf dem Android-Gerät und bestätige die Installation aus
   unbekannten Quellen für die verwendete Datei-/Browser-App.
5. Starte Vlowstate, füge deinen VRM Access Token ein und prüfe ihn. Wähle
   anschließend deine Anlage aus.

Die App benötigt keine Google-Play-Dienste.

## Signatur und Updates

- Die GitHub-Release-APK ist mit dem langfristigen Vlowstate-Release-Schlüssel
  signiert. Der SHA-256-Zertifikatsfingerprint ist in
  [`docs/release-signing.md`](release-signing.md) dokumentiert.
- **Wichtig für F-Droid:** Falls F-Droid die App später mit einem eigenen
  Schlüssel signiert, ist kein In-place-Update über die GitHub-Version
  möglich, weil Android unterschiedliche Signaturen ablehnt. Vor einem
  Wechsel muss die bisherige App deinstalliert werden; dabei können lokale
  App-Daten (Token, Einstellungen, Cache) verloren gehen. Details stehen in
  [`docs/release-signing.md`](release-signing.md).
- Ein Update einer älteren Version mit derselben Signatur ist durch einfaches
  Installieren der neuen APK möglich; die lokalen Daten bleiben erhalten.
- Die F-Droid-Vorbereitung (Metadaten, Rezeptvorlage, reproduzierbarer Build)
  ist abgeschlossen; eine Einreichung ins offizielle F-Droid-Hauptrepository
  ist noch nicht erfolgt und ohne Ausnahme erst nach sechs Monaten öffentlicher
  Entwicklung (ab 16. Juni 2027) möglich. Die Aufnahme entscheidet F-Droid;
  Details in [`docs/f-droid-einreichung.md`](f-droid-einreichung.md).

## Erste Schritte

1. **Token einrichten:** Token im VRM-Portal erstellen, in Vlowstate einfügen
   und „Token prüfen und speichern“ wählen. Der Token wird verschlüsselt auf
   dem Gerät gespeichert.
2. **Anlage wählen:** Die App listet alle mit dem Token zugänglichen Anlagen.
   Die Auswahl wird als Standardanlage gespeichert.
3. **Dashboard:** Zeigt Batterie-Ladezustand, PV-Leistung, Verbrauch und
   Netzleistung als ereignisgesteuerte Live-Werte. Solange keine aktuellen
   Werte vorliegen oder die Verbindung aufgebaut/wiederhergestellt wird,
   erscheint „Verbinde …“; vorhandene ältere Werte bleiben darunter sichtbar.
4. **Widgets:** Battery, Solar und Energy Overview können zum Homescreen
   hinzugefügt und optional fest einer Anlage zugeordnet werden. Sie werden
   über WorkManager etwa alle 15 Minuten aktualisiert (Android-Energiesparen
   kann Ausführungen verzögern).
5. **Einstellungen:** Sprache (Deutsch/Englisch), Darstellung
   (System/Hell/Dunkel), Anlagen-/Tokenverwaltung sowie Lizenz- und
   Datenschutzinformationen.

## Deinstallation

Beim Deinstallieren entfernt Android alle lokalen App-Daten, einschließlich
des verschlüsselten Tokens und der Caches. Der Token kann zusätzlich im
VRM-Portal widerrufen werden.
