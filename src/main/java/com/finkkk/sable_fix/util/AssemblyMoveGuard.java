package com.finkkk.sable_fix.util;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;

/**
 * 保存当前服务端线程上的 Sable 方块搬运上下文。
 *
 * <p>上下文只在 {@code moveBlocks} 调用期间存在，并精确记录本次搬运的源坐标和目标坐标，
 * 因此不会影响结构外方块以及正常挖掘、收割产生的掉落物。</p>
 */
public final class AssemblyMoveGuard {

    private static final ThreadLocal<Deque<MoveContext>> CONTEXTS = new ThreadLocal<>();

    private AssemblyMoveGuard() {
    }

    public static void begin(ServerLevel sourceLevel,
                             SubLevelAssemblyHelper.AssemblyTransform transform,
                             Iterable<BlockPos> blocks,
                             boolean suppressDrops,
                             boolean skipShapeUpdates,
                             boolean deferInventoryClear) {
        LongSet sourcePositions = null;
        LongSet destinationPositions = null;

        if (suppressDrops) {
            int expectedSize = blocks instanceof Collection<?> collection
                    ? collection.size()
                    : 16;
            sourcePositions = new LongOpenHashSet(expectedSize);
            destinationPositions = new LongOpenHashSet(expectedSize);

            for (BlockPos block : blocks) {
                sourcePositions.add(block.asLong());
                destinationPositions.add(transform.apply(block).asLong());
            }
        }

        Deque<MoveContext> contexts = CONTEXTS.get();
        if (contexts == null) {
            contexts = new ArrayDeque<>();
            CONTEXTS.set(contexts);
        }

        contexts.push(new MoveContext(
                sourceLevel,
                transform.getLevel(),
                sourcePositions,
                destinationPositions,
                skipShapeUpdates,
                deferInventoryClear ? new ArrayList<>() : null
        ));
    }

    public static void end() {
        Deque<MoveContext> contexts = CONTEXTS.get();
        if (contexts == null) {
            return;
        }

        if (!contexts.isEmpty()) {
            contexts.pop();
        }

        if (contexts.isEmpty()) {
            CONTEXTS.remove();
        }
    }

    public static boolean shouldSuppressDrop(Level level, BlockPos pos) {
        Deque<MoveContext> contexts = CONTEXTS.get();
        if (contexts == null) {
            return false;
        }

        long packedPos = pos.asLong();
        for (MoveContext context : contexts) {
            if (context.containsDropPosition(level, packedPos)) {
                return true;
            }
        }

        return false;
    }

    public static boolean shouldSkipShapeUpdates() {
        Deque<MoveContext> contexts = CONTEXTS.get();
        return contexts != null
                && !contexts.isEmpty()
                && contexts.peek().skipShapeUpdates();
    }

    public static boolean deferInventoryClear(BlockEntity blockEntity) {
        Deque<MoveContext> contexts = CONTEXTS.get();
        if (contexts == null || contexts.isEmpty()) {
            return false;
        }

        List<BlockEntity> deferred = contexts.peek().deferredClearBlockEntities();
        if (deferred == null) {
            return false;
        }

        deferred.add(blockEntity);
        return true;
    }

    public static void flushDeferredInventoryClears() {
        Deque<MoveContext> contexts = CONTEXTS.get();
        if (contexts == null || contexts.isEmpty()) {
            return;
        }

        List<BlockEntity> deferred = contexts.peek().deferredClearBlockEntities();
        if (deferred == null || deferred.isEmpty()) {
            return;
        }

        List<BlockEntity> pending = new ArrayList<>(deferred);
        deferred.clear();
        InventoryClearHelper.clearDeferredBlockEntities(pending);
    }

    private record MoveContext(Level sourceLevel,
                               Level destinationLevel,
                               LongSet sourcePositions,
                               LongSet destinationPositions,
                               boolean skipShapeUpdates,
                               List<BlockEntity> deferredClearBlockEntities) {

        private boolean containsDropPosition(Level level, long packedPos) {
            return (level == sourceLevel
                    && sourcePositions != null
                    && sourcePositions.contains(packedPos))
                    || (level == destinationLevel
                    && destinationPositions != null
                    && destinationPositions.contains(packedPos));
        }
    }
}
