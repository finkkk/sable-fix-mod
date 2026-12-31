package com.finkkk.sable_fix.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.finkkk.sable_fix.config.SableFixConfig;
import com.finkkk.sable_fix.util.AssemblyMoveGuard;
import com.finkkk.sable_fix.util.InventoryClearHelper;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SubLevelAssemblyHelper.class, remap = false)
public abstract class SubLevelAssemblyHelperMixin {

    @WrapMethod(method = "moveBlocks")
    private static void sableFix$guardMoveBlocks(ServerLevel level,
                                                 SubLevelAssemblyHelper.AssemblyTransform transform,
                                                 Iterable<BlockPos> blocks,
                                                 Operation<Void> original) {
        boolean suppressDrops = SableFixConfig.fixAssemblyBlockDrops();
        boolean skipShapeUpdates = SableFixConfig.fixAttachedBlockDuplication();
        boolean deferInventoryClear = SableFixConfig.fixInventoryDuplication()
                || SableFixConfig.createTableClothCompatibility();
        if (!suppressDrops && !skipShapeUpdates && !deferInventoryClear) {
            original.call(level, transform, blocks);
            return;
        }

        AssemblyMoveGuard.begin(
                level,
                transform,
                blocks,
                suppressDrops,
                skipShapeUpdates,
                deferInventoryClear
        );

        try {
            original.call(level, transform, blocks);
        } finally {
            AssemblyMoveGuard.end();
        }
    }

    @WrapOperation(
            method = "moveBlocks",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/Clearable;tryClear(Ljava/lang/Object;)V"
            ),
            require = 1
    )
    private static void sableFix$tryClear(Object object, Operation<Void> original) {
        if (object instanceof BlockEntity blockEntity
                && AssemblyMoveGuard.deferInventoryClear(blockEntity)) {
            InventoryClearHelper.invokeOriginalClear(object, original::call);
            return;
        }

        InventoryClearHelper.clearInventory(object, original::call);
    }

    @Inject(
            method = "moveBlocks",
            at = @At(
                    value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/platform/SableAssemblyPlatform;setIgnoreOnPlace(Lnet/minecraft/world/level/Level;Z)V",
                    ordinal = 1,
                    shift = At.Shift.AFTER
            ),
            require = 1
    )
    private static void sableFix$flushDeferredInventoryClears(CallbackInfo ci) {
        AssemblyMoveGuard.flushDeferredInventoryClears();
    }

    @ModifyArg(
            method = "moveBlocks",
            at = @At(
                    value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/api/SubLevelAssemblyHelper;markAndNotifyBlock(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;II)V"
            ),
            index = 5,
            require = 1
    )
    private static int sableFix$skipAssemblyShapeUpdates(int flags) {
        // moveBlocks has already copied every BlockState verbatim. Re-running shape
        // propagation here can make support-dependent blocks (dust, crops, rails,
        // torches, buttons, etc.) briefly break and drop an item while their copied
        // state remains in the destination, duplicating the block on every move.
        return AssemblyMoveGuard.shouldSkipShapeUpdates()
                ? flags | Block.UPDATE_KNOWN_SHAPE
                : flags;
    }
}
