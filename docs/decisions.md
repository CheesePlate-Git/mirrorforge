# Entscheidungen & Rahmenbedingungen

Neueste Einträge oben.

## 2026-11-20 (Phase 1 auf Kinetic)

- **Mirror aufgesetzt:** komplettes Survival-Backup per SFTP hochgeladen (der
  Web-Upload ist auf 5 GB begrenzt), nur MirrorLink entfernt und MirrorForge
  hinzugefügt. Alle Configs bleiben wie auf Survival.
- **Verbindung:** Beide Server laufen auf derselben Kinetic-Maschine. Über die
  öffentliche IP gibt es ein Timeout, über die interne Adresse des Mirrors
  (172.18.0.x) klappt es. MirrorForge zeigt diese Adresse in `/mirror status`.
- **Ergebnis:** Chunks kommen an und werden eingespielt. Was auf dem Mirror
  geladen ist (Spieler in der Nähe, Chunk-Loader), wartet, bis es entladen ist.

## 2026-11-20 (Phase 1 gebaut)

- **Aufbau:** Gradle-Projekt mit `core` (Protokoll, ohne Minecraft), `mirrorlink`
  (Survival) und `mirrorforge` (Mirror). Mojang-Mappings, Loom 1.19.3, Java 21,
  wie bei den anderen Mods.
- **Erfassen:** Mixin auf `IOWorker.store`. Darüber laufen alle Chunk- und
  Entity-Speicherungen. Die Outbox speichert nur Positionen; gesendet wird
  immer der neueste gespeicherte Stand.
- **POI-Daten** (Arbeitsplätze von Dorfbewohnern usw.) werden nicht gesynct,
  weil Minecraft sie beim Laden selbst prüft und neu aufbaut.
- **Einspielen:** nur in nicht geladene Chunks, über Minecrafts eigenen
  IOWorker. Ein Timer statt Tick-Events, weil ein leerer Server seit 1.21.2
  seine Ticks pausiert.
- **Spawn-Chunks** gibt es seit 1.21.9 nicht mehr, sie blockieren also nichts.
- **Reihenfolge Backup:** erst MirrorLink installieren, dann Backup. MirrorLink
  sammelt ab Installation, auch ohne Verbindung.

## 2026-11-18 (Panel eingestellt)

- Survival heißt im Panel „GulaschFriteuse“ (8c7d1e3f), der Mirror „Mirror CMP“
  (cbddb00e). Den Server „Hyperbel season 2“ betrifft das Projekt nicht.
- Tatsächlicher Split: Survival 6 GB / 400 % CPU / ~38,6 GB, Mirror 2 GB /
  200 % CPU / 20 GB.
- Startup-Flags: beide über den Flag Builder auf „Paper / Aikar G1“, Survival
  Xms/Xmx 5 GB, Mirror 1,5 GB, jeweils `nogui`. Das Custom-Preset des Mirrors
  ließ sich vorher nicht speichern, erst der Flag Builder hat es repariert.
- Wird erst nach einem Neustart aktiv.

## 2026-11-18 (offene Punkte geklärt)

- **Split:** Neben RAM sind auch CPU (600 % = 6 Kerne) und Speicher (60 GB)
  aufteilbar. Aufteilung: Survival 450 % CPU / 35 GB, Mirror 150 % CPU / 25 GB.
  Damit bremst der Mirror die Farmen auf Survival nicht.
- **Ausgehende Verbindung:** sollte funktionieren, die Test-Mod in Phase 1
  bestätigt es.
- **Litematica 1.21.10:** läuft bei allen Spielern, also geklärt.
- **Noch offen:** genaue DataVersion für 1.21.10 (prüfe ich beim Bau des
  Writers).

## 2026-11-18

- **Hosting:** Ein 8-GB-Plan bei Kinetic Hosting wird gesplittet, statt einen
  zweiten Plan zu kaufen.
  - Survival: 6 GB gesamt, davon 5 GB für Minecraft (Heap), 1 GB Puffer für Java
  - Mirror: 2 GB gesamt, davon 1,5 GB für Minecraft, 0,5 GB Puffer für Java
  - Survival muss weiterhin große Farmen laufen lassen können.
  - Offen: Teilt Kinetic beim Split auch CPU und Speicherplatz auf?
- **Sync:** Ein Zusatz-Port lässt sich im Kinetic-Panel öffnen (Nummer zufällig).
  Deshalb ist der direkte Chunk-Sync (Survival → Mirror) der Hauptweg. SFTP ist
  nur noch Fallback (Phase 6). Der erste Klon kommt aus einem Panel-Backup.
  - Offen: Darf Survival ausgehend den Mirror erreichen? Das prüft eine Test-Mod
    ganz am Anfang von Phase 1.
- **Sicherheit:** Daten fließen nur von Survival zum Mirror. Chunks in
  Projekt-Zonen werden nicht überschrieben, nur die Basis wird aktualisiert.

## 2026-11-17

- **Version:** Minecraft 1.21.10, Fabric, auf beiden Servern.
- **Welt:** ca. 10 GB.
- **Client-Mod:** Spieler dürfen eine Client-Mod installieren. Sie kann später
  ein Modul der geplanten All-in-one-Client-Mod werden.
- **Offen:** Gibt es Litematica für 1.21.10? Vor Phase 3 prüfen.
