# AGENTS.md

## Quick Orientation
- Target: Minecraft `1.21.1`, Java `21`, primary loaders are `fabric` and `neoforge`.
- Put shared gameplay logic in `common/`; loader projects should only contain bootstrap/events/platform glue.
- Read first: `BuildPipeline.java`, `BuildPipelineClient.java`, `PacketHandler.java`.

## Project Structure
- `common/` — shared code compiled into all loaders
- `neoforge/` — NeoForge-specific entry points and event handlers
- `fabric/` — Fabric-specific entry points

## How It Works

**Build modes** are shapes the player selects (wall, floor, line, cube, etc.) and builds with a few clicks. For example, a wall mode lets you click two corners and fills the rectangle between them.

**Modifiers** transform the resulting block set — mirrors duplicate blocks across an axis, arrays repeat them in a grid, radials copy them around a center point.

### Client Flow
1. Player clicks → `BuildPipelineClient` receives the click via mixin/loader hooks.
2. The **build mode** processes the click (multi-click sequence: first click sets one corner, second click completes the shape). On the final click, the build mode populates a `BlockSet` with all positions in the shape.
3. The `BlockSet` runs through the **client pipeline** (`ModifierSystem` → `ConstraintSystem`), which multiplies positions via modifiers and marks invalid ones.
4. A packet is sent to the server containing the build mode, click positions, and all context needed to reproduce the result.

### Server Flow
1. `PacketHandler` receives the packet and calls `BuildPipeline.SERVER.runServerPipeline(...)`.
2. The **server pipeline** (`BuildModeSystem` → `ModifierSystemServer` → `ConstraintSystem`) regenerates the same `BlockSet` from scratch using the packet data — the server never trusts the client's block positions.
3. `PacketHandler` iterates `blockSet.validEntries()` and applies the actual world changes.

### Preview
While the player is mid-sequence (between clicks), `BuildPipelineClient.getPreviewBlocks()` runs each frame to show what would be built. The preview also runs through the pipeline so modifiers and constraints are visualized live.

## Pipeline Stages
- `BuildModeSystem` — generates initial positions from the build mode (server only; client populates BlockSet before pipeline)
- `ModifierSystem` / `ModifierSystemServer` — mirrors/arrays/radials the block set
- `ConstraintSystem` — marks entries with `BlockStatus` rejection reasons (not removal). Checks: max blocks, only-placed-blocks, max-hardness, require-tools, breaking-disabled. Runs for both breaking and replacing existing blocks during placement.

## BlockEntry Status
- `BlockEntry.status` (default `VALID`) carries rejection reasons from `ConstraintSystem`.
- `BlockSet.validEntries()` / `validPositions()` filter to valid entries.
- Server skips non-valid entries; client renderer shows rejection visuals (red tint + outline via `BlockPreviewRenderer`, item stacks via `BreakDisplayTracker`).

## Gradle Commands
```powershell
.\gradlew.bat :common:compileJava
.\gradlew.bat :fabric:compileJava :neoforge:compileJava
.\gradlew.bat :fabric:runClient
.\gradlew.bat :neoforge:runClient
.\gradlew.bat :neoforge:runGameTestServer
```

## Drag Safety
- Blocks that claim space outside their own cell are never bulk placed; they fall back to vanilla single placement. `DragSafety.isDragSafe` is the gate behind `BuildPipeline.isBuildTriggerItem`, and `PacketHandler` re-checks it server-side.
- Detection is automatic and world-independent, so client and server always agree:
  - `MULTIPART_PROPERTY`: a `DoubleBlockHalf` / `BedPart` property (doors, beds, tall plants).
  - `SHAPE_EXCEEDS_CELL`: the outline of any state reaches more than `OVERHANG_LIMIT` (0.25 blocks) outside the cell, ignoring random render offsets. Catches Mekanism bounding-box machines (Digital Miner etc.) and the Create Chain Conveyor; turbine/induction casings, panes, fences and the like stay draggable.
  - `SHAPE_ERROR`: the shape needs a real world; treated as unsafe.
  - Tags `effortlessbuilding:drag_unsafe` / `effortlessbuilding:drag_safe` override the result (both empty by default).
- Guard: `PlacementRecorder` (fed by `MixinLevel`) records block changes at other positions while one entry is placed. If a block still occupies a foreign cell, the remaining copies of that item are skipped and a warning is logged; that is a classifier gap and should get a test.
- Server config `dragSafetyEnabled` (default `true`) turns detection off; doors and beds stay excluded either way.
- `/effortlessbuilding dragsafety dump` writes the sorted verdict table plus SHA-256 (over id, verdict, signals) to `<server>/effortlessbuilding/`; `/effortlessbuilding dragsafety explain <block>` shows one verdict.
- Game tests (`neoforge/src/gametest`, not shipped in the jar) cover vanilla allow/deny lists, the guard, determinism and a full placement probe of every block item. To include the compat matrix, put Mekanism, Mekanism Generators and Create into `neoforge/runs/gameTestServer/mods` and run with a NeoForge version they accept, e.g. `-Pneoforge_version=21.1.219`.
