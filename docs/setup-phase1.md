# Setup Phase 1: chunk sync survival → mirror

As of 2026-11-20 · MirrorForge 0.1.0 · Minecraft 1.21.10 · Fabric

> For 0.2.0 (zones, export, Mirrormatica, library) see [`guide.md`](guide.md),
> including how to update.

## What Phase 1 does

- **MirrorLink** (on survival, "GulaschFriteuse") tracks every chunk Minecraft
  saves and sends it to the mirror. This covers blocks and entities (armor
  stands, item frames, animals, etc.).
- **MirrorForge** (on the mirror, "Mirror CMP") receives the chunks, stores them
  in its inbox and applies them to the world.
- If the mirror is off, survival collects the changes and sends them later, even
  across restarts.

**Important in Phase 1:** There are no project zones yet. When a chunk changes on
survival, it replaces that whole chunk on the mirror, even if you just built
something there. If you want to test undisturbed, pause applying on the mirror
with `/mirror pause`. `/mirror resume` continues; nothing is lost.

## Files

Download both jars from the [releases](https://github.com/CheesePlate-Git/mirrorforge/releases),
or build them with `./gradlew build` (needs JDK 21):

| Server | File | Also needed |
|---|---|---|
| Survival | `mirrorlink-0.1.0.jar` (`mirrorlink/build/libs/`) | Fabric API |
| Mirror | `mirrorforge-0.1.0.jar` (`mirrorforge/build/libs/`) | Fabric API |

Each server gets only its own mod. With both on one server, it refuses to start.

## Order (important for a complete copy)

MirrorLink collects changes from the moment it runs on survival, even if the
mirror is not set up yet. So:

1. **Install MirrorLink on survival first** and restart the server.
2. **Then make the backup** of survival and upload it to the mirror.

That way nothing is missing: whatever changes after the backup is already in the
outbox.

If the backup was made earlier: everything changed on survival between the
backup and installing MirrorLink is missing on the mirror. If that matters, just
make the backup again after installing.

## Set up the mirror ("Mirror CMP")

1. Upload the whole survival server from the backup. The web upload is limited
   to 5 GB, so use SFTP (`put -r *`). Delete the old `world/` on the mirror
   first.
2. Remove `mirrorlink-0.1.0.jar` and `config/mirrorlink.json` from the copy, and
   put `mirrorforge-0.1.0.jar` into `mods/` (Fabric API is already there).
3. In the Kinetic panel go to **Network → Network & Ports**, click **Open Port**
   and note the new port number.
4. Start the server once. This creates `config/mirrorforge.json` with a new
   secret key.
5. In `config/mirrorforge.json`, set `listenPort` to the port from step 3:

   ```json
   {
     "listenPort": 25683,
     "bindAddress": "0.0.0.0",
     "secret": "…generated automatically…",
     "applyChanges": true
   }
   ```

6. Restart the server. The console should show
   `MirrorForge is waiting for MirrorLink on port …` and the line
   `Internal addresses of this server: …`. Note that address.

## Set up survival ("GulaschFriteuse")

1. Put `fabric-api` and `mirrorlink-0.1.0.jar` into `mods/` and start the
   server. This creates `config/mirrorlink.json`.
2. Fill it in:

   ```json
   {
     "host": "<full server id of the mirror>, 172.18.0.x",
     "port": 25683,
     "secret": "the same key as in mirrorforge.json",
     "enabled": true
   }
   ```

   - `host`: the mirror's **container name**, its full server id (Kinetic
     panel → Settings → Server ID, or the mirror's startup log). It stays the
     same after a restart. The internal address (172.18.0.x, shown by
     `/mirror status`) works too, but can change with every restart. Several
     hosts may be listed, separated by commas; they are tried in order. The
     public IP from the panel does not work on Kinetic, because both servers
     run on the same machine and cannot reach each other through it ("Connect
     timed out").
   - `port`: the extra port from "Set up the mirror", step 3, **not** the
     Minecraft port
   - `secret`: copy it from `config/mirrorforge.json` on the mirror (copy and
     paste, do not retype it)
3. Restart the server. The console should show `Connected to mirror at …`.

## Commands (op level 3)

| Command | Server | What it does |
|---|---|---|
| `/mirror status` | both | Connection, sent/applied chunks, queues |
| `/mirror sync` | survival | Saves the world now so all changes go out |
| `/mirror pause` / `resume` | survival | Pause/resume sending (changes are still collected) |
| `/mirror pause` / `resume` | mirror | Pause/resume applying (chunks are still received) |

## Good to know

- **When changes go over:** when Minecraft saves on survival, i.e. on autosave
  every 5 minutes, when chunks unload, or right away with `/mirror sync`.
- **Whole chunks are replaced.** Nothing is merged block by block. A block you
  break on the mirror only comes back once that chunk changes on survival again.
- **Chunks with players nearby on the mirror** are only applied once nobody is
  there, otherwise the loaded copy would overwrite them again. `/mirror status`
  shows how many chunks are waiting for that. The same goes for chunks kept
  loaded on the mirror by `/forceload` or chunk loaders.
- **Empty mirror:** An empty server pauses after 60 seconds. MirrorForge keeps
  applying anyway. Only chunks that were still loaded when it paused wait until
  someone is online again.
- **Security:** Without the right key every connection is rejected. After 5
  failed attempts the IP is blocked for 10 minutes. The mirror cannot send
  commands to survival.
- **Data on disk:** Survival keeps its outbox in `world/mirrorlink/outbox.txt`,
  the mirror its inbox in `world/mirrorforge/inbox/`. Do not delete either by
  hand while they still contain entries.

## Tested

Locally with two real Fabric servers (1.21.10, Fabric API 0.138.4):

- Block and entity changes arrive (diamond block, named armor stand).
- Mirror off: 50 chunks stay in the outbox, even across a survival restart, and
  are sent once the mirror starts.
- A paused, empty mirror still applies (754 chunks).
- Loaded chunks wait in the inbox, survive a mirror restart and are applied
  afterwards.
- Wrong key, wrong Minecraft version, tampered messages and a foreign service on
  the port are rejected (unit tests).

On Kinetic (2026-11-20): the connection between GulaschFriteuse and Mirror CMP
works via the internal address; chunks arrive and are applied.
