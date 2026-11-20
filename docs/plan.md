# MirrorForge – Project plan

A creative mirror of the survival server for testing. Builds are saved
automatically as Litematica schematics, already placed at the right position on
survival, and can be shared with other players.

> Status: 2026-11-20 · Phase 1 (chunk sync) released as 0.1.0, running on Kinetic

## Constraints

| | |
|---|---|
| **Version** | Minecraft 1.21.10, Fabric on both servers |
| **Hosting** | Kinetic Hosting, 8 GB plan split: survival 6 GB / 400 % CPU / ~38.6 GB, mirror 2 GB / 200 % CPU / 20 GB |
| **World size** | about 10 GB, so deltas instead of full copies |
| **Extra port** | works (the number is assigned randomly) |
| **Client mod** | allowed, used for placement and sharing |

## Contents

1. [Overview](#1-overview)
2. [Architecture](#2-architecture)
3. [Part 1: Mirror & sync](#3-part-1-mirror--sync)
4. [Part 2: Automatic schematics](#4-part-2-automatic-schematics)
5. [Part 3: Sharing](#5-part-3-sharing)
6. [Commands](#6-commands)
7. [Code layout](#7-code-layout)
8. [Roadmap](#8-roadmap)
9. [Risks & open points](#9-risks--open-points)

---

## 1. Overview

The project has three parts that build on each other:

1. **Mirror & sync:** A second server holds a copy of the survival world in
   creative mode. Changes on survival keep flowing over, never the other way.
2. **Automatic schematics:** What you build on the mirror is saved as a
   `.litematic`, together with its world coordinates. Since the mirror has the
   same coordinates as survival, the schematic lands in the right spot on
   survival right away.
3. **Sharing:** Finished builds go into a library. Other players can browse and
   download them in game, on both servers.

All text players see (commands, menus, messages) is in English.

## 2. Architecture

There are three mods and a library that lives on the mirror.

```mermaid
flowchart LR
    subgraph S["Kinetic split · Survival · 6 GB"]
        ML["MirrorLink (server mod)<br/>tracks changed chunks<br/>sends them to the mirror<br/>relays the library"]
    end
    subgraph M["Kinetic split · Mirror (creative) · 2 GB"]
        MF["MirrorForge (server mod)<br/>applies chunks<br/>project zones, schematic export<br/>stores the library"]
    end
    C["MirrorForge Client (client mod)<br/>library, download<br/>auto-placement in Litematica"]

    ML -- "chunks over the extra port" --> MF
    MF -- "library" --> ML
    C --- ML
    C --- MF
```

The client mod may later become a module of the all-in-one client mod.

> **Ground rule:** Data only flows from survival to the mirror. MirrorLink has
> no feature that changes blocks on survival, so a bug on the mirror cannot
> damage the survival world.

### Server split (8 GB)

Instead of buying a second plan, the existing 8 GB plan at Kinetic is split into
two servers. Survival gets most of it, because large farms keep running there.

The split can divide RAM, CPU (600 % = 6 cores) and disk space (60 GB).

| Server | Total RAM | Minecraft can use | Available to Java | CPU | Disk |
|---|---|---|---|---|---|
| **Survival** ("GulaschFriteuse") | 6 GB | **5 GB** | 1 GB | **400 %** | **~38.6 GB** |
| **Mirror** ("Mirror CMP") | 2 GB | **1.5 GB** | 0.5 GB | 200 % | 20 GB |

This is how the panel is set up (as of 2026-11-18), both servers with Aikar's
flags from the Flag Builder. The plan was 450/150 % CPU and 35/25 GB, but the
actual split works too: 20 GB is enough for the mirror as long as the first
clone does not sit there as archive and unpacked at the same time.

- **CPU:** Farms mostly need CPU. Minecraft runs the game world on one core;
  the other cores handle chunk loading, the garbage collector, networking and
  MirrorLink's compression. The mirror gets by with 1.5 cores as long as only a
  few players build there.
- **Survival disk:** 10 GB world plus room to grow, logs and local backups.
- **Mirror disk:** 10 GB cloned world. During the first clone the backup archive
  and the unpacked world briefly coexist, so about 15–20 GB. The base and the
  library are small.

- **Minecraft can use** is the Java heap: chunks, entities, farms. If it is too
  small, the server lags or reports "OutOfMemoryError".
- **Available to Java** is headroom for Java itself (threads, networking,
  garbage collector). If it is too small, the host kills the server without an
  error message.
- Survival now gets 5 GB for Minecraft instead of 2 GB. Beyond that, farms
  mostly need CPU; more RAM barely helps with lag.
- The mirror runs with `view-distance` 6–8 and `simulation-distance` 4–6. For
  longer rate tests of big farms the split can be shifted to 5/3 for a while.
- Both servers run on the same machine (confirmed). That makes the sync fast.
- Startup flags: Aikar's flags on both servers. On survival also Lithium
  (faster game logic, farms behave like vanilla) and FerriteCore (saves RAM).

| Symptom | Cause | Fix |
|---|---|---|
| Server dies without a message ("killed") | Headroom too small | Move 0.25 GB from "Minecraft can use" to "Available to Java" |
| "OutOfMemoryError" or long lag spikes | Heap too small | Mirror: lower the view distance. Survival: change the split to 6.5/1.5 |

## 3. Part 1: Mirror & sync

### First clone

- Download a backup of the survival server from the Kinetic panel and upload it
  to the mirror (about 10 GB, once). The web upload is limited to 5 GB, so use
  SFTP.
- The mirror uses the same seed and all three dimensions.
- When cloning, MirrorForge records the starting state as the **base**. The
  delta export needs it later.

### Ongoing sync over the extra port

1. Open an extra port in the mirror's Kinetic panel and put the number into both
   configs.
2. MirrorLink on survival opens the connection itself, so survival needs no port
   of its own.
3. Whenever Minecraft saves a chunk on survival, MirrorLink takes exactly that
   data and sends it compressed to the mirror. Only what actually changed is
   sent. Compression runs on its own thread so farms do not lag.
4. If the mirror is unreachable, MirrorLink collects the changed chunks and
   sends them later.

**When it syncs** (configurable): almost live on every save, on a schedule
(e.g. hourly), or only on command.

### Connection security

- Both configs share a secret key, and every message is signed with it.
- Anyone who finds the open port but does not know the key is rejected.
- The mirror only accepts chunk data and cannot send commands to survival.

### Rules for applying

| Situation on the mirror | What happens to the incoming chunk |
|---|---|
| Normal chunk, not loaded | Written straight into the world. |
| A player is standing there | Waits until the chunk is unloaded, then it is applied. |
| Chunk lies in a project zone | **Not** written into the world, so your build stays. Only the base is updated. |

### Creative profile of the mirror

- Creative mode for everyone, its own whitelist and op list.
- Game rules for testing: no mob spawning, fixed daytime, no weather (each can
  be turned off).
- Player inventories from survival are not copied.
- Resources: few players, no mobs, so the 2 GB from the split are enough.
- When nobody is building, the mirror can be stopped. Survival collects the
  changed chunks and sends them once the mirror is back.

> **Fallback:** If the direct connection ever fails, the mirror can also fetch
> changed region files from survival over SFTP. That is coarser (whole region
> files instead of single chunks) but needs no port. It is planned as a later
> option and not built first.

## 4. Part 2: Automatic schematics

### Project zones

- You create a zone, e.g. with `/project create iron-farm` and two corners (via
  a wand item or a command).
- A zone is also a protected area: the sync does not overwrite anything there.
- Later, optionally: the mod suggests zones by itself where many block changes
  pile up. A suggestion only becomes a zone once confirmed.

### Export

- A custom writer produces real `.litematic` files in the format Litematica
  expects for 1.21.10.
- Content: blocks, optionally block entities (chests, signs, spawner settings)
  and entities (item frames, armor stands).
- When to export: on command, automatically at fixed intervals, or when leaving
  the zone.
- Every export becomes a new version (`v1`, `v2`, …); older states stay
  available.

### Correct position on survival

A Litematica file does not store where in the world it belongs. So there are two
parts:

- A **sidecar file** for every export with world, dimension, origin
  coordinates (e.g. `X 1024 · Y 64 · Z −512`), size, author and version. The
  coordinates are also put into the schematic's description.
- The **client mod** reads it and automatically creates the placement at
  exactly that spot in Litematica. You load the build, and it already sits at
  the right place on survival.
- Without the client mod, the chat shows the coordinates and you place it by
  hand.

### Delta export

Normally everything inside the zone ends up in the schematic, including grass,
stone and trees that were already there. The delta export compares every block
with the survival base and only includes differences.

| Block in the zone | In the delta export? |
|---|---|
| Same as on survival | No, stays empty |
| Newly placed or replaced | Yes |
| Removed (was stone, now air) | Yes, as "air goes here" (can be turned off) |

Result: the material list only shows what you really need to gather. On
survival, Litematica only shows what is left to do, and files are smaller.

**Example:** You build a farm into a hill and dig part of it away. The normal
export contains the whole hill; the delta export only the farm and the spots
that need to be dug out.

Because the sync keeps the base up to date inside project zones too, the
comparison stays correct even if someone has built nearby on survival in the
meantime.

## 5. Part 3: Sharing

- **Storage:** The library lives on the mirror. MirrorLink relays it to survival
  over the same connection, so you can reach it from both servers.
- **Entries:** name, author, description, tags, size, material list, preview
  image, version and coordinates.
- **Visibility:** private, specific players or groups, or public.
- **Download:** The client mod downloads the file in pieces over a Fabric
  network channel straight into the Litematica folder and places it at the
  right spot.
- **Limits:** maximum size per file and storage per player. Admins can hide or
  delete entries.
- **Later, optionally:** a small website with download links for people without
  the client mod.

## 6. Commands

First draft; names may still change.

| Command | Server | What it does |
|---|---|---|
| `/mirror status` | both | Connection, last sync, waiting chunks |
| `/mirror sync` | survival | Trigger a sync now |
| `/mirror pause` / `resume` | both | Pause or resume sending (survival) or applying (mirror) |
| `/project create <name>` | mirror | Create a zone from the current selection |
| `/project list` | mirror | Show your zones |
| `/project export <name> [--delta]` | mirror | Create a schematic, optionally as a delta |
| `/project delete <name>` | mirror | Remove a zone (the build stays) |
| `/share <name> <player\|group\|public>` | both | Share a build |
| `/unshare <name> [player]` | both | Revoke sharing |
| `/library` | both | Open the library (as a menu with the client mod) |

## 7. Code layout

One Gradle project in Java with several modules, so shared code exists only
once:

```
mirrorforge/
├─ core/            shared: protocol, signing (later: schematic writer, block diff)
├─ mirrorlink/      server mod for survival (capture and send chunks)
├─ mirrorforge/     server mod for the mirror (receive, zones, export, library)
└─ client/          client mod (library menu, download, auto-placement) – not yet
```

## 8. Roadmap

Every phase ends with something usable.

### Phase 0 – Set up the mirror
- ✅ 8 GB plan split: survival 6 GB (5/1), 400 % CPU, ~38.6 GB; mirror 2 GB
  (1.5/0.5), 200 % CPU, 20 GB; both with Aikar's flags
- ✅ Extra port opened on the mirror
- ✅ First clone from a panel backup (uploaded via SFTP)
- Creative profile on the mirror (game mode, game rules)

**Done when:** You can play in creative mode on the mirror in a copy of the
survival world.

### Phase 1 – Connection & chunk sync
- ✅ MirrorLink: capture changed chunks and entities, send them signed, outbox
  survives restarts
- ✅ MirrorForge: receive, inbox, apply only into unloaded chunks
- ✅ `/mirror status`, `sync`, `pause`, `resume`
- ✅ Tested locally with two Fabric servers, guide in
  [`setup-phase1.md`](setup-phase1.md)
- ✅ Tested on the real Kinetic servers. Connects via the mirror's internal
  address, because the public IP does not work between the two servers
- ✅ Released as 0.1.0

**Done when:** A block mined on survival is gone on the mirror shortly after.

### Phase 2 – Project zones & export
- Create zones that protect against the sync
- Schematic writer plus sidecar file with coordinates, versions

**Done when:** An exported file loads in Litematica and shows the same as the
build on the mirror.

### Phase 3 – Auto-placement
- Client mod reads the sidecar file and creates the placement in Litematica

**Done when:** The build appears in the right spot on survival without any
manual steps.

### Phase 4 – Delta export
- Compare with the base, export only differences
- Option for "air goes here"

**Done when:** The material list only contains the really new blocks.

### Phase 5 – Sharing
- Library on the mirror, access from both servers
- `/share`, `/library`, menu in the client mod, permissions and limits

**Done when:** Another player finds your build on survival, downloads it and
sees it in the right spot.

### Phase 6 – Extras
- SFTP fallback for the sync
- Automatic zone suggestions
- Website for the library

Optional, as needed.

## 9. Risks & open points

| Point | Status | What we do |
|---|---|---|
| Extra port on Kinetic | ✅ settled | Works. The number is random and goes into the config. |
| Does the split also divide CPU and disk? | ✅ settled | Yes: RAM, CPU (600 %) and 60 GB disk can be divided. See server split. The mirror does not slow down survival. |
| 2 GB on the mirror is tight | 📋 planned | Small view distance, no mobs. For big farm tests shift the split to 5/3 for a while. |
| Outgoing connection from survival to the mirror | ✅ settled | Works via the mirror's internal address (e.g. 172.18.0.x), not via the public IP. |
| Chunk loaders on the mirror | 👀 watching | Permanently loaded chunks (forceload, portal loaders) are never applied. Turn loaders off on the mirror if needed. |
| Litematica for 1.21.10 | ✅ settled | Runs for all players on 1.21.10. Auto-placement is built against exactly that version. |
| Exact file format (DataVersion) | ❓ open | Look it up when building the writer for 1.21.10 and compare with real Litematica files. |
| Sync overwrites creative builds | 📋 planned | Project zones are protected; loaded chunks are only applied after unloading. Until Phase 2, use `/mirror pause` on the mirror while building. |
| World size | 📋 planned | One full clone at the start, deltas afterwards. |
| Future Minecraft updates | 👀 watching | Both servers and all clients must be on the same version. Update the mods with every Minecraft update. |

---

MirrorForge is a working title.
