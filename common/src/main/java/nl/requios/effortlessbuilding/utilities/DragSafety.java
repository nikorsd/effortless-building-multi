package nl.requios.effortlessbuilding.utilities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import nl.requios.effortlessbuilding.Constants;
import nl.requios.effortlessbuilding.config.ServerConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Decides whether a block may be placed in bulk (build modes, modifiers, Randomizer Tool).
 *
 * <p>A block is drag-safe when placing it affects only its own cell. Blocks that claim space outside
 * their cell (multi-part blocks such as doors and beds, bounding-box machines such as the Mekanism
 * Digital Miner, oversized blocks such as the Create Chain Conveyor) fuse into broken structures when
 * placed next to each other, so they are left to vanilla single placement.
 *
 * <p>The verdict is a pure function of the block's class, its block states and the two override tags.
 * It never reads world state, so client and server always agree and the result is reproducible.
 */
public final class DragSafety {

    /** Forces a block to be drag-safe, regardless of the detected signals. */
    public static final TagKey<Block> DRAG_SAFE = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "drag_safe"));

    /** Forces a block to be drag-unsafe. Takes precedence over {@link #DRAG_SAFE}. */
    public static final TagKey<Block> DRAG_UNSAFE = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "drag_unsafe"));

    /**
     * Overhang in blocks tolerated before a block counts as claiming a neighbour cell. Measured with
     * Minecraft 1.21.1, Mekanism 10.7.19 and Create 6.0.10: single-cell blocks overhang at most 0.1875
     * (lectern 0.125, Create cuckoo clock 0.1875), blocks reaching into neighbour cells start at 0.3125
     * (Create belt tunnel; chain conveyor 0.625, Mekanism bounding-box machines 0.5 to 3.7).
     */
    private static final double OVERHANG_LIMIT = 0.25;

    /** Static signals only depend on classes and block states, which are fixed once registries are frozen. */
    private static final Map<Block, Set<Signal>> STATIC_SIGNALS = new ConcurrentHashMap<>();

    /** A reason why a block is or is not drag-safe. */
    public enum Signal {
        /** A state property splits the block into several cells (door halves, bed parts, tall plants). */
        MULTIPART_PROPERTY(false),
        /** The outline shape of at least one state reaches outside the block's own cell. */
        SHAPE_EXCEEDS_CELL(false),
        /** The shape could not be computed without a world; treated as unsafe (fail closed). */
        SHAPE_ERROR(false),
        /** The block is in {@link #DRAG_UNSAFE}. */
        TAG_UNSAFE(false),
        /** The block is in {@link #DRAG_SAFE}. */
        TAG_SAFE(true);

        private final boolean forcesSafe;

        Signal(boolean forcesSafe) {
            this.forcesSafe = forcesSafe;
        }
    }

    /**
     * Result of the classification.
     *
     * @param safe    whether the block may be placed in bulk
     * @param signals every signal that applies to the block, including overridden ones
     */
    public record Verdict(boolean safe, Set<Signal> signals) {
    }

    private DragSafety() {
    }

    /**
     * Returns whether bulk placement is allowed for the given item.
     *
     * @param item the block item the player wants to place
     * @return {@code true} if the item may be dragged. With drag safety disabled in the server config,
     *         only multi-part blocks (doors, beds, tall plants) stay excluded, as before this feature.
     */
    public static boolean isDragSafe(BlockItem item) {
        if (!ServerConfig.INSTANCE.dragSafetyEnabled) {
            return !STATIC_SIGNALS.computeIfAbsent(item.getBlock(), DragSafety::computeStaticSignals)
                    .contains(Signal.MULTIPART_PROPERTY);
        }
        return classify(item.getBlock()).safe();
    }

    /**
     * Classifies a block.
     *
     * <p>Precedence: {@link Signal#TAG_UNSAFE} > {@link Signal#TAG_SAFE} > detected signals.
     *
     * @param block the block to classify
     * @return the verdict with all applying signals
     */
    public static Verdict classify(Block block) {
        Set<Signal> signals = EnumSet.noneOf(Signal.class);
        signals.addAll(STATIC_SIGNALS.computeIfAbsent(block, DragSafety::computeStaticSignals));
        BlockState defaultState = block.defaultBlockState();
        if (defaultState.is(DRAG_UNSAFE)) signals.add(Signal.TAG_UNSAFE);
        if (defaultState.is(DRAG_SAFE)) signals.add(Signal.TAG_SAFE);

        boolean safe;
        if (signals.contains(Signal.TAG_UNSAFE)) {
            safe = false;
        } else if (signals.contains(Signal.TAG_SAFE)) {
            safe = true;
        } else {
            safe = signals.stream().allMatch(signal -> signal.forcesSafe);
        }
        return new Verdict(safe, Collections.unmodifiableSet(signals));
    }

    private static Set<Signal> computeStaticSignals(Block block) {
        Set<Signal> signals = EnumSet.noneOf(Signal.class);
        BlockState defaultState = block.defaultBlockState();
        for (var property : defaultState.getProperties()) {
            if (property.getValueClass() == DoubleBlockHalf.class || property.getValueClass() == BedPart.class) {
                signals.add(Signal.MULTIPART_PROPERTY);
                break;
            }
        }

        try {
            if (maxOverhang(block) > OVERHANG_LIMIT) signals.add(Signal.SHAPE_EXCEEDS_CELL);
        } catch (RuntimeException e) {
            // Some modded shapes need a real world; without one we cannot prove the block is safe.
            Constants.LOG.debug("[EffortlessBuilding] Drag safety shape check failed for {}",
                    BuiltInRegistries.BLOCK.getKey(block), e);
            signals.add(Signal.SHAPE_ERROR);
        }
        return Collections.unmodifiableSet(signals);
    }

    /**
     * Returns how far the outline of any state of the block reaches outside its own cell.
     *
     * <p>Random render offsets (bamboo, grass, flowers) are visual jitter, not extra space. Some blocks
     * bake the offset into their outline, others do not, so for blocks with an offset the smaller of the
     * two readings (with and without the offset removed) is used.
     *
     * @param block the block to inspect
     * @return the largest overhang in blocks over all states and directions, {@code 0} if it stays inside
     * @throws RuntimeException if a shape cannot be computed without a world
     */
    public static double maxOverhang(Block block) {
        double max = 0;
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty());
            double overhang = overhang(shape);
            var offset = state.getOffset(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (!offset.equals(net.minecraft.world.phys.Vec3.ZERO)) {
                overhang = Math.min(overhang, overhang(shape.move(-offset.x, -offset.y, -offset.z)));
            }
            max = Math.max(max, overhang);
        }
        return max;
    }

    private static double overhang(VoxelShape shape) {
        if (shape.isEmpty()) return 0;
        AABB b = shape.bounds();
        double below = Math.max(Math.max(-b.minX, -b.minY), -b.minZ);
        double above = Math.max(Math.max(b.maxX - 1, b.maxY - 1), b.maxZ - 1);
        return Math.max(0, Math.max(below, above));
    }

    /**
     * Builds the verdict table for every block that has a block item, sorted by registry id.
     *
     * @return one CSV line per block: {@code id;SAFE|UNSAFE;signal|signal;itemClass}
     */
    public static List<String> buildTable() {
        return buildTable(BuiltInRegistries.ITEM.stream()
                .filter(item -> item instanceof BlockItem)
                .map(item -> (BlockItem) item)
                .toList());
    }

    /**
     * Builds the verdict table for the given items. The input order does not influence the result.
     *
     * @param items the block items to classify
     * @return one sorted CSV line per distinct block
     */
    public static List<String> buildTable(Collection<BlockItem> items) {
        // Several items can place the same block; collect all their classes so input order cannot matter.
        Map<Block, java.util.TreeSet<String>> itemClasses = new java.util.HashMap<>();
        for (BlockItem item : items) {
            itemClasses.computeIfAbsent(item.getBlock(), block -> new java.util.TreeSet<>()).add(item.getClass().getName());
        }
        Map<String, String> lines = new java.util.TreeMap<>();
        for (var entry : itemClasses.entrySet()) {
            String id = BuiltInRegistries.BLOCK.getKey(entry.getKey()).toString();
            Verdict verdict = classify(entry.getKey());
            String signals = verdict.signals().stream().map(Enum::name).sorted().collect(Collectors.joining("|"));
            lines.put(id, id + ";" + (verdict.safe() ? "SAFE" : "UNSAFE") + ";" + signals
                    + ";" + String.join("|", entry.getValue()));
        }
        return new ArrayList<>(lines.values());
    }

    /**
     * Computes the SHA-256 over id, verdict and signals of every line. The item class column is
     * diagnostic only and left out, because loaders may replace vanilla item classes.
     *
     * @param table lines from {@link #buildTable()}
     * @return lowercase hex digest
     */
    public static String hash(List<String> table) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String line : table) {
                digest.update(line.substring(0, line.lastIndexOf(';')).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
        }
    }
}
