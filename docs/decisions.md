# Decisions & constraints

Newest entries first.

## 2027-01-02 (0.9.1, chunk status in 26.4)

- **Minecraft 26.4 renamed the chunk field `Status` to `status`.** The mirror
  read the old name, took every chunk for not generated on survival and kept
  its own. Only loaded chunks are checked, so the normal sync into unloaded
  chunks went on and hid it.
- **The game reads the status now** (`SerializableChunkData.getChunkStatusFromTag`)
  instead of a field name in our code, so a rename can't break it silently.
- **Skipped chunks are not counted as synced.** That message hid the bug.

## 2026-12-29 (0.9.0, project signs)

- **A sign belongs to a project if one side has its name and nothing else,**
  compared without spaces and case, because long names are spread over lines.
  Only the text counts, so it works without Mirrormatica too.
- **The server knows all loaded signs** through Fabric's block entity events
  and compares their text at each scan (5 s). Nothing about signs is stored
  except which one marked a chest, so existing signs work as soon as a list is
  synced.
- **Chests are only released while they and the sign's area are loaded,** so
  nothing is lost when players are far away.
- **The button wins over a sign:** it is the more specific choice.
- **The info HUD leaves out ticked and collected items,** by overriding the
  filtered list Litematica draws it from. Ticked rows stay in the list, at the
  bottom, so that they can be unticked. That order is made in Litematica's
  `MaterialListSorter`: Tinkeroo already replaces the result of the list
  widget's `getComparator()`, and only one mod can.
- **Who collected how much is not shown any more,** at the user's wish. Survival
  still keeps it.
- **The chest button moves left of other mods' buttons** in the same corner
  (Tinkeroo has one there that grows under the mouse).

## 2026-12-29 (0.8.0, shared material lists)

Plan with the details: [`plan-material-list-sync.md`](plan-material-list-sync.md).

- **Survival owns the material lists,** unlike the placements, because the
  build, the chests and the inventories are there. Collecting goes on while
  the mirror is down. The mirror gets a read-only copy through the existing
  library requests (`placement-materials`), so the link protocol did not
  change.
- **Collected = marked chests + inventories,** both read by the server every
  5 s. Clients send no amounts, and players without the mod count too.
- **Heads instead of names.** The uuid goes to the clients, the name does not.
- **Taking out and putting back earns nothing:** what a player took out of a
  project chest and still carries is not theirs. Once it is gone from the
  inventory (usually built) it is forgotten, so builders are not at a
  disadvantage when they deliver new items later.
- **Creative players don't count,** their items are endless.
- **The client counts what is built,** with Litematica's own task, because only
  Litematica knows which items a block needs. It waits until Litematica has
  loaded the schematic into the chunk; otherwise the result would be too low
  and everyone would get it.
- **Litematica's screen is extended, not replaced,** so search, sorting,
  ignore and the info HUD keep working.
- **0.8.0:** 0.7.0 is used by the parked Carpet sync.

## 2026-12-22 (licence)

- **All three mods are All Rights Reserved now,** like Tinkeroo. The metadata
  said LGPL-3.0-only before, without a licence file. Releases up to 0.6.2
  were published with that entry and keep it.

## 2026-12-22 (0.6.2, shared placements hidden by default)

- **Shared placements start hidden on every client.** Before, every entry
  in the list was downloaded and loaded as a Litematica placement as soon
  as the list arrived, which made large shares lag for everyone. Now an
  entry is only loaded when the player presses **Show**. The owner's own
  placement stays loaded, since it is already there.
- The choice is not saved: after rejoining, everything is hidden again.
  That keeps the client from loading anything large on join.

## 2026-12-06 (0.6.1, test world as a toggle)

- **`/testworld` toggles** instead of `/testworld leave`: one command to
  remember. Leaving stores the player's test world spot in a second file
  (`testworld-spots.json`), entering goes back there. The return file stays
  as it was, so 0.6.0 return points still work.
