# MirrorForge 0.3.0 – Update and usage

As of 2026-11-21 · Minecraft 1.21.10 · Fabric

## What 0.3.0 adds

- **Zones from Litematica selections**: make, change and delete zones in the
  menu (K → My zones) instead of with `/project` commands.
- **Protected areas**: zones that only keep the sync out (whole chunks, full
  height), without exports.
- A simpler menu: tabs Builds, Placements, My zones, a few buttons per entry,
  server replies shown in the menu.

Update like 0.2.0 (both server mods together, players update Mirrormatica).

## What 0.2.0 adds

- **Project zones** on the mirror: the sync no longer overwrites them.
- **Export** of a zone as a `.litematic` with its world position, optionally as
  a **delta** (only what differs from survival) and split into **parts**
  (build steps).
- **Mirrormatica**, the client mod: places downloads at the right spot in
  Litematica, shares placements with everyone (replaces Syncmatica) and opens
  the `/library` menu.
- **Library**: every export, reachable from both servers.

## Updating from 0.1.0

The link protocol changed, so **both server mods must be updated together**.
A 0.1.0 MirrorLink cannot talk to a 0.2.0 MirrorForge and the other way round.
Survival keeps collecting changes in the meantime, nothing is lost.

1. Download the three jars from the release.
2. Survival ("GulaschFriteuse"): stop, replace `mods/mirrorlink-0.1.0.jar`
   with `mirrorlink-0.2.0.jar`.
3. Mirror ("Mirror CMP"): stop, replace `mods/mirrorforge-0.1.0.jar` with
   `mirrorforge-0.2.0.jar`.
4. Start both. `/mirror status` on survival should say "connected" again.
5. Players: put `mirrormatica-0.2.0.jar` into their `mods` folder next to
   Litematica 0.24 and MaLiLib 0.26 (and Fabric API).

**Or with the deploy script:** copy `deploy/deploy.conf.example` to
`deploy/deploy.conf` (ignored by git), check the SFTP details, then run
`deploy/deploy.sh`. It builds, replaces the old jar in `mods/` on both servers
over SFTP, copies Mirrormatica into `CLIENT_MODS_DIR`, and restarts both servers
(mirror first) if a panel API key is set. Without an SSH key it asks for the
panel password once per server. Options: `--no-build`, `--servers-only`,
`--client-only`, `--no-restart`, `--dry-run`.

Configs stay as they are. New options in `config/mirrorforge.json` (written
automatically with their defaults):

| Option | Default | Meaning |
|---|---|---|
| `maxZoneVolume` | 4000000 | Largest zone in blocks |
| `maxLibraryMbPerPlayer` | 256 | Library storage per player (all versions) |
| `maxAreaChunks` | 1024 | Largest protected area in chunks (0.3.0) |

**Syncmatica:** On first start, both servers import the placements Syncmatica
shared (`world/syncmatica/placements.json` and `syncmatics/`). Syncmatica can
keep running next to it until every player has Mirrormatica; then remove it
from the server and from the clients. With both on a client, shared
placements show up twice.

## Zones with Litematica (Mirrormatica)

1. Take Litematica's tool (stick), Area Selection mode, and select the area:
   one box for a simple zone, several boxes for build steps. Box names give the
   order, e.g. `1 foundation`, `2 walls`. A box called `zone` sets the zone
   explicitly; otherwise the zone is the box around all boxes.
2. Press **K** → **My zones** → **+ New zone from selection**. The name comes
   from the selection; choose the type:
   - **Project**: protected and exportable, boxes become build steps.
   - **Protected area**: only keeps the sync out, for every chunk it touches,
     from bottom to top. No build steps, no exports. At most `maxAreaChunks`
     chunks (default 1024).
3. **Create**. The server checks name, size and overlaps; its answer shows at
   the top of the menu.

To change a zone: select it → **Edit in Litematica** (it becomes your
Litematica selection), change it with the tool, then **Save selection here**.
**Delete zone** asks once more before it deletes. Export buttons sit next to it.

Without Mirrormatica: `/project protect <name> [from to]` makes a protected
area; the other commands below still work.

## Building on the mirror (commands)

1. Stand at one corner and type `/project pos1`, at the opposite corner
   `/project pos2` (or give coordinates: `/project pos1 100 64 -20`).
2. `/project create iron-farm` creates the zone. Blue particles show its
   outline. From now on the sync no longer writes into these chunks; the
   survival state is kept in the background as the **base**.
3. Build. Protection works per chunk: the whole chunk a zone touches is
   protected.
4. `/project export iron-farm` saves a version to the library. Every export is
   **public right away**: everyone on both servers can find and download it.
   `/unshare iron-farm` makes it private. A chat button downloads it right away.

