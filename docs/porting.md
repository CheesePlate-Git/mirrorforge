# Porting to a new Minecraft version

Notes for the next port. Each section lists what changed for that version.
Version-sensitive calls go into
`shared/src/main/java/de/cheeseplate/mirrorforge/shared/compat/McCompat.java`.

## General steps

1. `gradle.properties`: `minecraft_version`, `loader_version`, `loom_version`,
   `fabric_api_version`, `litematica_version`, `malilib_version` (Modrinth
   version ids).
2. All three `fabric.mod.json`: `minecraft`, `fabricloader`, `java`, and in
   Mirrormatica the MaLiLib and Litematica ranges.
3. Build. Look up new names in the Minecraft sources
   (`./gradlew :mirrormatica:genSources`, then
   `.gradle/loom-cache/minecraftMaven/net/minecraft/minecraft-merged-*/<mc>/*-sources.jar`)
   and in the Litematica/MaLiLib jars with `javap`.
4. Check every mixin target (list below) against the new sources.
5. Test with both dev servers over RCON (ports 25610 survival, 25611 mirror,
   password `test`). **Back up `mirrorlink/run` and `mirrorforge/run` first
   and restore them afterwards:** a newer Minecraft upgrades the dev worlds
   and they can't go back.

Jar names carry the Minecraft version: `mirrorlink-<mod_version>+<mc>.jar`.

`deploy/deploy.sh` doesn't check versions. On a port branch it would put the
new jars on servers and into a Prism instance that still run the old
Minecraft.

## Chunk data read by name

`BaseStore.BaseChunk.parse` reads `sections`, `Y` and `block_states`, and
`ChunkApplier.replaceEntities` reads `Entities`. A renamed field gives no
compile error, so compare them with `SerializableChunkData.write` and
`EntityStorage`. 26.4 renamed `Status` to `status`, which broke `/mirror-sync`
until 0.9.1. Test it with a player (Carpet bot) next to the chunks and compare
blocks, not just the chat message.

## Mixins to check

| Mixin | Target |
|---|---|
| `shared/mixin/ChatNameMixin` | `ServerGamePacketListenerImpl.broadcastChatMessage` → `PlayerList.broadcastChatMessage(PlayerChatMessage, ServerPlayer, ChatType$Bound)` |
| `link/mixin/IOWorkerMixin` | `IOWorker.<init>(RegionStorageInfo, Path, boolean)`, `IOWorker.store(ChunkPos, Supplier)` |
| `link/mixin/AbstractContainerMenuMixin` | `AbstractContainerMenu.clicked(int, int, ContainerInput, Player)` |
| `link/mixin/CompoundContainerAccessor` | `CompoundContainer.container1`, `container2` |
| `mirror/mixin/ChunkMapAccessor` | `ChunkMap.pendingUnloads` |
| `mirror/mixin/ServerLevelAccessor` | `ServerLevel.entityManager` |
| `mirror/mixin/PersistentEntitySectionManagerAccessor` | `PersistentEntitySectionManager.permanentStorage` |
| `mirror/mixin/EntityStorageAccessor` | `EntityStorage.simpleRegionStorage`, `emptyChunks` |
| `mirrormatica/mixin/GuiBaseRenderMixin` | MaLiLib `GuiBase` render method |
| `mirrormatica/mixin/GuiBaseAccessor` | MaLiLib `GuiBase.buttons` |
| `mirrormatica/mixin/LitematicaMainMenuMixin` | Litematica `GuiMainMenu.initGui`, `getButtonWidth` |
| `mirrormatica/mixin/PlacementEntryMixin` | Litematica `WidgetSchematicPlacement.<init>`, `placement`, `buttonsStartX` |
| `mirrormatica/mixin/OverlayTypeMixin` | Litematica `ChunkRendererSchematicVbo.getOverlayType(BlockState, BlockState)` |
| `mirrormatica/mixin/PlacementManagerMixin` | Litematica `SchematicPlacementManager.addSchematicPlacement(SchematicPlacement, boolean)` |
| `mirrormatica/mixin/MaterialCacheMixin` | Litematica `MaterialCache.getRequiredBuildItemForState(BlockState)` |
| `mirrormatica/mixin/PlacementMaterialsMixin` | Litematica `SchematicPlacement.getMaterialList()` |
| `mirrormatica/mixin/MaterialListPlacementAccessor` | Litematica `MaterialListPlacement.placement` |
| `mirrormatica/mixin/GuiMaterialListMixin` | Litematica `GuiMaterialList.createCounts()`, `materialList`; the bottom row at height - 36 and the wrapped one below |
| `mirrormatica/mixin/MaterialEntryMixin` | Litematica `WidgetMaterialListEntry.<init>`, `render`, `renderHoveredBlockInfo`, `getFormattedCountString`, column 4 |
| `mirrormatica/mixin/MaterialSorterMixin` | Litematica `MaterialListSorter.compare`, `materialList` |

