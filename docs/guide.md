# MirrorForge 0.9.1 – Update and usage

As of 2027-01-02 · Minecraft 26.4 · Fabric

## What 0.9.1 fixes

- **`/mirror-sync` works again while players are near the chunks.** Since the
  move to Minecraft 26.4 it skipped every chunk that was loaded on the mirror
  and still said "Synced".
- **Chunks kept loaded only by chunk loaders** get survival's changes again.
  What waited in the inbox since the move is applied after the update.
- **`/mirror-sync` says how many chunks it could not sync,** instead of
  counting them as synced.
- Only MirrorForge changed: `deploy/deploy.sh --mirror-only` is enough. Chunks
  that were "synced" without effect have to be synced once more.

## What 0.9.0 adds

- **Project signs.** A sign with the name of a shared placement marks every
  chest and barrel in the 3x3 area around it, from its level down, for that
  placement's material list. The sign screen suggests the names.
- **Ticked items** ("Done by hand") move to the bottom of the shared material
  list for everyone and leave Litematica's info HUD. The HUD also leaves out
  what everyone together has collected.
- **The project button** of chests and barrels is a small icon in the top right
  corner of their menu now.
- **No player amounts** in the list any more, only what everyone has collected
  together.
- Update survival (for the signs) and Mirrormatica (for everything else). The
  mirror only gets the new version number.

## What 0.8.0 adds