| Command | What it does |
|---|---|
| `/project pos1` / `pos2 [x y z]` | Set the selection corners |
| `/project create <name> [from to]` | New zone from the selection (names: a-z, 0-9, `-`, `_`) |
| `/project protect <name> [from to]` | New protected area (full height, no exports) |
| `/project resize <name>` | Give the zone the current selection |
| `/project list`, `info <name>`, `show <name>` | Your zones, details, outline |
| `/project delete <name>` | Remove the zone; the blocks and exports stay |
| `/project export <name> [delta] [split] [noair]` | Export a new version |
| `/project part add <zone> <part> [from to]` | Mark the selection as a part (build step) |
| `/project part layers <zone> <height>` | Split the zone into layers, bottom first |
| `/project part list`, `remove`, `order <zone> <part> <n>` | Manage parts |

Export options:

- `delta`: only blocks that differ from survival. Unchanged blocks are left
  empty (structure voids), removed blocks become "air goes here". Needs the
  base to be complete (`/project info` shows it).
- `noair`: with `delta`, leave removed blocks out instead of marking them.
- `split`: also write one file per part, each with its own position.

Parts must lie inside the zone and must not overlap. Blocks outside all parts
are not exported (the export tells you how many).

## Mirrormatica (client)

- **`K`** opens the library menu (same as `/library`).
- **`]`** / **`[`** show the next / previous build step of the selected
  placement; after the last step all parts are shown again.
- `/mirrormatica share` shares Litematica's selected placement with everyone.
- `/mirrormatica place` moves the selected placement to the position stored in
  its file.
- `/mirrormatica step <n|next|prev|all>`, `/mirrormatica status`.

Downloads land in `schematics/MirrorForge/<project>/` and are placed
automatically. Shared placements land in `schematics/MirrorForge/shared/`.
The position lives inside the `.litematic` (tag `MirrorForge`) and in a
backup index at `config/mirrorforge/index.json`; there are no extra files
next to the schematics. If you load a MirrorForge file through Litematica's
own menu, Mirrormatica moves it to its spot. Placements only show in their own
dimension.

Shared placements behave like Syncmatica: everybody sees them; the owner (or
an admin) moves, rotates or mirrors them in Litematica as usual and everyone
sees the change. "Hide for me" in the menu only hides it on your client.

## The `/library` menu

| Tab | Shows | Buttons |
|---|---|---|
| Builds | Every export everyone can see | Download & place, older version, visible to everyone/only you, delete |
| Placements | Shared placements of this server | Shown for me yes/no, remove for all (owner/admin); below the list: share my selected placement |
| My zones (mirror only) | Your zones and protected areas | New zone from selection, edit in Litematica, save selection here, export, export changes, delete |

The menu always starts with everything. The small **All** button next to the
search box switches to **Mine** (only your own entries) and back. Server
replies (errors too) show at the top right, since chat is hidden behind the
menu.

Without Mirrormatica, `/library` prints a list with coordinates in chat and
`/placements` lists the shared placements.

| Command | What it does |
|---|---|
| `/share <project> public` | Everyone can see it (the default for every export) |
| `/share <project> <player>` | One more player can see it |
| `/unshare <project> [player]` | Private again, or remove one player |
| `/library describe <project> <text>` | Set a description |
| `/library delete <project>` | Remove all exports of a project (owner or admin) |
| `/library download <project> [version] [part]` | Download (needs Mirrormatica) |
| `/placements`, `/placements remove <name>` | List or remove shared placements |

On survival the library comes over MirrorLink. If the mirror is not connected,
the library is unavailable there; shared placements still work.

## Good to know

- Admins are op level 3. They see all zones and library entries.
- The mirror keeps chunks loaded while it is paused (no players for 60 s);
  chunks that were loaded then wait in the inbox until someone is online or the
  mirror restarts. `/mirror status` shows them.
- Material lists in the menu count blocks; Litematica's own material list is
  exact (it knows about doors, beds and so on).
- Data on the mirror: `world/mirrorforge/projects.json`, `base/`, `library/`,
  `placements/`. On survival: `world/mirrorlink/placements/`.

## Tested

Locally with two Fabric servers and a dev client (2026-11-21):

- Zone protects its chunk; survival changes go into the base instead.
- Full, delta and split exports, decoded block by block: unchanged blocks are
  structure voids, removed blocks air, chests keep their block entity, parts
  have their own regions and origins.
- Library over the link from survival: list, share, describe, download.
- Mirrormatica: connects, shows the imported Syncmatica placement, downloads
  and places exports at the right spot, menu tabs work.
- Waiting chunks are applied after a mirror restart; the zone stays intact.

0.3.0, locally (2026-11-21): protected area via command (survival change inside
stays out, outside is applied; export and parts refused, size limit), menu: zone
to Litematica selection and back, create from selection with build steps,
duplicate name refused, delete with confirm, export. Not clicked through in the
menu: creating a protected area (typing in the test client failed for tool
reasons; the server side is tested).

Not tested yet: on the Kinetic servers, and with several players at once.