- **The test world gets the overworld's height** (y = -64 to 319): an air
  layer of 64 under the glass in the flat generator keeps the glass at
  y = 0 and leaves room to build below it. Existing chunks are not
  regenerated: their sections keep their Y, so they load with air below and
  their old plain glass.

## 2026-12-06 (0.6.0, test world and tick rate per world)

- **The test world is a datapack dimension in the mod's resources**
  (`data/mirrorforge/dimension{,_type}/testworld.json`): flat generator with
  one glass layer, void biome, no features or structures, and a dimension
  type from y = 0 to 255 so the glass is at y = 0. Minecraft enables the
  mod's data pack in existing worlds by itself ("Found new data pack
  mirrorforge") and creates the dimension; no runtime dimension code.
- **The sync ignores it by its id** (`mirrorforge:testworld`): the link drops
  (but acknowledges) records for it, the applier drops any that are already in
  the inbox, and `/mirror-sync` and zones refuse it. Survival has no such
  dimension, so it never sends any.
- **`/testworld` is open to everyone** (level 0): the mirror is creative
  anyway and the test world can't reach survival. The return point is saved
  per player on every enter, removed on leave, and only set when you enter
  from another dimension, so `/testworld` twice keeps the first spot.
  Entering always puts you at 0.5, 1, 0.5.
- **Tick rate per world without touching the server loop's timing:** the
  server keeps ticking at its own rate; a world with its own rate is ticked
  0 to 10 times per server tick (a carry of rate ÷ server rate). On a server
  tick it skips it still gets a "frozen" tick, exactly like vanilla
  `/tick freeze`, because such a world answers `tickRateManager()` with its
  own `TickRateManager`. So chunks still load and get sent, players are
  ticked, and entities, block entities, scheduled and random ticks, raids and
  spawning stand still. `@WrapOperation` on the `ServerLevel.tick` call in
  `tickChildren`, so other mods (Carpet) can wrap it too.
- **Left out on purpose:** the rates are not saved (like vanilla `/tick`);
  clients are not told about a world's rate, so they animate entities at the
  server's rate (a slowed world looks a little choppy); game time and day
  time belong to the overworld in vanilla and stay shared; players are not
  slowed down; no sprint per world. Rate limit 1–200, at most 10 world ticks
  per server tick.
- **`deploy.sh --mirror-only`:** uploads and restarts only the mirror, for
  releases that don't change the link protocol. This one doesn't, so
  survival keeps MirrorLink 0.5.3.

## 2026-11-27 (0.5.3, /mirror-sync)

- **The command runs on the mirror,** where you see what you want to reset.
  It asks survival with a new link frame (`SYNC_REQUEST`). Survival saves its
  world first and then sends the chunks and entity chunks like normal
  changes. Old versions ignore the frame, so no new protocol version.
- **A record counts as forced only if survival sent it after the request.**
  An older copy that was already waiting in the inbox doesn't count, so it
  can't overwrite a zone with an old state. Forced records are applied
  before the rest of the inbox.
