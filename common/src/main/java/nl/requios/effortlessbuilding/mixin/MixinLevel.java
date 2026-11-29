package nl.requios.effortlessbuilding.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import nl.requios.effortlessbuilding.utilities.PlacementRecorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public class MixinLevel {

    // Feeds the drag-safety guard; a no-op unless a build placement is being recorded on this thread.
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"))
    private void effortlessbuilding$recordPlacement(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                                    CallbackInfoReturnable<Boolean> cir) {
        PlacementRecorder.onSetBlock((Level) (Object) this, pos, state);
    }
}