- **Shared material lists.** A shared placement can have one material list
  for everyone: how much is needed, how much all players have collected
  together, and each player's part of it, shown with their head and without a
  name. Collected is what lies in marked project chests plus what players
  carry. Off until someone presses `Sync: OFF` in the list. How it works:
  [`library.md`](library.md#shared-material-lists).
- **Update survival, mirror and Mirrormatica together.** Older clients keep
  working and just don't see the lists. With an older mirror the lists only
  show on survival.
- 0.7.0 was never released.

## What 0.6.3 changes

- **Licence:** all three mods are All Rights Reserved now. Nothing else
  changed, so nobody has to update from 0.6.2.

## What 0.6.2 changes

- **Shared placements start hidden.** When someone shares a schematic, it
  is no longer downloaded and loaded into Litematica for everyone at once.
  It shows up in the **Shared placements** screen, and only **Show**
  downloads and loads it, for you alone. Your own shares stay shown. Only
  Mirrormatica changed; the server mods are the same as in 0.6.1.

## What 0.6.1 changes

- **`/testworld` is one command for in and out.** In any other dimension it
  takes you to the test world, in the test world it takes you back.
  `/testworld leave` is gone.
- **The test world remembers where you were in it.** Going in puts you back
  at the spot and rotation where you last left it (the first time: on the
  glass at 0, 0). Kept per player in `world/mirrorforge/testworld-spots.json`.
- **Overworld build height in the test world:** y = -64 to 319, so there are
  64 blocks of air under the glass to build in.
- **The layer is white stained glass** at y = 0. Chunks that were generated
  before 0.6.1 keep their plain glass; delete the test world folder (see
  below) to get white glass everywhere.

## What 0.6.0 adds


- **A test world on the mirror** (`mirrorforge:testworld`): one layer of
  glass at y = 0, air above and below it (since 0.6.1 white stained glass,
  y = -64 to 319).
  No structures, no terrain features, and no mobs spawn there (void biome).
  - **`/testworld`** takes you there; in the test world, **`/testworld`**
    (0.6.0: `/testworld leave`) brings you back to the exact spot, rotation
    and dimension you came from. The spot is kept per player in
    `world/mirrorforge/testworld-returns.json`, so it survives restarts. If
    none is stored, you go to the world spawn.
  - Everyone on the mirror may use it (no op needed): it is a sandbox that
    survival never sees.
  - The sync never touches it: the mirror drops anything survival might send
    for it, `/mirror-sync` and project zones are refused there ("The test
    world is not synced with survival."), and exports only come from zones.
  - Day time and weather follow the overworld, as in every vanilla dimension.
- **Tick rate per world** (admins, level 3): `/mirror tick <dimension> rate
  <1–200>`, `freeze`, `unfreeze`, `step [<ticks>]`, `reset`; `/mirror tick`
  lists the worlds with their own rate. Example: `/mirror tick
  mirrorforge:testworld rate 5` runs the test world at a quarter speed while
  the overworld keeps 20 ticks per second.
  - A slowed or frozen world still loads and sends chunks, and players move
    normally there. Entities, block entities, redstone, scheduled ticks,
    random ticks and mob spawning follow the world's rate.
  - Vanilla `/tick freeze` still freezes everything. Day time is shared with
    the overworld, so it follows the overworld's rate.
  - Not saved: after a restart every world runs at the server's rate again
    (like vanilla `/tick`). Survival is not affected.
- **`deploy/deploy.sh --mirror-only`** uploads only `mirrorforge-<version>.jar`
  and restarts only the mirror. Survival keeps running; MirrorLink reconnects
  by itself.
- Only MirrorForge changed, and the link protocol did not: **survival keeps
  MirrorLink 0.5.3**, so `deploy/deploy.sh --mirror-only` is enough.
  Mirrormatica is unchanged.

## What 0.5.3 adds

- **`/mirror-sync [<x> <z>] [<x> <z>]`** on the mirror: overwrites chunks with
  their survival version right away.
  - The arguments are chunk coordinates (block coordinate ÷ 16, e.g. F3
    shows "Chunk: … in 18 7 18"). Tab suggests the chunk you stand in.
  - No arguments: the chunk you stand in. One pair: that chunk. Two pairs:
    the rectangle between them, at most 32 × 32 chunks.
  - It overwrites blocks and entities, **also inside project zones** and
    **while players see the chunk**; they see the change at once. The zone's
    survival state for Show is updated too.
  - Survival saves its world first, so changes it hasn't saved yet are
    included.
  - Ops (level 2) only. The chat says "Synced N chunks from survival." when
    it is done.
- Update both server mods. With an old MirrorLink on survival nothing
  arrives, and after 30 seconds the mirror says so. Mirrormatica is
  unchanged.

## What 0.5.2 adds

- **Cleaner schematic folders** below `schematics/MirrorForge/`:
  - **↓** saves the complete schematic and the delta into the project's own
    folder, e.g. `farm/`;
  - Show and shared placements put their files into `temp/`;
  - the delta Show fetches for the material list goes to `Delta/`.
- Only Mirrormatica changed. Files from older versions stay where they are;
  Hide still finds placements shown from the old project folders.

## What 0.5.1 adds

- **Deleting projects on survival:** the library on survival now has the
  **✕** button too. It deletes the project for everyone, the same as on the
  mirror. The mirror has to be connected.
- Update all three mods. With the old Mirrormatica the button doesn't show;
  with an old MirrorLink the client says the server is too old.

## What 0.5.0 adds

- **Shared chat:** survival and mirror show each other's chat, with the server
  in front of every name (`<[Survival] Steve> hi`). Joins, deaths and
  advancements are shared too. Turn it off with `"sync": false` in the `chat`
  part of either config.
- **Discord:** optionally the chat of both servers goes into a Discord
  channel, and messages from there show up in game. Setup is in
  [`chat.md`](chat.md).
- Update both server mods; the client mod is unchanged.

## What 0.4.0 adds

- **One screen, no commands:** `/library` (or the Project library button in
  Litematica's main menu) is the only way in. Every button is explained in
  [`library.md`](library.md).
- Projects are made from Litematica selections on the creative mirror; each
  box is a section. **Save** keeps the current build for survival, **↓**
  downloads the complete schematic, **Edit** + **Overwrite** changes a
  project.
- On survival **Show** places the complete schematic (blocks already right
  show nothing); the delta, only what is still missing, is saved next to it
  for the material list. **↓** saves both.
- Project zones may overlap.
- Shared placements work like Syncmatica: **Share** in Litematica's placement
  list, the **Shared placements** screen in Litematica's main menu (with
  **↓** to save a copy). They are the same on both servers: the mirror keeps
  the list, survival hands its own placements over once.
- Chunks kept loaded without a player nearby (chunk loaders, ender pearls)
  are synced on the mirror too; only chunks a player sees wait.
- Everything is public; anyone may change or delete any project or shared
  placement, and no player names are shown.
- Removed: `/project`, `/share`, `/unshare`, `/placements`, the library chat
  commands, `/mirrormatica`, the K key and the `[` `]` build step keys.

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
`--client-only`, `--mirror-only`, `--no-restart`, `--dry-run`.
`--mirror-only` uploads and restarts only the mirror (for releases that don't
change the link protocol); survival keeps running.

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

## Using it

See [`library.md`](library.md): how to open the library, create and change
projects, what every button does on creative and on survival, and how shared
placements work.

On survival the library comes over MirrorLink. If the mirror is not connected,
the library is unavailable there; shared placements still work.

## Good to know

- The mirror keeps chunks loaded while it is paused (no players for 60 s);
  chunks that were loaded then wait in the inbox until someone is online or the
  mirror restarts. `/mirror status` shows them.
- Material lists in the menu count blocks; Litematica's own material list is
  exact (it knows about doors, beds and so on).
- Data on the mirror: `world/mirrorforge/projects.json`, `base/`, `library/`,
  `placements/`, `testworld-returns.json`, `testworld-spots.json`. The test world itself is in
  `world/dimensions/mirrorforge/testworld/`; delete that folder (with the
  mirror stopped) to start it fresh. On survival: `world/mirrorlink/placements/`.
- Shared material lists belong to survival:
  `world/mirrorlink/placements/materials.json`, written every 30 s and when the
  server stops. The mirror has a copy in `world/mirrorforge/placements/materials.json`.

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

0.6.0, locally on the dev servers with a Carpet bot (2026-12-06): the test
world is created in an existing world; glass at y = 0, air above; no mobs
after 20 s with 81 chunks loaded; `/testworld` and `leave` return to the
exact spot and rotation, also after a restart; `leave` without a stored spot
goes to the world spawn; `/mirror-sync` is refused there. Tick rates,
measured with item ages over 5 s (overworld +101): test world at 5 → +25, at
60 → +303, frozen → 0, `step 40` → +40, overworld at 10 → +50, vanilla
`/tick freeze` → 0 in both; `reset` → normal. A survival change still
reached the mirror. Not tested: with a real client (movement and rendering
in a slowed world), zone creation in the test world (needs a real player;
the check is server-side), `--mirror-only` against the panel (dry run only).

0.6.1, locally with a Carpet bot (2026-12-06): `/testworld` toggles; out
of the test world it returns to the overworld spot and rotation, back in it
returns to the last test world spot; `/testworld leave` is rejected. In an
existing test world, new chunks have white stained glass at y = 0 and air
from -64; old chunks keep plain glass and load fine with the new height;
blocks can be set at y = -64 and 319, not at -65.

0.8.0, locally on 26.4 with both dev servers and a client without a window
(2026-12-29), two players one after the other: amounts for shift-click,
dragging, a shulker box, a hopper, taking out and putting back, taking what
someone else delivered; double chest, half of it broken, ender chest refused,
two projects at one chest; creative mode; ticks; two-click Sync off; the
counts are the same as in Litematica's own list (doors, water, double slabs,
crops, chests); lists after a restart; the same list on the mirror without
buttons; survival with a 0.6.3 mirror and with none; a removed placement takes
its list along; 50 full chests: 2.4 to 3.6 ms per tick on average. Not tested:
two players online at the same time, real skins (offline mode has default
ones), a build of many chunks.

0.9.0, locally the same way (2026-12-29), with Tinkeroo 0.5.0 in the client:
signs typed, filled in with Tab and by click, on both sides, as hanging sign;
chests on the sign's level, below it, a double chest with one half in the
area; not beside, above, droppers or ender chests; changed and broken signs;
button against sign; a new chest under a sign; after a server restart and with
the chunks unloaded; order of ticked items and the info HUD, also without
Tinkeroo; 495 full barrels under one sign and 2048 other signs: 3.2 to 4.0 ms
per tick on average, 3.5 ms without them.

Not tested yet: on the Kinetic servers, and with several players at once.
