package nl.requios.effortlessbuilding.compat.opac;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import nl.requios.effortlessbuilding.Constants;
import nl.requios.effortlessbuilding.platform.Services;
import org.jetbrains.annotations.Nullable;

/**
 * Safe bridge into Open Parties and Claims (OPAC) for blocking builds inside claims
 * the player has no access to.
 *
 * <p>All public methods guard against OPAC being absent — call {@link #isAvailable()}
 * first, or just call the methods directly (they return {@code false} = allowed when
 * OPAC is missing). The OPAC class references live in the private {@link Internal}
 * class so that {@code NoClassDefFoundError} is impossible unless OPAC is actually installed.
 *
 * <p>Server-side only: the checks require a {@link ServerLevel} / {@link MinecraftServer},
 * so callers must ensure the pipeline is running on the logical server before using these.
 */
public class OPACIntegration {

    private static final String OPAC_MOD_ID = "openpartiesandclaims";
    private static boolean initialized = false;
    private static boolean available = false;

    /**
     * Call once during common setup (e.g. {@link nl.requios.effortlessbuilding.CommonClass#init()}).
     * Safe to call multiple times.
     */
    public static void init() {
        if (initialized) return;
        initialized = true;

        if (!Services.PLATFORM.isModLoaded(OPAC_MOD_ID)) {
            return;
        }

        try {
            available = true;
            Constants.LOG.info("[OPAC] Open Parties and Claims detected — claim protection enabled.");
        } catch (Throwable t) {
            Constants.LOG.warn("[OPAC] Failed to initialize OPAC integration", t);
            available = false;
        }
    }

    /** Returns {@code true} if OPAC is loaded and the integration is usable. */
    public static boolean isAvailable() {
        return available;
    }

    /**
     * Whether placing {@code state} at {@code pos} is denied by claim protection.
     *
     * <p>Returns {@code false} (allowed) when OPAC is absent or claims are disabled.
     *
     * @return {@code true} if the placement must be blocked.
     */
    public static boolean isPlaceDenied(Player player, ServerLevel level, BlockPos pos, @Nullable BlockState state) {
        if (!available) return false;
        return Internal.checkPlace(player, level, pos, state);
    }

    /**
     * Whether breaking at {@code pos} is denied by claim protection.
     *
     * <p>Returns {@code false} (allowed) when OPAC is absent or claims are disabled.
     *
     * @return {@code true} if the breaking must be blocked.
     */
    public static boolean isBreakDenied(Player player, ServerLevel level, BlockPos pos, @Nullable BlockState state) {
        if (!available) return false;
        return Internal.checkBreak(player, level, pos, state);
    }

    private static class Internal {

        static boolean checkPlace(Player player, ServerLevel level, BlockPos pos, @Nullable BlockState state) {
            try {
                MinecraftServer server = level.getServer();
                var protection = xaero.pac.common.server.api.OpenPACServerAPI.get(server).getChunkProtection();
                // Blocked when this returns true. The block state may be null (most build modes), which OPAC tolerates.
                return protection.onEntityPlaceBlock(state, player, level, pos);
            } catch (Throwable t) {
                Constants.LOG.warn("[OPAC] Error while checking place protection; allowing build", t);
                return false;
            }
        }

        static boolean checkBreak(Player player, ServerLevel level, BlockPos pos, @Nullable BlockState state) {
            try {
                MinecraftServer server = level.getServer();
                var protection = xaero.pac.common.server.api.OpenPACServerAPI.get(server).getChunkProtection();
                // breaking = true, no held item / no chat messages / skip already-targeted exceptions.
                return protection.onBlockInteraction(player, InteractionHand.MAIN_HAND, null, level, pos, Direction.UP, true, false, true);
            } catch (Throwable t) {
                Constants.LOG.warn("[OPAC] Error while checking break protection; allowing build", t);
                return false;
            }
        }
    }
}
