package nl.requios.effortlessbuilding.utilities;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Records whether placing one block entry also occupied other positions.
 *
 * <p>A foreign occupation is a block change at a position other than the entry's own, where the block
 * type changes to a non-air block (bounding blocks, second halves, extra parts). Property-only changes
 * from neighbour shape updates (panes, fences, walls connecting) and removals to air (a torch losing
 * support) are not counted, because sequential vanilla placement produces exactly the same changes.
 *
 * <p>Recording is thread-confined and only active between {@link #begin} and {@link #end} on the server
 * thread that performs the placement.
 */
public final class PlacementRecorder {

    private static final ThreadLocal<Recording> ACTIVE = new ThreadLocal<>();

    private PlacementRecorder() {
    }

    /**
     * Starts recording for one entry placement.
     *
     * @param level  the level the entry is placed in
     * @param target the entry's own position, which is never counted as foreign
     */
    public static void begin(Level level, BlockPos target) {
        ACTIVE.set(new Recording(level, target.immutable()));
    }

    /**
     * Stops recording.
     *
     * @return the positions that were foreign-occupied during the placement, in recording order
     */
    public static List<BlockPos> end() {
        Recording recording = ACTIVE.get();
        ACTIVE.remove();
        return recording == null ? List.of() : Collections.unmodifiableList(recording.foreign);
    }

    /**
     * Called before every {@link Level#setBlock(BlockPos, BlockState, int, int)}.
     *
     * @param level    the level being changed
     * @param pos      the position being changed
     * @param newState the state that is about to be set
     */
    public static void onSetBlock(Level level, BlockPos pos, BlockState newState) {
        Recording recording = ACTIVE.get();
        if (recording == null || recording.level != level || recording.target.equals(pos)) return;
        if (newState.isAir()) return;
        BlockState oldState = level.getBlockState(pos);
        if (oldState.getBlock() != newState.getBlock()) {
            recording.foreign.add(pos.immutable());
        }
    }

    private record Recording(Level level, BlockPos target, List<BlockPos> foreign) {
        Recording(Level level, BlockPos target) {
            this(level, target, new ArrayList<>());
        }
    }
}
