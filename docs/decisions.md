# Decisions & constraints

Newest entries first.

## 2026-11-20 (Phase 1 on Kinetic, release 0.1.0)

- **Mirror set up:** the complete survival server backup was uploaded via SFTP
  (the web upload is limited to 5 GB). Only MirrorLink was removed and
  MirrorForge added; all configs stay as on survival.
- **Connection:** Both servers run on the same Kinetic machine. The public IP
  times out; the mirror's internal address (172.18.0.x) works. MirrorForge shows
  that address in `/mirror status`.
- **Result:** Chunks arrive and are applied. Anything loaded on the mirror
  (players nearby, chunk loaders) waits until it unloads.
- **Language:** The whole repository (docs, code, commits) is in English.
- **Release:** MirrorLink and MirrorForge 0.1.0 published as a GitHub release.

## 2026-11-20 (Phase 1 built)

- **Structure:** Gradle project with `core` (protocol, no Minecraft),
  `mirrorlink` (survival) and `mirrorforge` (mirror). Mojang mappings,
  Loom 1.19.3, Java 21, like the other mods.
- **Capturing:** Mixin on `IOWorker.store`. All chunk and entity saves go
  through it. The outbox only stores positions; the latest saved state is always
  what gets sent.
- **POI data** (villager workstations etc.) is not synced, because Minecraft
  validates and rebuilds it on load.
- **Applying:** only into unloaded chunks, through Minecraft's own IOWorker. A
  timer instead of tick events, because an empty server pauses its ticks since
  1.21.2.
- **Spawn chunks** no longer exist since 1.21.9, so they block nothing.
- **Backup order:** install MirrorLink first, then make the backup. MirrorLink
  collects from installation on, even without a connection.

## 2026-11-18 (panel configured)

- Survival is called "GulaschFriteuse" (8c7d1e3f) in the panel, the mirror
  "Mirror CMP" (cbddb00e). The server "Hyperbel season 2" is not part of the
  project.
- Actual split: survival 6 GB / 400 % CPU / ~38.6 GB, mirror 2 GB / 200 % CPU /
  20 GB.
- Startup flags: both via the Flag Builder on "Paper / Aikar G1", survival
  Xms/Xmx 5 GB, mirror 1.5 GB, each with `nogui`. The mirror's custom preset
  could not be saved before; the Flag Builder fixed it.
- Takes effect only after a restart.

## 2026-11-18 (open points settled)

- **Split:** Besides RAM, CPU (600 % = 6 cores) and disk (60 GB) can be divided
  too. Planned: survival 450 % CPU / 35 GB, mirror 150 % CPU / 25 GB, so the
  mirror does not slow down the farms on survival.
- **Outgoing connection:** should work; Phase 1 confirms it.
- **Litematica 1.21.10:** runs for all players, settled.
- **Still open:** exact DataVersion for 1.21.10 (checked when building the
  writer).

## 2026-11-18

- **Hosting:** One 8 GB plan at Kinetic Hosting is split instead of buying a
  second plan.
  - Survival: 6 GB total, 5 GB for Minecraft (heap), 1 GB headroom for Java
  - Mirror: 2 GB total, 1.5 GB for Minecraft, 0.5 GB headroom for Java
  - Survival must still be able to run large farms.
- **Sync:** An extra port can be opened in the Kinetic panel (random number).
  So the direct chunk sync (survival → mirror) is the main path. SFTP is only a
  fallback (Phase 6). The first clone comes from a panel backup.
- **Safety:** Data only flows from survival to the mirror. Chunks in project
  zones are not overwritten; only the base is updated.

## 2026-11-17

- **Version:** Minecraft 1.21.10, Fabric, on both servers.
- **World:** about 10 GB.
- **Client mod:** Players may install a client mod. It may later become a module
  of the planned all-in-one client mod.
- **Open:** Is there a Litematica for 1.21.10? Check before Phase 3.