## 26.3 → 26.4 (2026-12-19)

Versions:
- Minecraft 26.4, Fabric Loader 0.20.1, Loom **1.19.7** (1.19.4 fails with
  `NumberFormatException: "3-mojang"` while setting up 26.4; 1.20.x needs
  Gradle 9.9), Gradle 9.8.2, Fabric API 0.170.0+26.4.1;
- Litematica 0.30.1 (`nOuWQ8NE`), MaLiLib 0.31.1 (`yh6oUbFh`);
- Java 25 as before.

This branch started from the 26.3 port and merged `main` (0.6.1), so it
also carries `/mirror-sync`, the test world and the per-world tick rates.

Commands (Brigadier types and lambdas are checked when a world loads, not
at compile time):
- `IntegerArgumentType` / `StringArgumentType` / `FloatArgumentType` →
  `IntegerArgument` / `StringArgument` / `FloatArgument` in
  `net.minecraft.commands.arguments`. The method names stay
  (`integer()`, `word()`, `floatArg()`, `getInteger()`, …).
- `.requires(source -> hasLevel(...))` →
  `.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))`
  (`LEVEL_GAMEMASTERS` for level 2).
- `.suggests((ctx, b) -> …)` →
  `.suggests(SuggestionProviders.serverOnly((server, ctx, b) -> …))`. The
  context is now a `SuggestionContext` (`ctx.getSource().position()`), not a
  `CommandSourceStack`.

Other renames:
- `ChunkPos(BlockPos)` → `ChunkPos.containing(BlockPos)`.
- Client: `Screen.extractRenderState(g, mouseX, mouseY, delta)` →
  `extractRenderState(g)`, with `g.mouseX()` / `g.mouseY()`;
  `AbstractWidget.visible` is protected → `setVisible(...)`.
- MaLiLib: button listeners now return a `boolean` (`true` = handled), and
  `GuiBase.buttons` is gone: buttons are in `GuiBase.widgets`
  (`List<WidgetBase>`). `GuiBase.extractRenderState` takes only the
  `GuiGraphicsExtractor`.

Data packs: the dimension type of the test world
(`data/mirrorforge/dimension_type/testworld.json`) is now a copy of the vanilla
26.4 `overworld.json`. 26.4 needs `attributes`, `default_clock`,
`has_ender_dragon_fight` and `timelines`, and `bed_works`, `effects`,
`natural`, … are gone. Copy the vanilla file again next time instead of
patching it.

Mixins changed: `GuiBaseRenderMixin` (handler signature), `GuiBaseAccessor`
(now reads `widgets`). All other targets exist unchanged, checked with
`javap` against the Litematica and MaLiLib jars.

Tested on dev servers (worlds backed up and restored):
- both servers start and all server mixins apply, including the per-world
  tick rate mixins;
- the link connects and chunks arrive;
- `/mirror-sync` with one and with two chunk pairs, and `/mirror tick
  <dimension> [rate]`, run over RCON.

Not tested, because the real game was open and no dev client may run then:
- Mirrormatica in game (library screen, menu buttons, Share button, the
  overlay and material mixins);
- `/testworld` (needs a player), tab suggestions of `/mirror-sync`;
- Discord.

### Server move to 26.4 (2026-12-19)

Both Kinetic servers (GulaschFriteuse = survival, Mirror CMP) now run 26.4.

- Before: locked panel backups "pre-26.4 (1.21.10) 2026-12-19" of both.
  The mirror inbox was emptied on 1.21.10 first. The Carpet bot `tnt` on the
  mirror kept 680 chunks waiting ("no player sees them"), so it was killed
  for the drain and spawned again at the same spot after the move.
- Panel: Docker image `ghcr.io/kinetichosting/yolks:java_25` (26.x needs
  Java 25). `server.jar` is the Fabric launcher for 26.4 / loader 0.20.1, and
  `fabric-server-launcher.properties` points to
  `.fabric/server/26.4-server.jar`.
- Mods: 26.4 versions of the same set. Dropped CraterLib, owo-lib, uilib and
  yamlconfig (nothing depended on them) and Tinkeroo (client only).
