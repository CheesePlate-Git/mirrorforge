# MirrorForge

A creative mirror of a survival server for testing. Builds are exported
automatically as Litematica schematics, sit at the right position on survival,
and can be shared with other players in game.

> Status: Phase 1 (chunk sync) is released as 0.1.0 and runs on Kinetic.
> Setup: [`docs/setup-phase1.md`](docs/setup-phase1.md)
>
> Build: `./gradlew build` (needs JDK 21)

The full plan is in [`docs/plan.md`](docs/plan.md).
Decisions and constraints are in [`docs/decisions.md`](docs/decisions.md).

## Modules

| Module        | Runs on            | Purpose                                                        |
|---------------|--------------------|----------------------------------------------------------------|
| `core`        | –                  | Shared code: protocol, signing (later: schematic writer)       |
| `mirrorlink`  | Survival (server)  | Capture changed chunks and send them to the mirror             |
| `mirrorforge` | Mirror (server)    | Apply chunks, project zones, export, library                   |
| `mirrormatica`| Players (client)   | Auto-placement, shared placements, `/library` menu (planned)   |

All text players see (commands, menus, messages) is in English.

## Roadmap

0. Set up the mirror (server split, extra port, first clone) ✅
1. Chunk sync over the extra port ✅ (0.1.0)
2. Project zones, schematic export with coordinates, sub-schematics
3. Mirrormatica (client mod): auto-placement in Litematica and shared placements (replaces Syncmatica)
4. Delta export against the survival base
5. Library: `/share`, `/library`
6. Zone suggestions
