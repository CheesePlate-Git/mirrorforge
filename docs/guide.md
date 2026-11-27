# MirrorForge 0.5.3 – Update and usage

As of 2026-11-27 · Minecraft 1.21.10 · Fabric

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