- BlazeandCave's Advancements Pack 1.20.1 failed to load on 26.4 and stopped
  the server before the world loaded. It was replaced by BACAP 1.22 (main and
  Hardcore).
- Old Axiom game rules (`axiomDoBlockDrops` etc.) are not read by 26.4. The
  file was rewritten as `axiom:do_block_drops` etc. with Axiom's defaults,
  which matched the old values.
- Tickwork's removed rule `fakePlayerFallDamage` was taken out of survival's
  `world/carpet.conf`.
- Kept on each server for a rollback: `mods-1.21.10/`, `datapacks-1.21.10/`,
  `server-1.21.10.jar`.
- Checked: both start, the link connects, chunks apply, the inbox drains.
  Not checked yet: Show on survival with a player.

## 1.21.10 → 26.3 (2026-11-24)

Versions:
- Minecraft 26.3, Fabric Loader 0.20.1 (needs ≥ 0.19.5), Loom 1.19.4,
  Fabric API 0.166.2+26.3;
- Litematica 0.29.1 (`ZqV316KY`), MaLiLib 0.30.2 (`JX9bESec`);
- Java 25. Gradle needs a JDK 25: `JAVA_HOME=~/.local/share/jdks/jdk-25.0.5+8`.
  The toolchain is not found otherwise.

Build script (Minecraft is unobfuscated since 26.1):
- the plugin is `net.fabricmc.fabric-loom` instead of
  `net.fabricmc.fabric-loom-remap`;
- there is no `mappings` line;
- `modImplementation` became `implementation`;
- Java 25 is set in the root `build.gradle`, `gradle/mod.gradle` and
  `core/build.gradle`.

Renames:
- `ResourceLocation` → `Identifier`, and `ResourceKey.location()` →
  `identifier()`.
- `ChunkPos` is a record: `pos.x` → `pos.x()`, `toLong()` → `pack()`, and
  `ChunkPos.asLong(x, z)` → `ChunkPos.pack(x, z)`.
- `PayloadTypeRegistry.playC2S()` / `playS2C()` → `serverboundPlay()` /
  `clientboundPlay()`.
- `CommandSourceStack.hasPermission(int)` is gone. Permissions are now a
  `PermissionSet`, so `McCompat.hasLevel(source, level)` does the check.
- `ChatFormatting` has no color names anymore (`getByName`, `isColor`,
  `getName`). The chat tag color now uses `TextColor` (`McCompat.namedColor`,
  `serialize()`, `withColor`). The config values stay the same (`green`,
  `aqua`, …).
- Client:
  - `GuiGraphics` → `GuiGraphicsExtractor`, `Screen.render` →
    `extractRenderState`, and `drawString` → `text`;
  - `Minecraft.screen` / `setScreen` → `Minecraft.gui.screen()` /
    `gui.setScreen(...)`;
  - `LocalPlayer.displayClientMessage(msg, false)` →
    `sendSystemMessage(msg)`.

Mixins: only `GuiBaseRenderMixin` changed. It now targets
`extractRenderState` (MaLiLib renamed `render`), with a
`GuiGraphicsExtractor` parameter. All other targets are unchanged.

Tested on dev servers:
- both servers start, and all server mixins apply;
- the link connects;
- an edit on survival reaches the mirror, in an unloaded and in a loaded
  chunk;
- a chunk inside a project zone stays protected;
- chat goes from survival to mirror with the `[Survival]` tag.

Not tested, because no dev client could run while the real game was open:
- Mirrormatica in game: the library screen, the menu buttons in
  Litematica, the Share button, the overlay mixins;
- `/library` on both servers;
- deleting from survival;
- Discord.

World storage changed in 26.1 (dimensions live under `world/dimensions/`).
Minecraft upgrades the worlds itself. Two things to watch when the real
servers move:
- **Both servers at once:** the link compares data versions, so survival
  and mirror have to move to 26.3 together.
- **Old chunk data:** MirrorForge doesn't run Minecraft's data fixers on
  its own files. `world/mirrorforge/base` and the inbox hold survival chunks
  as 1.21.10 NBT.
  - Inbox chunks written to disk are upgraded by Minecraft when the chunk
    loads, but the in-memory path (loaded chunks) and the base are not.
  - So empty the inbox on the old version before switching (`/mirror
    status` shows 0 waiting).
  - Check afterwards that **Show** on survival still counts the missing
    blocks correctly.
