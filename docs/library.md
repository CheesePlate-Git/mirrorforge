# Project library – what every button does

As of 2026-12-29 · MirrorForge 0.9.0 · needs the Mirrormatica client mod
(with Litematica) on your client.

The library is one screen. It is the same on both servers: on the creative
mirror you make and save projects, on survival you see them and show what is
still missing. Everything is public and everything runs on the server; there
is nothing private and nothing to set up on your client.

## Opening it

| How | Where |
|---|---|
| `/library` | in chat, on the mirror and on survival |
| **Project library** button | Litematica's main menu (third column, next to the big buttons) |
| **Shared placements** button | Litematica's main menu, right below Project library |

There are no other commands and no key bindings. Without Mirrormatica,
`/library` only says that the client mod is needed.

## The screen

- **Top left:** "Project library" and the server ("Creative" or "Survival").
- **Top right:** search box; filters the list by project name.
- **Line below:** status. Answers from the server show up here, because chat
  is hidden behind the menu.
- **List:** one row per project, the whole schematic. Its sections are not
  listed here; they are the sub-regions you see in Litematica's Area Editor
  (and in the placement once it is shown).
  - Build projects show "N sections · saved 5 min ago" (or "not saved yet").
  - Protected areas have a green ■ and show "protected · N chunks".
  - No player names are shown anywhere.
- **Bottom bar (creative only):** your current Litematica selection, a name
  box, the Build / Protected toggle and **+ Create** (or **Overwrite**).

Every button explains itself when you hover over it.

## Creating a project (creative)

1. Take Litematica's area selection tool and select the area. Each box of the
   selection becomes a **section** (a building or part of the project). One
   box is fine too. Box names like `1 walls`, `2 roof` give the order.
   Sections of one project must not overlap; different projects may.
2. Open the library. The bottom bar shows "Your selection: N boxes, size".
3. Type a name (a-z, 0-9, `-`, `_`).
4. Choose **Build** (a project you build and save) or **Protected** (an area
   survival keeps out of, nothing else).
5. Press **+ Create**.

From then on the sync from survival no longer writes into the chunks the
project touches (every chunk it touches, for protected areas from bottom to
top). Survival's state of these chunks is kept in the background, so later
the library knows what survival still needs. The new project becomes your
Litematica selection right away.

## Buttons on creative

From right to left in each row:

| Button | What happens |
|---|---|
| **✕** | Asks "Delete?"; a second click deletes the project for everyone: the zone and all its saved states. The blocks stay in the world, but the sync from survival can overwrite them again. Anyone may delete any project. |
| **↓** | Downloads the complete schematic of the last save into `schematics/MirrorForge/<project>/` (e.g. `farm-v6.litematic`), and next to it the delta (`farm-v7-delta.litematic`, only what survival still needs, for the material list). Both are only saved, not placed. Sections are sub-regions in each file. Grey until the project was saved once. |
| **Edit** | Makes the project your Litematica selection (one box per section) and puts its name into the bottom bar. Change the boxes in Litematica's Area Editor, then press **Overwrite**. |
| **Save** | Keeps the current build as the new state for survival. The server writes a complete copy (used by ↓) and a copy with only what survival still needs (used by Show on survival). Survival sees it right away. Build projects only. |

There is no Show/Hide on creative: the build is right there in the world.

## Changing a project (Overwrite)

1. Press **Edit** on the project. Its name is now in the bottom bar and the
   button there reads **Overwrite**.
2. Change, add or remove boxes in Litematica's Area Editor. You can also flip
   Build / Protected.
3. Press **Overwrite**. The project gets your selection as its new boxes and
   sections, and for build projects it is saved right after (like **Save**).

The zone changes in one step on the server, in the same tick in which the sync
runs, so nothing from survival can slip in while it is being overwritten.
Chunks the new boxes no longer touch are free again: the sync puts survival's
state there afterwards.

Typing a new name instead creates a new project; the button then reads
**+ Create** again.

## Buttons on survival

Only build projects that were saved on creative at least once are listed
(protected areas are not). The row shows how many blocks are still to build
here.

| Button | What happens |
|---|---|
| **✕** | Asks "Delete?"; a second click deletes the project for everyone, the same as on creative. Its placement is hidden right away. Only works while the mirror is connected. |
| **↓** | Downloads the complete schematic and the delta (same files as on creative); only saved, not placed. |
| **Show** | Places the complete schematic in Litematica at its exact spot. Blocks that are already right show nothing, missing ones are blue, wrong ones red, ones to remove purple. The delta goes to `schematics/MirrorForge/Delta/`, not placed. The sections are sub-regions; step through them in Litematica. |
| **Hide** | Removes the placements of that project from Litematica again. Only changes what you see. |

