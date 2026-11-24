# Porting to a new Minecraft version

Notes for the next port. Each section lists what changed for that version.
Version-sensitive calls go into
`shared/src/main/java/de/hauke/mirrorforge/shared/compat/McCompat.java`.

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

## Mixins to check

| Mixin | Target |
|---|---|
| `shared/mixin/ChatNameMixin` | `ServerGamePacketListenerImpl.broadcastChatMessage` → `PlayerList.broadcastChatMessage(PlayerChatMessage, ServerPlayer, ChatType$Bound)` |
| `link/mixin/IOWorkerMixin` | `IOWorker.<init>(RegionStorageInfo, Path, boolean)`, `IOWorker.store(ChunkPos, Supplier)` |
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