- **Forced records skip both protections:** they replace the build in a
  project zone (and update that zone's base), and a chunk players see is
  replaced in memory and sent to them again.
- **Half-loaded chunks** (at the edge of loaded ones) are loaded fully with
  a `mirrorforge:sync` ticket and replaced; the ticket goes away
  afterwards. It isn't saved with the world.
- **Requests live in memory only.** After a restart, the records still
  arrive and are applied as normal changes.
- **At most 32 × 32 chunks** per command, ops (level 2) only.

## 2026-11-25 (0.5.2, schematic folders)

- **Saved files and fetched files are kept apart.** Only ↓ writes into
  `schematics/MirrorForge/<project>/`. What Mirrormatica fetches only to show
  it goes to `temp/`, and the delta for Show's material list to `Delta/`.
- **The client picks the folder,** so the servers didn't change. Show and ↓
  ask the server for the same delta file, so Mirrormatica remembers the hash
  of each delta Show asked for and sends that one to `Delta/`.

## 2026-11-24 (0.5.1, deleting projects from survival)

- **Survival forwards the delete to the mirror** as a library action over
  MirrorLink, because zones only exist there. The mirror runs it on its
  server thread, where the sync reads the zones, and the link thread waits
  for the answer for at most 10 seconds.
- **Only delete is forwarded.** Creating and changing zones needs the build
  in the world, so it stays on the mirror.

## 2026-11-22 (0.5.0, shared chat and Discord)

- **Chat goes over MirrorLink** as a new frame type. Older versions ignore
  unknown frames, so no protocol version change is needed. Chat isn't
  queued: what is said while the link is down is lost, the same as with a
  normal chat.
- **Lines from the other server are sent to each player** instead of being
  broadcast. A broadcast would count as a message of this server and would be
  sent back.
- **The server tag goes into the sender's name**, not into the message. The
  signed message stays unchanged, so chat signing and reporting keep working.
- **Discord without a library:** posting uses the REST API or a webhook, and
  reading uses the gateway through Java's built-in WebSocket. Pings are
  turned off for all posts. Discord runs on one server only, which sends
  what it gets over the link, so each line arrives in Discord once.

## 2026-11-22 (0.4.1, link host by container name)

- **The mirror's internal address changes on restarts** (172.18.0.13 → .17 →
  .13 on 2026-11-22), so a fixed address broke the link. The mirror's
  container name (its full server id) resolves on Kinetic's internal network
  and stays the same; survival now uses it.
- `host` in `mirrorlink.json` may list several hosts, tried in order; a host
  that refuses the handshake is skipped too.

## 2026-11-22 (0.4.0, shared placements on both servers)

- **Zones may overlap.** Protection is per chunk and every zone exports its own
  box, so nothing needs disjoint zones. Sections of one project still must not
  overlap.
- **Show places the complete schematic**, not the delta: blocks that are
  already right then show no overlay. The delta is saved next to it for the
  material list; ↓ also saves both. A delta loaded by hand is not drawn while
  the complete schematic of the same project is shown.
- **Ghost placements fixed:** Mirrormatica enabled placements again after a
  dimension change even when they had been removed, which put them back into
  Litematica's render cache without a list entry. Removed placements are now
  dropped from its tracking.
- **One list of shared placements, kept by the mirror.** Survival forwards
  share/move/remove over MirrorLink, asks for the list every 2 s and keeps a
  copy plus the files players asked for. Survival's own earlier placements
  (and its Syncmatica import) are handed to the mirror once; duplicates (same
  file, spot, rotation, mirror) are skipped. Shared placements got a ↓ button.

## 2026-11-21 (0.4.0, one-screen library)

- **One screen, no commands:** `/library` and Litematica's main menu open the
  same screen; all other commands, the K key and the `[` `]` keys are gone.
  Sections are Litematica sub-regions, so stepping through them is left to
  Litematica, and the library lists only whole projects.
- **Project = zone, section = zone part.** Every selection box becomes a
  section, also a single box.
- **Save** writes two exports: a full one (for ↓ and creative) and a delta
  (what survival still needs, for Show on survival). No Show/Hide on creative.
- **Overwrite** instead of a separate save of the selection: Edit puts the
  name into the create bar, the same name turns Create into Overwrite. The
  zone changes in one server tick, and the protected-chunk index is swapped
  as a whole, so the sync never sees a half-changed zone.
- **Everything public, everyone equal:** anyone sees, changes and deletes any
  project or shared placement; player names are only kept internally (for the
  per-player zone limit) and never shown.
- Shared placements like Syncmatica: Share/Unshare in Litematica's placement
  list, a Shared placements screen in its main menu.
- No step-by-step help text in the menu; hints live in tooltips.

## 2026-11-21 (0.3.0)

