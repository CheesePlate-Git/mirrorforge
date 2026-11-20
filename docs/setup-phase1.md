# Einrichtung Phase 1: Chunk-Sync Survival → Mirror

Stand: 20.11.2026 · MirrorForge 0.1.0 · Minecraft 1.21.10 · Fabric

## Was Phase 1 kann

- **MirrorLink** (auf Survival, „GulaschFriteuse“) merkt sich jeden Chunk, den Minecraft
  speichert, und schickt ihn an den Mirror. Das gilt für Blöcke und Entities
  (Rüstungsständer, Item-Frames, Tiere usw.).
- **MirrorForge** (auf dem Mirror, „Mirror CMP“) nimmt die Chunks an, legt sie im
  Eingangskorb ab und spielt sie in die Welt ein.
- Ist der Mirror aus, sammelt Survival die Änderungen und schickt sie nach. Das gilt
  auch über Neustarts hinweg.

**Wichtig in Phase 1:** Es gibt noch keine Projekt-Zonen. Ändert sich auf Survival
ein Chunk, überschreibt er den Chunk auf dem Mirror, auch wenn du dort gerade etwas
gebaut hast. Wenn du in Ruhe testen willst, halte das Einspielen auf dem Mirror mit
`/mirror pause` an. Mit `/mirror resume` geht es weiter, verloren geht nichts.

## Dateien

Nach `./gradlew build` liegen die Mods hier:

| Server | Datei | Zusätzlich nötig |
|---|---|---|
| Survival | `mirrorlink/build/libs/mirrorlink-0.1.0.jar` | Fabric API |
| Mirror | `mirrorforge/build/libs/mirrorforge-0.1.0.jar` | Fabric API |

Auf jeden Server gehört nur die eigene Mod. Beide zusammen auf einem Server
verweigern den Start.

## Reihenfolge (wichtig für eine vollständige Kopie)

MirrorLink sammelt Änderungen ab dem Moment, in dem es auf Survival läuft, auch
wenn der Mirror noch gar nicht eingerichtet ist. Deshalb:

1. **Zuerst MirrorLink auf Survival installieren** und den Server neu starten.
2. **Danach das Backup** von Survival machen und auf den Mirror hochladen.

So fehlt nichts: Was sich nach dem Backup ändert, liegt bereits in der Outbox.

Falls das Backup schon vorher gemacht wurde: Alles, was auf Survival zwischen
Backup und Installation von MirrorLink geändert wurde, fehlt auf dem Mirror.
Wenn das wichtig ist, mach das Backup nach der Installation einfach noch einmal.

## Mirror einrichten („Mirror CMP“)

1. Welt aus dem Backup hochladen (Ordner `world/`).
2. `fabric-api` und `mirrorforge-0.1.0.jar` in `mods/` legen.
3. Im Kinetic-Panel unter **Network → Network & Ports** auf **Open Port** klicken
   und die neue Portnummer notieren.
4. Server einmal starten. Dabei entsteht `config/mirrorforge.json` mit einem neuen
   geheimen Schlüssel.
5. In `config/mirrorforge.json` bei `listenPort` die Portnummer aus Schritt 3
   eintragen:

   ```json
   {
     "listenPort": 25601,
     "bindAddress": "0.0.0.0",
     "secret": "…wird automatisch erzeugt…",
     "applyChanges": true
   }
   ```

6. Server neu starten. In der Konsole sollte stehen:
   `MirrorForge is waiting for MirrorLink on port …`

## Survival einrichten („GulaschFriteuse“)

1. `fabric-api` und `mirrorlink-0.1.0.jar` in `mods/` legen und den Server starten.
   Dabei entsteht `config/mirrorlink.json`.
2. Ausfüllen:

   ```json
   {
     "host": "172.18.0.x",
     "port": 25683,
     "secret": "derselbe Schlüssel wie in mirrorforge.json",
     "enabled": true
   }
   ```

   - `host`: die **interne Adresse** des Mirrors. Sie steht auf dem Mirror unter
     `/mirror status` („Internal addresses“) und beim Start im Log. Die öffentliche
     IP aus dem Panel funktioniert auf Kinetic nicht, weil beide Server auf derselben
     Maschine laufen und sich darüber nicht erreichen („Connect timed out“).
   - `port`: der zusätzliche Port aus „Mirror einrichten“, Schritt 3, **nicht** der Minecraft-Port
   - `secret`: aus `config/mirrorforge.json` auf dem Mirror kopieren
3. Server neu starten. In der Konsole sollte stehen:
   `Connected to mirror at …`

## Befehle (OP-Level 3)

| Befehl | Server | Was er macht |
|---|---|---|
| `/mirror status` | beide | Verbindung, gesendete/eingespielte Chunks, Warteschlangen |
| `/mirror sync` | Survival | Speichert die Welt sofort, damit alle Änderungen rausgehen |
| `/mirror pause` / `resume` | Survival | Senden anhalten/fortsetzen (Änderungen werden weiter gesammelt) |
| `/mirror pause` / `resume` | Mirror | Einspielen anhalten/fortsetzen (Chunks werden weiter angenommen) |

## Gut zu wissen

- **Wann Änderungen rübergehen:** Wenn Minecraft auf Survival speichert, also beim
  Autosave alle 5 Minuten, beim Entladen von Chunks oder sofort mit `/mirror sync`.
- **Chunks mit Spielern auf dem Mirror** werden erst eingespielt, wenn dort niemand
  mehr ist, sonst würde die geladene Version sie wieder überschreiben. `/mirror status`
  zeigt an, wie viele Chunks deshalb warten. Dasselbe gilt für Chunks, die auf dem
  Mirror per `/forceload` geladen sind.
- **Leerer Mirror:** Ein leerer Server pausiert nach 60 Sekunden. MirrorForge spielt
  trotzdem weiter ein. Nur Chunks, die im Moment der Pause noch geladen waren, warten,
  bis wieder jemand online ist.
- **Sicherheit:** Ohne den richtigen Schlüssel wird jede Verbindung abgelehnt. Nach
  5 Fehlversuchen wird die IP für 10 Minuten gesperrt. Der Mirror kann Survival
  keine Befehle schicken.
- **Daten auf der Festplatte:** Survival führt seine Outbox in `world/mirrorlink/outbox.txt`,
  der Mirror seinen Eingangskorb in `world/mirrorforge/inbox/`. Beide nicht von Hand
  löschen, solange noch etwas drinsteht.

## Getestet

Lokal mit zwei echten Fabric-Servern (1.21.10, Fabric API 0.138.4):

- Block- und Entity-Änderungen kommen an (Diamantblock, benannter Rüstungsständer).
- Mirror aus: 50 Chunks bleiben in der Outbox, auch über einen Survival-Neustart, und
  werden nach dem Mirror-Start nachgeschickt.
- Pausierter, leerer Mirror spielt trotzdem ein (754 Chunks).
- Geladene Chunks warten im Eingangskorb, überstehen einen Mirror-Neustart und werden
  danach eingespielt.
- Falscher Schlüssel, falsche Minecraft-Version, manipulierte Nachrichten und ein
  fremder Dienst auf dem Port werden abgewiesen (Unit-Tests).

Auf Kinetic (2026-11-20): Die Verbindung zwischen GulaschFriteuse und Mirror CMP
läuft über die interne Adresse, Chunks kommen an und werden eingespielt.