**Material list:** load the delta file (`…-delta.litematic`) through Litematica's menu
and open its material list: it counts only what survival still needs. Mirrormatica moves
the delta to its spot. If the complete schematic is already shown, the delta is not drawn,
so the two overlays don't lie on top of each other.

## Shared placements (like Syncmatica)

Shared placements are the same on both servers. The mirror keeps the list;
survival gets it from there and keeps a copy, so they still show while the
mirror is down (they just can't be changed then).

**Sharing:** load a schematic in Litematica as usual, open Litematica's
placement list and press **Share** on its entry. Everyone on both servers now
can show it at the same spot. Moving, rotating or mirroring it in Litematica is
sent to everyone. **Unshare** on the same entry takes it back.

**Hidden by default (since 0.6.2):** placements shared by others start hidden.
Their schematic is neither downloaded nor loaded into Litematica until you
press **Show**, so large shares don't cause lag. Your own shares stay shown.
After rejoining, everything is hidden again.

**Shared placements** (Litematica main menu) lists everything that is shared,
with the distance to you:

| Button | What happens |
|---|---|
| **↓** | Saves the schematic as `schematics/MirrorForge/shared/<name>.litematic`, without placing it. |
| **Show / Hide** | Shows or hides it only for you. Show downloads and loads the schematic the first time. |
| **Materials** | Opens the shared material list, with its progress in percent once it is synced (see below). |
| **✕** | Asks "Remove for all?"; a second click removes it for everyone, with its material list. Anyone may remove any placement. |

## Shared material lists

A shared placement can have one material list for everyone: what is needed,
how much all players have collected together, and how much of it came from
each player. It is Litematica's own material list screen with a few additions.

**Opening:** **Materials** in the Shared placements screen. Once a list is
synced, Litematica's own ways to the placement's material list open it too.

**Turning it on:** `Sync: OFF` at the bottom of the screen, on survival. Every
placement starts without a shared list.

**What counts as collected:** what lies in the project's chests plus what
players carry, shulker boxes and bundles included. Ender chests and players in
creative mode don't count. Updated every 5 seconds, also for players without
Mirrormatica. Someone who leaves still counts with what they carried.

**Project chests** are marked on survival in one of two ways, up to 500 per
list. A double chest is marked as a whole, and broken chests drop out by
themselves.

- **Button:** open a chest or barrel and click the small brick icon in the top
  right corner of its menu. Its tooltip shows the project, each click goes to
  the next one. A green frame means the chest is marked.
- **Sign:** write the name of the shared placement on a sign, and nothing else
  on that side. Every chest and barrel in the 3x3 area around the sign counts,
  from the sign's own level down to the bottom of the world. The sign screen
  suggests the names of synced lists: Tab takes the first one, a click any
  other. Spaces, line breaks and case don't matter. Changing or breaking the
  sign releases the chests again. The button wins over a sign.

| Part of the screen | What it shows or does |
|---|---|
| **Collected** | In project chests + carried. Green when enough is there, together with what is already built. |
| Heads with amounts | How much of this item each player collected, most first, `+3` = three more players. No names. |
| Bottom line | Progress of the whole list (built + collected), and each player's total. |
| Tooltip of a row | Needed, built, in project chests, carried and still to collect. |
| **Refresh** | Counts again what is built. |
| **Done by hand** | Off by default. On: each row gets a box to tick. A ticked item counts as complete for everyone, moves to the bottom of the list and leaves the info HUD. |
| Info HUD | Shows what is still to collect: without ticked items, items you ignored and items that everyone together has collected. |
| **Sync: ON** | Asks "Stop for everyone?"; a second click deletes the shared list with all amounts. |

**A player's amount** is what they put into project chests plus what they
carry. Taking something out of a project chest and putting it back earns
nothing. What hoppers bring counts for the project, but for no player.

**What is built** is counted when someone opens or refreshes the list on
survival. The placement has to be shown with all its sub-regions, and every
chunk of the build has to be loaded once. The title says how old the count is,
or what is missing for a new one.

**On the mirror** the same list is shown, but nothing can be changed there.

## Where files go

| What | Folder |
|---|---|
| ↓ on a project: what you save (complete + delta) | `schematics/MirrorForge/<project>/` |
| ↓ on a shared placement | `schematics/MirrorForge/shared/` |
| Show (the complete schematic it places) and the shared placements you see | `schematics/MirrorForge/temp/` |
| The delta Show fetches for the material list | `schematics/MirrorForge/Delta/` |

`temp` and `Delta` hold only what Mirrormatica fetched to show you. Your own
saves never go there.

The position of a file is stored inside the `.litematic` (and in
`config/mirrorforge/index.json`). If you load such a file through
Litematica's own menu, Mirrormatica moves it to its spot. Placements only show
in their own dimension.