- **Zones from Litematica:** a Litematica area selection is the zone, each box
  a part; a box named `zone` sets the zone box, otherwise it is the box around
  all boxes. "Edit in Litematica" writes the zone back as a selection in
  `config/litematica/area_selections/MirrorForge/`. The server checks
  everything (one `saveZone` for commands and menu); "Create" never overwrites
  an existing zone.
- **Protected areas:** zone kind `area`: full height, no parts, no exports,
  limited by `maxAreaChunks` (1024) instead of the block volume. They keep a
  survival base like projects, so nothing special is needed in the sync.
- **Menu:** tabs Builds / Placements / My zones; "Parts as files" and
  "Export + part files" left out of the menu (commands still have them);
  delete buttons ask twice; the last server message shows in the menu.
- Layer splitting stays a command only (`/project part layers`).

## 2026-11-21 (Phases 2–5 built, 0.2.0)

- **Zones:** protection per chunk. Chunks a zone touches go into the base
  instead of the world. On creation the mirror asks survival for those chunks
  (new link frame CHUNK_REQUEST); world data still only flows survival →
  mirror. Link protocol version 2: both server mods must be updated together.
- **Delta:** unchanged blocks are structure voids (Litematica does not paste
  them); Mirrormatica hides them in the overlay and the material list via two
  small mixins. Removed blocks are air.
- **Parts:** non-overlapping boxes inside the zone, exported as regions named
  "01 name", "02 name" so Litematica lists them in build order.
- **Library:** one entry per project with all versions, on the mirror.
  Survival forwards library requests over MirrorLink (LIB_REQUEST/RESPONSE).
- **Shared placements:** stored per server; server mods compile in shared code
  from `shared/`. Uploads in 30 KB parts (client packet limit), downloads in
  512 KB parts, max 12 MB per file.
- **Client:** Mirrormatica needs Litematica 0.24 and MaLiLib 0.26. Keys: K
  library, ] / [ build steps.
- **Not done:** preview images in the library.
- **Public by default:** every export is visible to everyone right away
  (user's wish). The menu shows everything; a small All/Mine toggle next to the
  search box filters to your own entries. `/unshare` makes a project private.

## 2026-11-20 (plan update 3)

- **Client mod name:** Mirrormatica. Server mods stay MirrorLink (survival)
  and MirrorForge (mirror).
- **`/library` menu:** opens a client menu with the tabs Library, Placements
  (shared placements, the Syncmatica replacement) and My projects. Without the
  client mod it prints a clickable chat list.

## 2026-11-20 (plan update 2)

- **Roadmap:** zone suggestions are now their own phase (6). SFTP fallback and
  the library website are dropped.
- **Syncmatica replacement:** the client mod also shares placements between all
  players (Phase 3). Existing Syncmatica placements are imported; it runs next
  to Syncmatica until that can be removed.
- **Placement info storage:** no visible sidecar files. Coordinates, parts and
  project go into an extra `MirrorForge` NBT tag inside the `.litematic`
  (Litematica ignores it) and into the description. The client keeps a backup
  index in `config/mirrorforge/` keyed by file hash, because Litematica drops
  unknown tags when it re-saves a file. Files go to `schematics/MirrorForge/`.
- **File format:** Litematica on 1.21.10 uses format version 7, DataVersion
  4556 (read from the Syncmatica data on survival).

## 2026-11-20 (plan update)

- **Phase 0** is done.
- **Sub-schematics:** zones can be split into named parts with a build order.
  Parts become regions in one `.litematic` (optionally one file per part).
  Planned for Phase 2 (export) and Phase 3 (placement).
- **Auto-placement everywhere:** delta exports (Phase 4) and library downloads
  (Phase 5) use the same sidecar file, so the client places them automatically.
- **Zone suggestions** (Phase 6) are based on player block changes on the
  mirror, grouped per section; sync writes do not count.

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
