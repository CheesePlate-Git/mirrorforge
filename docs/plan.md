# MirrorForge – Project plan

A creative mirror of the survival server for testing. Builds are saved
automatically as Litematica schematics, already placed at the right position on
survival, and can be shared with other players.

> Status: 2026-11-21 · Phases 0–5 built (0.2.0); Phase 1 runs on Kinetic, 2–5 tested locally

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
    C["Mirrormatica (client mod)<br/>library, download<br/>auto-placement in Litematica"]

    ML -- "chunks over the extra port" --> MF
    MF -- "library" --> ML
    C --- ML
    C --- MF
```

The client mod is called **Mirrormatica**. It may later become a module of the all-in-one client mod.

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

> **No SFTP fallback:** The direct connection works on Kinetic, so the earlier
> idea of fetching region files over SFTP is dropped.

## 4. Part 2: Automatic schematics

### Project zones

- You create a zone from a Litematica area selection in the menu (K → My
  zones), or with `/project create iron-farm` and two corners. Boxes of the
  selection become sub-schematics (build steps).
- A zone is also protected: the sync does not overwrite anything there.
- **Protected areas** (0.3.0) only keep the sync out (whole chunks, full
  height), without parts or exports.
- The mod also suggests zones by itself where many block changes pile up
  (Phase 6). A suggestion only becomes a zone once confirmed.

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

A Litematica file does not store where in the world it belongs. MirrorForge
adds that information without creating any extra visible files:

- **Inside the `.litematic` itself:** the export writes an extra NBT tag
  `MirrorForge` into the file with dimension, origin coordinates
  (e.g. `X 1024 · Y 64 · Z −512`), parts and build order, author, project and
  version. Litematica ignores unknown tags, so the file stays a completely
  normal schematic. The info travels with the file when it is shared.
- **In the description:** the coordinates are also written into the
  schematic's description, readable in Litematica's menu even without the mod.
- **Client index as backup:** Litematica drops unknown tags when it saves a
  file again (e.g. after editing it in game). So the client mod also keeps a
  small index in `config/mirrorforge/placements.json` (in the `.minecraft`
  folder, not in `schematics/`), keyed by the file's hash. Placement state such
  as the current build step lives there too.
- **Folder:** saved downloads go to `schematics/MirrorForge/<project>/`, files
  that are only shown to `schematics/MirrorForge/temp/`, and the deltas Show
  fetches to `schematics/MirrorForge/Delta/`, so they do not clutter your own
  schematic folders.
- **No sidecar `.txt`/`.json` files** next to the schematics.
- The **client mod** reads the tag and automatically creates the placement at
  exactly that spot in Litematica. You load the build, and it already sits at
  the right place on survival.
- Without the client mod, the chat shows the coordinates and you place it by
  hand.

### Sub-schematics

Big builds are rarely built on survival in one go. A zone can therefore be split
into **sub-schematics**: named parts such as `foundation`, `redstone`,
`killing-chamber` or `decoration`.

- **Defining parts:** inside a zone you mark areas as parts
  (`/project part add <zone> <name>` with a selection). Parts may overlap and do
  not have to cover the whole zone. A quick option splits by height
  (`/project part layers <zone> <every n blocks>`).
- **In the file:** Litematica natively supports several regions in one
  `.litematic`. Each part becomes such a region, so one file holds the whole
  build, and the parts can still be shown, hidden or placed individually in
  Litematica.
- **Separate files on request:** `/project export <zone> --parts` additionally
  writes one file per part, each with its own coordinates in its `MirrorForge`
  tag.
  Useful for sharing only the redstone of a farm, for example.
- **Order:** parts get a build order (`1 foundation`, `2 redstone`, …). The
  client mod can then show only the current step on survival and move to the
  next one when it is finished.
- **Material lists** exist per part, so you can gather materials step by step.
- Parts work with the normal and the delta export.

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

### Library menu (`/library`)

`/library` (or a key bind) opens a menu on the client that shows everything the
server has, in one place. The server only sends the data; the menu itself is
part of the client mod.

| Tab | Shows | Actions |
|---|---|---|
| **Library** | All builds you may see (public, shared with you, your own), with search, tags, author, size, preview image | Download & place, show material list, share, delete (own) |
| **Placements** | All shared placements on this server, i.e. what Syncmatica showed: name, owner, dimension, distance to you | Load/unload in Litematica, show in world, move/remove (owner or admin), share your own |
| **My projects** | Your zones on the mirror with their exports, versions and parts | Export, export as delta, share, open a version |

- **Same menu on both servers.** On survival the library comes from the mirror
  via MirrorLink; the placements are those of the server you are on.
- **Live updates:** if someone shares or moves a placement while the menu is
  open, it updates right away.
- **Without the client mod:** `/library` prints a short list in chat with
  clickable entries (coordinates, author), so nobody is locked out.

### Shared placements (replaces Syncmatica)

Survival currently runs Syncmatica, which shares Litematica placements between
all players on a server. MirrorForge takes over that job, so Syncmatica can be
removed afterwards.

- **What it does:** A player shares a placement (file plus position, rotation,
  mirror). Everyone with the client mod sees it in Litematica at the same spot
  and downloads the file automatically. Moving, rotating or removing it updates
  it for everyone, with the owner and admins allowed to change it.
- **Works on its own:** It runs over MirrorLink on survival and MirrorForge on
  the mirror; it does not need Syncmatica on the server or the client.
- **Works next to Syncmatica:** As long as Syncmatica is still installed, both
  use separate network channels and do not get in each other's way. The client
  mod warns if Syncmatica's client part is also active, so placements do not
  show up twice.
- **Import:** On first start, MirrorLink imports the existing Syncmatica
  placements (`world/syncmatica/placements.json` plus the files in
  `syncmatics/`), so nothing is lost when switching. Today that is 2 active
  placements and 81 stored files.
- **Plus MirrorForge features:** shared placements keep parts and build order,
  and delta exports and library downloads can be shared the same way.
- **Without the client mod:** players see nothing, like with Syncmatica. They
  can still get coordinates in chat.

## 6. Commands

First draft; names may still change.

| Command | Server | What it does |
|---|---|---|
| `/mirror status` | both | Connection, last sync, waiting chunks |
| `/mirror sync` | survival | Trigger a sync now |
| `/mirror-sync [<x> <z>] [<x> <z>]` | mirror | Overwrite these chunks with survival's version now, also in project zones and while players see them |
| `/mirror pause` / `resume` | both | Pause or resume sending (survival) or applying (mirror) |
| `/mirror tick [<dimension>]` | mirror | Show the tick rate of all worlds or one (admins) |
| `/mirror tick <dimension> rate <n>` / `freeze` / `unfreeze` / `step [<n>]` / `reset` | mirror | Tick rate of one world, independent of the others (admins; not saved) |
| `/testworld` | mirror | Go to the test world (glass at y = 0, never synced); everyone |
| `/testworld leave` | mirror | Back to the spot and dimension you came from |
| `/project create <name>` | mirror | Create a zone from the current selection |
| `/project list` | mirror | Show your zones |
| `/project export <name> [--delta]` | mirror | Create a schematic, optionally as a delta |
| `/project delete <name>` | mirror | Remove a zone (the build stays) |
| `/project part add <zone> <name>` | mirror | Mark the current selection as a sub-schematic |
| `/project part layers <zone> <n>` | mirror | Split the zone into parts of n block layers |
| `/project part list` / `remove` / `order` | mirror | Manage parts and their build order |
| `/project suggestions` | mirror | Show open zone suggestions (Phase 6) |
| `/placement share` / `unshare` | survival | Share a Litematica placement with everyone (client mod; Phase 3) |
| `/share <name> <player\|group\|public>` | both | Share a build |
| `/unshare <name> [player]` | both | Revoke sharing |
| `/library` | both | Open the library menu (library, shared placements, your projects); chat list without the client mod |

## 7. Code layout

One Gradle project in Java with several modules, so shared code exists only
once:

```
mirrorforge/
├─ core/            shared: protocol, signing (later: schematic writer, block diff)
├─ mirrorlink/      server mod for survival (capture and send chunks)
├─ mirrorforge/     server mod for the mirror (receive, zones, export, library)
└─ mirrormatica/    client mod (auto-placement, shared placements, library) – not yet
```

## 8. Roadmap

Every phase ends with something usable.

### Phase 0 – Set up the mirror
- ✅ 8 GB plan split: survival 6 GB (5/1), 400 % CPU, ~38.6 GB; mirror 2 GB
  (1.5/0.5), 200 % CPU, 20 GB; both with Aikar's flags
- ✅ Extra port opened on the mirror
- ✅ First clone from a panel backup (uploaded via SFTP)
- ✅ Mirror playable as a creative copy of the survival world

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

### Phase 2 – Project zones, export & sub-schematics
- ✅ Zones protect their chunks from the sync; the survival version of those
  chunks is kept as the base (requested from survival when the zone is created)
- ✅ Schematic writer (Litematica format 7) with the `MirrorForge` tag and the
  coordinates in the description
- ✅ Sub-schematics: parts as Litematica regions in build order, optional one
  file per part (`split`); parts must not overlap
- ✅ Tested locally: exports decoded and checked block by block

**Done when:** An exported file loads in Litematica and shows the same as the
build on the mirror, with each part as its own region.

### Phase 3 – Mirrormatica (client mod): auto-placement & shared placements
- ✅ Reads the `MirrorForge` tag (or its index) and places downloads at their
  spot; files loaded through Litematica's menu are moved there too
- ✅ Placements only show in their own dimension
- ✅ Build steps: `[` / `]` keys or `/mirrormatica step`
- ✅ Shared placements for all players, replacing Syncmatica; existing
  Syncmatica placements are imported once
- ✅ Tested locally with a dev client (join, shared placement, download and
  auto-placement, menu)

**Done when:** The build appears in the right spot on survival without any
manual steps, other players see shared placements, and Syncmatica can be
removed.

### Phase 4 – Delta export
- ✅ Compare with the base, export only differences (`/project export <name> delta`)
- ✅ Unchanged blocks become structure voids: Litematica does not paste them,
  and Mirrormatica hides them in the overlay and the material list
- ✅ Removed blocks become air ("air goes here"); `noair` turns that off
- ✅ Same tag and parts, so auto-placement and sharing work unchanged

**Done when:** The material list only contains the really new blocks and the
delta lands in the right spot on survival by itself.

### Phase 5 – Library
- ✅ Library on the mirror; survival reaches it over MirrorLink
- ✅ `/library`, `/share`, `/unshare`, `/library describe|delete|download`,
  `/placements`; chat versions for players without Mirrormatica
- ✅ Menu with the tabs Library, Placements and My projects
- ✅ Limits: zone size, storage per player, 12 MB per file
- Not done: preview images (Litematica creates them on the client; the
  server cannot render them)

**Done when:** Another player finds your build on survival, downloads it and
sees it in the right spot.

### Phase 6 – Zone suggestions

1. **Recording:** MirrorForge counts block changes made by players on the mirror
   (placing, breaking, WorldEdit, Litematica printer), per 16×16×16 section.
   Chunks written by the sync do not count, so changes on survival never
   trigger a suggestion.
2. **Grouping:** Neighbouring sections with many changes within a few hours
   are merged into one cluster; small stray edits (a few blocks) are ignored.
3. **Suggesting:** Once a cluster is big enough (e.g. 200 changed blocks) and
   does not overlap an existing zone, the player who made most of the changes
   gets a chat message with the size and buttons **[Create zone]**
   **[Show]** **[Ignore]**. **Show** outlines the box with particles.
4. **Box:** the suggestion covers all changed blocks plus a small margin; it
   can be adjusted before confirming.
5. **Until confirmed** it is only a suggestion: no protection from the sync.
   As a safety net, chunks of an open suggestion are held back from the sync
   for a while (e.g. 24 hours), so the build is not overwritten before
   you decide. Ignored suggestions do not come back for the same area.

**Done when:** Building something bigger on the mirror without a zone leads to
a suggestion, and confirming it creates a working zone.

Dropped: SFTP fallback for the sync and a website for the library.

## 9. Risks & open points

| Point | Status | What we do |
|---|---|---|
| Extra port on Kinetic | ✅ settled | Works. The number is random and goes into the config. |
| Does the split also divide CPU and disk? | ✅ settled | Yes: RAM, CPU (600 %) and 60 GB disk can be divided. See server split. The mirror does not slow down survival. |
| 2 GB on the mirror is tight | 📋 planned | Small view distance, no mobs. For big farm tests shift the split to 5/3 for a while. |
| Outgoing connection from survival to the mirror | ✅ settled | Works via the mirror's internal address (e.g. 172.18.0.x), not via the public IP. |
| Chunk loaders on the mirror | 👀 watching | Permanently loaded chunks (forceload, portal loaders) are never applied. Turn loaders off on the mirror if needed. |
| Litematica for 1.21.10 | ✅ settled | Runs for all players on 1.21.10. Auto-placement is built against exactly that version. |
| Exact file format (DataVersion) | ✅ settled | Litematica on 1.21.10 writes format version 7 with DataVersion 4556 (seen in the existing Syncmatica data). |
| Replacing Syncmatica | 📋 planned | Import its placements once, run next to it until everyone has the client mod, then remove it. |
| Litematica drops the `MirrorForge` tag when re-saving | 📋 planned | Client index keyed by file hash, coordinates also in the description. |
| Sync overwrites creative builds | 📋 planned | Project zones are protected; loaded chunks are only applied after unloading. Until Phase 2, use `/mirror pause` on the mirror while building. |
| World size | 📋 planned | One full clone at the start, deltas afterwards. |
| Future Minecraft updates | 👀 watching | Both servers and all clients must be on the same version. Update the mods with every Minecraft update. |

---

MirrorForge is a working title.
