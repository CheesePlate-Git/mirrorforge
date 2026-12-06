# MirrorForge

A creative mirror of a survival server for testing. Builds are exported
automatically as Litematica schematics, sit at the right position on survival,
and can be shared with other players in game.

> Status: 0.6.1, Phases 0–5 built, plus zones from Litematica selections,
> protected areas, a test world and tick rates per world on the mirror.
> Phase 1 runs on Kinetic; the rest is tested locally.
> Setup: [`docs/setup-phase1.md`](docs/setup-phase1.md) · Update and usage:
> [`docs/guide.md`](docs/guide.md) · Library buttons:
> [`docs/library.md`](docs/library.md) · Chat and Discord:
> [`docs/chat.md`](docs/chat.md)
>
> Build: `./gradlew build` (needs JDK 21)

The full plan is in [`docs/plan.md`](docs/plan.md).
Decisions and constraints are in [`docs/decisions.md`](docs/decisions.md).

## Modules

| Module        | Runs on            | Purpose                                                        |
|---------------|--------------------|----------------------------------------------------------------|
| `core`        | –                  | Link protocol and signing (no Minecraft code)                  |
| `shared/`     | all three mods     | Payloads, data model, schematic writer, server services        |
| `mirrorlink`  | Survival (server)  | Capture changed chunks and send them to the mirror             |
| `mirrorforge` | Mirror (server)    | Apply chunks, project zones, export, library                   |
| `mirrormatica`| Players (client)   | Auto-placement, shared placements, `/library` menu             |

All text players see (commands, menus, messages) is in English.

## Roadmap

0. Set up the mirror (server split, extra port, first clone) ✅
1. Chunk sync over the extra port ✅ (0.1.0)
2. Project zones, schematic export with coordinates, sub-schematics ✅ (0.2.0)
3. Mirrormatica (client mod): auto-placement in Litematica and shared placements (replaces Syncmatica) ✅ (0.2.0)
4. Delta export against the survival base ✅ (0.2.0)
5. Library: `/share`, `/library` ✅ (0.2.0)
6. Zone suggestions
