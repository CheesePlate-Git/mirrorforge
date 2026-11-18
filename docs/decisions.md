# Entscheidungen & Rahmenbedingungen

Neueste Einträge oben.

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
