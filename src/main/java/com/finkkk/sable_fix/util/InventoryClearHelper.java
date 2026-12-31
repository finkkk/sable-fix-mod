package com.finkkk.sable_fix.util;

import com.finkkk.sable_fix.SableFixMod;
import com.finkkk.sable_fix.config.SableFixConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Clearable;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** 在 Sable 保存方块实体 NBT 后，清理仍留在原位置的库存数据。 */
public final class InventoryClearHelper {

    private static final String CREATE_TABLE_CLOTH_BE =
            "com.simibubi.create.content.logistics.tableCloth.TableClothBlockEntity";
    private static final String CREATE_TABLE_CLOTH_ITEMS_FIELD = "manuallyAddedItems";
    private static final String SOPHISTICATED_BACKPACK_BE =
            "net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackBlockEntity";
    private static final Direction[] CAPABILITY_SIDES = Direction.values();

    private static final ClassValue<Boolean> SOPHISTICATED_BACKPACK_TYPES = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return isClassOrSubclass(type, SOPHISTICATED_BACKPACK_BE);
        }
    };

    private static volatile boolean tableClothFieldResolved;
    private static volatile Field tableClothItemsField;
    private static volatile boolean tableClothFieldWarningLogged;

    private InventoryClearHelper() {
    }

    public static void clearInventory(Object object) {
        clearInventory(object, Clearable::tryClear);
    }

    public static void clearInventory(Object object, Consumer<Object> originalCall) {
        if (object == null) {
            return;
        }

        if (object instanceof BlockEntity blockEntity) {
            Set<IItemHandler> seenHandlers = Collections.newSetFromMap(new IdentityHashMap<>());
            clearExtraBlockEntityInventories(blockEntity, seenHandlers);
        }

        // 无论额外兼容修复是否成功，都会执行原本的调用（可能被 SableAssemblyFix 等模组拦截，或默认的 Clearable.tryClear）。
        invokeOriginalClear(object, originalCall);
    }

    public static void invokeOriginalClear(Object object, Consumer<Object> originalCall) {
        try {
            originalCall.accept(object);
        } catch (Exception exception) {
            SableFixMod.LOGGER.error("[SableFix] Sable Clearable cleanup failed", exception);
        }
    }

    public static void clearDeferredBlockEntities(List<BlockEntity> blockEntities) {
        Set<BlockEntity> seenBlockEntities = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<IItemHandler> seenHandlers = Collections.newSetFromMap(new IdentityHashMap<>());

        for (BlockEntity blockEntity : blockEntities) {
            if (blockEntity == null || !seenBlockEntities.add(blockEntity) || blockEntity.isRemoved()) {
                continue;
            }

            Level level = blockEntity.getLevel();
            if (level == null || level.getBlockEntity(blockEntity.getBlockPos()) != blockEntity) {
                continue;
            }

            clearExtraBlockEntityInventories(blockEntity, seenHandlers);
        }
    }

    private static void clearExtraBlockEntityInventories(BlockEntity blockEntity, Set<IItemHandler> seenHandlers) {
        if (SableFixConfig.createTableClothCompatibility()) {
            try {
                clearCreateTableCloth(blockEntity);
            } catch (Exception exception) {
                SableFixMod.LOGGER.error(
                        "[SableFix] Failed to clear Create table cloth items at {}",
                        blockEntity.getBlockPos(),
                        exception
                );
            }
        }

        if (SableFixConfig.fixInventoryDuplication()) {
            try {
                clearBlockEntityInventories(blockEntity, seenHandlers);
            } catch (Exception exception) {
                SableFixMod.LOGGER.error(
                        "[SableFix] Failed to clear block entity inventory at {}",
                        blockEntity.getBlockPos(),
                        exception
                );
            }
        }
    }

    private static void clearBlockEntityInventories(BlockEntity blockEntity, Set<IItemHandler> seenHandlers) {
        boolean changed = false;

        if (blockEntity instanceof RandomizableContainer randomizableContainer) {
            randomizableContainer.setLootTable(null);
            changed = true;
        }

        if (blockEntity instanceof Container container) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                if (!container.getItem(slot).isEmpty()) {
                    container.setItem(slot, ItemStack.EMPTY);
                    changed = true;
                }
            }
        }

        boolean preserveBackpack = SableFixConfig.sophisticatedBackpacksCompatibility()
                && SOPHISTICATED_BACKPACK_TYPES.get(blockEntity.getClass());
        if (!preserveBackpack) {
            changed |= clearItemHandlerCapabilities(blockEntity, seenHandlers);
        }

        if (changed) {
            blockEntity.setChanged();
        }
    }

    private static void clearCreateTableCloth(BlockEntity blockEntity) throws IllegalAccessException {
        if (!CREATE_TABLE_CLOTH_BE.equals(blockEntity.getClass().getName())) {
            return;
        }

        Field field = getTableClothItemsField(blockEntity.getClass());
        if (field == null) {
            warnMissingTableClothField(blockEntity);
            return;
        }

        Object value = field.get(blockEntity);
        if (value instanceof List<?> list) {
            if (!list.isEmpty()) {
                list.clear();
                blockEntity.setChanged();
            }
            return;
        }

        SableFixMod.LOGGER.warn(
                "[SableFix] Create table cloth field '{}' is not a List. value={}, pos={}",
                CREATE_TABLE_CLOTH_ITEMS_FIELD,
                value == null ? "null" : value.getClass().getName(),
                blockEntity.getBlockPos()
        );
    }

    private static Field getTableClothItemsField(Class<?> type) {
        if (tableClothFieldResolved) {
            return tableClothItemsField;
        }

        synchronized (InventoryClearHelper.class) {
            if (!tableClothFieldResolved) {
                Field field = findField(type, CREATE_TABLE_CLOTH_ITEMS_FIELD);
                if (field != null && field.trySetAccessible()) {
                    tableClothItemsField = field;
                }
                tableClothFieldResolved = true;
            }
        }

        return tableClothItemsField;
    }

    private static void warnMissingTableClothField(BlockEntity blockEntity) {
        if (tableClothFieldWarningLogged) {
            return;
        }

        synchronized (InventoryClearHelper.class) {
            if (!tableClothFieldWarningLogged) {
                SableFixMod.LOGGER.warn(
                        "[SableFix] Create table cloth detected, but field '{}' was not found. class={}, pos={}",
                        CREATE_TABLE_CLOTH_ITEMS_FIELD,
                        blockEntity.getClass().getName(),
                        blockEntity.getBlockPos()
                );
                tableClothFieldWarningLogged = true;
            }
        }
    }

    private static Field findField(Class<?> type, String fieldName) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static boolean isClassOrSubclass(Class<?> type, String className) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (className.equals(current.getName())) {
                return true;
            }
            current = current.getSuperclass();
        }
        return false;
    }

    private static boolean clearItemHandlerCapabilities(BlockEntity blockEntity, Set<IItemHandler> seenHandlers) {
        Level level = blockEntity.getLevel();
        if (level == null) {
            return false;
        }

        BlockPos pos = blockEntity.getBlockPos();
        boolean changed = clearHandler(
                blockEntity,
                level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null),
                seenHandlers
        );

        for (Direction direction : CAPABILITY_SIDES) {
            changed |= clearHandler(
                    blockEntity,
                    level.getCapability(Capabilities.ItemHandler.BLOCK, pos, direction),
                    seenHandlers
            );
        }

        return changed;
    }

    private static boolean clearHandler(BlockEntity blockEntity, IItemHandler handler, Set<IItemHandler> seenHandlers) {
        if (handler == null || !seenHandlers.add(handler)) {
            return false;
        }

        if (handler instanceof InvWrapper invWrapper) {
            Container wrapped = invWrapper.getInv();
            if (wrapped == blockEntity
                    || (blockEntity instanceof Container && wrapped instanceof CompoundContainer)) {
                return false;
            }
        }

        boolean changed = false;
        if (handler instanceof IItemHandlerModifiable modifiable) {
            for (int slot = 0; slot < modifiable.getSlots(); slot++) {
                if (!modifiable.getStackInSlot(slot).isEmpty()) {
                    modifiable.setStackInSlot(slot, ItemStack.EMPTY);
                    changed = true;
                }
            }
            return changed;
        }

        for (int slot = 0; slot < handler.getSlots(); slot++) {
            while (true) {
                ItemStack before = handler.getStackInSlot(slot);
                if (before.isEmpty()) {
                    break;
                }

                int beforeCount = before.getCount();
                ItemStack extracted = handler.extractItem(slot, Integer.MAX_VALUE, false);
                if (extracted.isEmpty()) {
                    break;
                }

                changed = true;
                ItemStack after = handler.getStackInSlot(slot);
                if (!after.isEmpty()
                        && after.getCount() >= beforeCount
                        && ItemStack.isSameItemSameComponents(before, after)) {
                    break;
                }
            }
        }

        return changed;
    }
}
