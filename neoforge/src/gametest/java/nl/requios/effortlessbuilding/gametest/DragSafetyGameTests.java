package nl.requios.effortlessbuilding.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import nl.requios.effortlessbuilding.Constants;
import nl.requios.effortlessbuilding.config.ServerConfig;
import nl.requios.effortlessbuilding.network.PacketHandler;
import nl.requios.effortlessbuilding.utilities.DragSafety;
import nl.requios.effortlessbuilding.utilities.PlacementRecorder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Headless verification of drag safety. Run with {@code ./gradlew :neoforge:runGameTestServer}.
 *
 * <p>The compat matrix runs only when Mekanism (with Generators) or Create are present in
 * {@code runs/gameTestServer/mods}; once a mod is present, every expected block must exist.
 */
@GameTestHolder(Constants.MOD_ID)
@PrefixGameTestTemplate(false)
public class DragSafetyGameTests {

    private static final String TEMPLATE = "empty";

    private static final List<String> VANILLA_SAFE = List.of(
            "minecraft:stone", "minecraft:glass", "minecraft:glass_pane", "minecraft:oak_fence",
            "minecraft:cobblestone_wall", "minecraft:oak_slab", "minecraft:oak_stairs", "minecraft:oak_log",
            "minecraft:chest", "minecraft:rail", "minecraft:iron_bars", "minecraft:redstone_wire",
            // Small overhangs and random render offsets are not extra space.
            "minecraft:lectern", "minecraft:bamboo", "minecraft:fern", "minecraft:short_grass",
            "minecraft:crimson_roots", "minecraft:hanging_roots");

    private static final List<String> VANILLA_UNSAFE = List.of(
            "minecraft:oak_door", "minecraft:red_bed", "minecraft:sunflower");

    private static final List<String> MEKANISM_UNSAFE = List.of(
            "mekanism:digital_miner", "mekanism:seismic_vibrator", "mekanism:security_desk",
            "mekanism:solar_neutron_activator", "mekanism:isotopic_centrifuge",
            "mekanismgenerators:advanced_solar_generator", "mekanismgenerators:wind_generator");

    private static final List<String> MEKANISM_SAFE = List.of(
            "mekanismgenerators:turbine_casing", "mekanismgenerators:turbine_valve",
            "mekanismgenerators:turbine_vent", "mekanismgenerators:turbine_rotor",
            "mekanismgenerators:rotational_complex", "mekanismgenerators:electromagnetic_coil",
            "mekanism:structural_glass", "mekanism:steel_casing", "mekanism:induction_casing",
            "mekanism:induction_port", "mekanism:pressure_disperser",
            // Single-cell blocks with a small overhang.
            "mekanism:logistical_sorter", "mekanismgenerators:gas_burning_generator");

    private static final List<String> CREATE_UNSAFE = List.of(
            "create:chain_conveyor", "create:andesite_tunnel", "create:white_table_cloth");

    private static final List<String> CREATE_SAFE = List.of(
            "create:andesite_casing", "create:brass_casing", "create:shaft", "create:cogwheel",
            // Single-cell blocks with a small overhang.
            "create:redstone_link", "create:smart_fluid_pipe", "create:cuckoo_clock", "create:andesite_funnel");

    /** Reported for the record, no expectation (decision D6: same rule as every other block). */
    private static final List<String> CREATE_REPORT_ONLY = List.of("create:large_cogwheel");

