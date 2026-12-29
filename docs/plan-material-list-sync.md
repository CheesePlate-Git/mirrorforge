# Plan: shared material lists

As of 2026-12-29 · built as 0.8.0; what differs from the plan is listed below.
Checked against MirrorForge 0.6.3, the Litematica 0.30.1 / MaLiLib 0.31.1 jars
and Minecraft 26.4. How to use it: [`library.md`](library.md#shared-material-lists).

## Changed while building

- **Taken out:** what a player took out of a project chest is forgotten once it
  is gone from the inventory (usually built). So builders don't have to work it
  off first.
- **Creative players** are not counted.
- **Moved:** instead of a flag, the list stores the position of the last count
  (`countedAt`) and compares it.
- **Third payload `chest_mark`:** the server's answer for the button at a chest.
- **The count waits** until Litematica has loaded the schematic into a chunk;
  before that, Litematica counts the chunk as empty.
- **The title** also says why a new count is not possible.

## Goal

Everyone sees the same material list for a shared placement, on survival and on
the mirror: what is needed, how much the players have collected together, and
how much of it came from each player. It lives in Mirrormatica and shows up
inside Litematica's own material list screen.

## Decided (2026-12-29)

- **Project** = a shared placement. Library projects (zones) and Litematica's
  Schematic Projects are not part of this plan.
- **No player names.** Each player is shown as a head (skin) with an amount.
- **Collected** = what lies in marked project chests + what players carry.
- **Done by hand:** items can be ticked off by hand. This is a switch per list,
  off by default.
- **Sync** is a switch per placement, off by default.
- Litematica's screen may be changed.
- Dropped: taking or reserving items.

Stays personal: ignored entries, Available (own inventory), multiplier,
sorting, hide available.

## How Litematica 0.30.1 does it

- **Lists:** all list types extend the public class `MaterialListBase`, and the
  screen `GuiMaterialList` accepts any of them. The list of a placement always
  comes from `SchematicPlacement.getMaterialList()`.
- **Counting:** `TaskCountBlocksPlacement` compares the schematic world with the
  client world, chunk by chunk.
  - A chunk is counted once it is loaded. The result only arrives when **all**
    chunks have been counted, so someone has to visit the whole build.
  - Only enabled sub-regions count.
  - Opening a placement's list starts a new count.
- **Counts:** for normal blocks, `missing` includes the wrong ones
  (`mismatched`). Wrong block entities are only in `mismatched`.
- **Settings change the result:** `materialListIgnoreState`,
  `materialListIgnoreEntityData`, `materialListIgnoreItemFrameItems` and
  `ignoreCropAge`.
- **On disk:** only list type, sorting, hide available and multiplier. Counts
  and ignored entries are never saved, and shared placements are not saved at
  all.
- **Bug to avoid:** the list opened from a schematic file
  (`createMaterialListFor`) adds every normal block twice, so its totals are
  doubled (seen in the bytecode, not tried in game). The plan only uses the
  placement count.

## How the placement sync works today

- The mirror owns the list (`PlacementService`, `placements.json`) and sends it
  to every player with Mirrormatica after each change.
- Survival has a copy: it asks the mirror every 40 ticks and forwards changes as
  `LIB_REQUEST` frames.
- The client (`SharedSync`) loads a schematic only after **Show**.

**Reused:** the request path over the link, atomic JSON files, `Payloads.pack`,
"everyone may change everything", the two-click confirm.

## Design

### Who owns the data

**Survival owns the material lists**, unlike the placements. Chests,
inventories and the build are there, so collecting goes on while the mirror is
down. The mirror gets a copy and shows it read-only.

- Survival: `world/mirrorlink/placements/materials.json`
- Mirror: `world/mirrorforge/placements/materials.json` (copy)
- A list is deleted together with its placement.

### Data per placement

```
placementId
counted, moved       time of the last count; placement moved since then
handTicks            switch "done by hand", default off
items[]              item id, total, missing, mismatched, done
chests[]             dimension, position, last contents
players[]            uuid, per item: delivered, takenOut, carried
```

Items are keyed by item id only. Variants with other data (a named banner) are
added up.

### What counts

For each item: **built** (total minus missing or wrong) + **stored** (project
chests) + **carried** (all players), at most the total. An item is only in one
of these places, so nothing counts twice.

- **Stored:** the server reads the marked chests every 5 s, only in loaded
  chunks. For unloaded ones the last contents count. Items inside shulker boxes
  and bundles count too. A chest that is gone loses its mark.
- **Carried:** the server reads the inventories of online players every 5 s,
  including shulker boxes and bundles, without the ender chest. This works for
  players without Mirrormatica too. When a player leaves, the last value stays.
- **Done by hand:** if the switch is on, a ticked item counts as complete. The
  tick belongs to nobody.

**Per player:** delivered + carried.

- *Delivered* is what a player puts into project chests. The server compares the
  chest before and after each click (`AbstractContainerMenu.clicked`), so
  several players can use one chest at the same time.
- Taking items out does not lower anyone's delivered amount. But it is
  remembered: when that player puts the same item in, it first cancels what they
  took out. So moving items in and out earns nothing.
- What hoppers bring counts as stored, but for no player.

### Marking chests

While a chest or barrel is open on survival and at least one list is synced, a
small button above it shows its project. Clicking it goes through none →
project A → project B. The server uses the container the player has open, so the
client never sends a position. A chest belongs to one list at most; a double
chest is marked as a whole. Ender chests can't be marked.

### Client UI

- **Opening:** the normal material list of a shared placement (key or placement
  menu) opens the shared version once sync is on. A new **Materials** button in
  the Shared placements screen opens it without loading the schematic.
- **New list type** `MaterialListShared` (extends `MaterialListBase`), so
  search, sorting, ignore and the info HUD keep working.
- **New buttons:** `Sync: ON/OFF` and `Done by hand: ON/OFF`.
- **Per item:** a **Collected** column (stored + carried), then the heads of the
  players with their amounts, most first, then "+3" if there are more. With
  "Done by hand" on, there is a tick button left of Ignore. The tooltip splits
  the amounts into built, stored and carried.
- **Bottom line:** progress of the whole list, and each player's head with their
  share.
- **Title:** "counted 20 min ago" or "moved since the last count".
- **Heads:** `PlayerFaceExtractor` draws them from the uuid. The uuid is sent
  to the clients, the name is not.
- On the mirror, the same screen without the buttons that change something.

**Counting** happens when a player on survival opens the list or presses
**Refresh list**. It needs Show, the right dimension and all sub-regions
enabled; otherwise the last shared count is shown with a short reason.

### Messages

| Path | Change |
|---|---|
| Client → server | new payload `material_op`: sync on/off, count, tick, hand switch, mark chest. Gzip JSON, at most 30,000 bytes. |
| Server → client | new payload `materials`: one list. All lists on join, then only changed ones, at most every 5 s. |
| Survival → mirror | new op `placement-materials` in the existing `LIB_REQUEST`: the changed lists |

No new link frame; `Protocol.VERSION` and `Payloads.PROTOCOL` stay as they are.
The server checks item ids and counts, and takes at most 2,000 items per list.

### Rights, conflicts, offline

- **Rights:** everyone may do everything on survival. Sync OFF deletes the list
  with all amounts for everyone, so it asks twice.
- **Two counts:** the later one replaces built and missing. Chests, amounts and
  ticks stay.
- **Player rejoins:** gets all lists again; nothing is stored on the client.
- **Mirror down:** nothing changes on survival; the mirror gets the current
  state after reconnecting.
- **Restart:** the file is written at most every 30 s and when the server stops.
  A crash loses at most that.

## Compatibility

All three mods change. Survival and mirror should be updated together.

| Old part | What happens |
|---|---|
| Client | Never gets the new payload; everything else works. Its player still counts, because the server reads chests and inventories. |
| Mirror only | Answers "Unknown request"; survival stops sending until the next connection. Lists work on survival only. |
| Survival (or both) | The feature is not there; the client hides its buttons. |

The server tells the client on join that it supports the feature, by sending one
`materials` payload without a placement id.

## Work steps

1. **Model and rules** (`shared`): data, file, adding up, delivered and taken
   out.
   → verify: unit tests, including in-out-in, two players, over the total, bad
   input, save and load.
2. **Survival server** (`mirrorlink`): read chests and inventories, chest
   clicks, marks.
   → verify on a dev server: shift-click, drag, double chest, hopper, broken
   chest, unloaded chunk; server tick time with 50 marked chests.
3. **Copy to the mirror** (both server mods).
   → verify: both servers show the same within 10 s; survival works with a 0.6.3
   mirror and with none.
4. **List screen** (`mirrormatica`): `MaterialListShared`, count, buttons,
   Collected column.
   → verify: counts match Litematica's own list for a small build with doors,
   water and chests.
5. **Heads, ticks and the chest button** (`mirrormatica`).
   → verify: two dev clients; the row fits at GUI scale 2 and 3; no name appears
   anywhere.
6. **Docs:** `library.md`, `guide.md`, `decisions.md`, new mixin targets in
   `porting.md`.
   → verify: every button in the docs exists in the game.

## Risks

- **The built amount is a snapshot.** Items taken from a chest and placed are
  missing from the total until someone opens the list near the build and the
  count finishes. The title shows the age.
- **Large builds:** a count needs every chunk of the build loaded once.
- **Two lists that need the same item:** carried items count for both; chests
  count for one.
- **Heads are recognisable** by their skin. That is less than a name, but not
  anonymous.
- **Litematica updates:** more mixins than today (`SchematicPlacement`,
  `GuiMaterialList`, `WidgetMaterialListEntry`) that can break on a port.
- **Dev clients** can't run while the real game is open, so steps 4 and 5 need a
  time slot.