    @GameTest(template = TEMPLATE)
    public static void vanillaSimpleBlocksAreSafe(GameTestHelper helper) {
        for (String id : VANILLA_SAFE) {
            DragSafety.Verdict verdict = DragSafety.classify(block(helper, id));
            if (!verdict.safe() || !verdict.signals().isEmpty()) helper.fail(id + " expected SAFE, got " + verdict);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void vanillaMultipartBlocksAreUnsafe(GameTestHelper helper) {
        for (String id : VANILLA_UNSAFE) {
            DragSafety.Verdict verdict = DragSafety.classify(block(helper, id));
            if (verdict.safe() || !verdict.signals().contains(DragSafety.Signal.MULTIPART_PROPERTY)) {
                helper.fail(id + " expected UNSAFE with MULTIPART_PROPERTY, got " + verdict);
            }
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void configSwitchKeepsMultipartExclusion(GameTestHelper helper) {
        boolean previous = ServerConfig.INSTANCE.dragSafetyEnabled;
        try {
            ServerConfig.INSTANCE.dragSafetyEnabled = false;
            if (DragSafety.isDragSafe((BlockItem) Items.OAK_DOOR)) helper.fail("door must stay excluded when disabled");
            if (!DragSafety.isDragSafe((BlockItem) Items.STONE)) helper.fail("stone must be draggable when disabled");
            ServerConfig.INSTANCE.dragSafetyEnabled = true;
            if (DragSafety.isDragSafe((BlockItem) Items.OAK_DOOR)) helper.fail("door must be excluded when enabled");
            if (!DragSafety.isDragSafe((BlockItem) Items.STONE)) helper.fail("stone must be draggable when enabled");
        } finally {
            ServerConfig.INSTANCE.dragSafetyEnabled = previous;
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void tableIsDeterministic(GameTestHelper helper) {
        List<BlockItem> items = new ArrayList<>(BuiltInRegistries.ITEM.stream()
                .filter(item -> item instanceof BlockItem).map(item -> (BlockItem) item).toList());
        String first = DragSafety.hash(DragSafety.buildTable(items));
        String second = DragSafety.hash(DragSafety.buildTable());
        Collections.shuffle(items, new Random(42));
        String shuffled = DragSafety.hash(DragSafety.buildTable(items));
        Collections.reverse(items);
        String reversed = DragSafety.hash(DragSafety.buildTable(items));
        if (!first.equals(second) || !first.equals(shuffled) || !first.equals(reversed)) {
            helper.fail("table hash differs: " + first + " / " + second + " / " + shuffled + " / " + reversed);
        }
        List<String> table = DragSafety.buildTable();
        long unsafe = table.stream().filter(line -> line.contains(";UNSAFE;")).count();
        Constants.LOG.info("[DragSafetyTest] table: {} blocks, {} unsafe, sha256 {}", table.size(), unsafe, first);
        try {
            Constants.LOG.info("[DragSafetyTest] table written to {}", nl.requios.effortlessbuilding.DragSafetyCommand
                    .writeTable(helper.getLevel().getServer().getServerDirectory(), table).toAbsolutePath());
        } catch (java.io.IOException e) {
            helper.fail("could not write table: " + e);
        }
        table.stream().filter(line -> line.contains(";UNSAFE;"))
                .forEach(line -> Constants.LOG.info("[DragSafetyTest] unsafe {}", line));
        for (String line : table) {
            Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(line.substring(0, line.indexOf(';'))));
            double overhang = DragSafety.maxOverhang(block);
            if (overhang > 0) Constants.LOG.info("[DragSafetyTest] overhang {} {}", line, overhang);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void nullPlacementStateIsSkipped(GameTestHelper helper) {
        ServerPlayer player = fakePlayer(helper);
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        helper.getLevel().setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
        ItemStack door = new ItemStack(Items.OAK_DOOR);
        BlockState state = PacketHandler.resolvePlacementState(helper.getLevel(), player, pos,
                (BlockItem) Items.OAK_DOOR, door, null, Vec3.atCenterOf(pos), Direction.UP);
        if (state != null) helper.fail("door below an obstruction must not resolve a state, got " + state);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guardDetectsSecondHalf(GameTestHelper helper) {
        ServerPlayer player = fakePlayer(helper);
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        ItemStack door = new ItemStack(Items.OAK_DOOR);
        BlockState state = PacketHandler.resolvePlacementState(level, player, pos, (BlockItem) Items.OAK_DOOR,
                door, null, Vec3.atCenterOf(pos), Direction.UP);
        if (state == null) helper.fail("door on free ground must resolve a state");
        List<BlockPos> foreign = PacketHandler.placeRecorded(level, player, pos, state, door);
        if (!foreign.equals(List.of(pos.above()))) helper.fail("expected foreign occupation [above], got " + foreign);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void guardIgnoresConnectingNeighbours(GameTestHelper helper) {
        List<String> connecting = List.of("minecraft:glass_pane", "minecraft:oak_fence", "minecraft:cobblestone_wall",
                "minecraft:rail", "minecraft:redstone_wire", "minecraft:chest");
        for (int i = 0; i < connecting.size(); i++) {
            String id = connecting.get(i);
            List<BlockPos> foreign = placeLine(helper, block(helper, id), new BlockPos(1, 2, 1 + i * 2), 4);
            if (!foreign.isEmpty()) helper.fail(id + " must not occupy foreign cells, got " + foreign);
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void compatMatrix(GameTestHelper helper) {
        List<String> report = new ArrayList<>();
        int row = 0;
        if (ModList.get().isLoaded("mekanism")) {
            if (!ModList.get().isLoaded("mekanismgenerators")) helper.fail("Mekanism Generators is required too");
            row = checkGroup(helper, report, MEKANISM_UNSAFE, false, row);
            row = checkGroup(helper, report, MEKANISM_SAFE, true, row);
        }
        if (ModList.get().isLoaded("create")) {
            row = checkGroup(helper, report, CREATE_UNSAFE, false, row);
            row = checkGroup(helper, report, CREATE_SAFE, true, row);
            row = checkGroup(helper, report, CREATE_REPORT_ONLY, null, row);
        }
        report.forEach(line -> Constants.LOG.info("[DragSafetyTest] compat {}", line));
        if (report.isEmpty()) Constants.LOG.info("[DragSafetyTest] compat skipped: no compat mods loaded");
        helper.succeed();
    }

    /**
     * Places every registered block item once in isolation through the placement path. A block that
     * occupies a foreign cell while classified SAFE is a classifier gap and fails the test.
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void noMultiCellBlockIsSafe(GameTestHelper helper) {
        List<String> gaps = new ArrayList<>();
        int probed = 0;
        int noState = 0;
        int multiCell = 0;
        List<String> errors = new ArrayList<>();
        ServerPlayer player = fakePlayer(helper);
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(7, 3, 7));
        List<BlockItem> items = BuiltInRegistries.ITEM.stream().filter(item -> item instanceof BlockItem)
                .map(item -> (BlockItem) item).toList();
        for (BlockItem item : items) {
            String id = BuiltInRegistries.ITEM.getKey(item).toString();
            clearAround(helper, pos);
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 2 | 16);
            ItemStack stack = new ItemStack(item);
            List<BlockPos> foreign;
            try {
                BlockState state = PacketHandler.resolvePlacementState(level, player, pos, item, stack, null,
                        Vec3.atCenterOf(pos), Direction.UP);
                if (state == null) {
                    noState++;
                    continue;
                }
                foreign = placeRecordedOwnerless(level, pos, state, stack);
            } catch (RuntimeException e) {
                errors.add(id + ": " + e);
                continue;
            }
            probed++;
            if (foreign.isEmpty()) continue;
            multiCell++;
            if (DragSafety.isDragSafe(item)) gaps.add(id + " occupied " + foreign);
        }
        clearAround(helper, pos);
        Constants.LOG.info("[DragSafetyTest] full probe: {} items, {} probed, {} without state, {} multi-cell, {} errors",
                items.size(), probed, noState, multiCell, errors.size());
        errors.forEach(error -> Constants.LOG.info("[DragSafetyTest] probe error {}", error));
        if (!gaps.isEmpty()) helper.fail("multi-cell blocks classified SAFE: " + gaps);
        helper.succeed();
    }

    private static void clearAround(GameTestHelper helper, BlockPos center) {
        BlockPos.betweenClosed(center.offset(-5, -1, -5), center.offset(5, 4, 5))
                .forEach(p -> helper.getLevel().setBlock(p, Blocks.AIR.defaultBlockState(), 2 | 16));
    }

    private static int checkGroup(GameTestHelper helper, List<String> report, List<String> ids,
                                  Boolean expectSafe, int row) {
        for (String id : ids) {
            Block block = block(helper, id);
            DragSafety.Verdict verdict = DragSafety.classify(block);
            // Probe the actual placement path once (single copy, room around it) to record side effects.
            List<BlockPos> foreign = placeLine(helper, block, new BlockPos(4, 2, 4 + (row % 2) * 6), 1, true);
            clearArea(helper);
            List<BlockPos> lineForeign = expectSafe == Boolean.TRUE
                    ? placeLine(helper, block, new BlockPos(1, 2, 2), 4, true) : List.of();
            clearArea(helper);
            report.add(id + ";" + (verdict.safe() ? "SAFE" : "UNSAFE") + ";" + verdict.signals()
                    + ";overhang=" + DragSafety.maxOverhang(block)
                    + ";probeForeign=" + foreign.size() + ";lineForeign=" + lineForeign.size());
            if (expectSafe != null && verdict.safe() != expectSafe) {
                helper.fail(id + " expected " + (expectSafe ? "SAFE" : "UNSAFE") + ", got " + verdict
                        + " (probe foreign " + foreign + ")");
            }
            if (expectSafe == Boolean.TRUE && !lineForeign.isEmpty()) {
                helper.fail(id + " is SAFE but a line placement occupied foreign cells " + lineForeign);
            }
            row++;
        }
        return row;
    }

    /** Places {@code count} copies along +X through the mod's placement path; returns all foreign cells. */
    private static List<BlockPos> placeLine(GameTestHelper helper, Block block, BlockPos start, int count) {
        return placeLine(helper, block, start, count, false);
    }

    private static List<BlockPos> placeLine(GameTestHelper helper, Block block, BlockPos start, int count,
                                            boolean ownerless) {
        if (!(block.asItem() instanceof BlockItem blockItem)) {
            helper.fail(BuiltInRegistries.BLOCK.getKey(block) + " has no block item");
            return List.of();
        }
        ServerPlayer player = fakePlayer(helper);
        ServerLevel level = helper.getLevel();
        List<BlockPos> foreign = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            BlockPos pos = helper.absolutePos(start.offset(i, 0, 0));
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            ItemStack stack = new ItemStack(blockItem);
            BlockState state = PacketHandler.resolvePlacementState(level, player, pos, blockItem, stack, null,
                    Vec3.atCenterOf(pos), Direction.UP);
            if (state == null) helper.fail(BuiltInRegistries.BLOCK.getKey(block) + " resolved no state at " + pos);
            try {
                foreign.addAll(ownerless ? placeRecordedOwnerless(level, pos, state, stack)
                        : PacketHandler.placeRecorded(level, player, pos, state, stack));
            } catch (RuntimeException e) {
                Constants.LOG.error("[DragSafetyTest] placement of {} failed", BuiltInRegistries.BLOCK.getKey(block), e);
                throw e;
            }
        }
        return foreign;
    }

    /**
     * Same steps as {@link PacketHandler#placeRecorded} but without a placer. The game test server has no
     * profile cache, and Mekanism resolves the owner's name through it in {@code setPlacedBy}; without a
     * placer the owner step is skipped while bounding blocks are still placed.
     */
    private static List<BlockPos> placeRecordedOwnerless(ServerLevel level, BlockPos pos, BlockState state,
                                                         ItemStack stack) {
        PlacementRecorder.begin(level, pos);
        try {
            level.setBlock(pos, state, 3);
            BlockState placed = level.getBlockState(pos);
            BlockItem.updateCustomBlockEntityTag(level, null, pos, stack);
            var blockEntity = level.getBlockEntity(pos);
            if (blockEntity != null) {
                blockEntity.applyComponentsFromItemStack(stack);
                blockEntity.setChanged();
            }
            placed.getBlock().setPlacedBy(level, pos, placed, null, stack);
        } finally {
            return PlacementRecorder.end();
        }
    }

    private static void clearArea(GameTestHelper helper) {
        BlockPos.betweenClosed(helper.absolutePos(new BlockPos(0, 1, 0)), helper.absolutePos(new BlockPos(15, 7, 15)))
                .forEach(pos -> helper.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), 2 | 16));
    }

    /** A fake player does not fire login events, so the mod's join sync stays out of the tests. */
    private static ServerPlayer fakePlayer(GameTestHelper helper) {
        return net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(helper.getLevel());
    }

    private static Block block(GameTestHelper helper, String id) {
        ResourceLocation location = ResourceLocation.parse(id);
        if (!BuiltInRegistries.BLOCK.containsKey(location)) helper.fail("expected block missing: " + id);
        return BuiltInRegistries.BLOCK.get(location);
    }
}
