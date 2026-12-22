package com.betterlagwatch.profiler;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.items.wrapper.SidedInvWrapper;

/** Fill level of an inventory; occupied and full only cover the scanned slots, which can be fewer than all slots. */
record InventorySnapshot(int slots, int occupied, int full, int scanned) {
    static final int MAX_SCANNED = 1024;

    /** Reads the inventory as seen from one side without changing it; null when there is none or it cannot be read safely. */
    static InventorySnapshot read(ServerLevel level, BlockPos pos, Direction face) {
        return read(level, pos, face, true);
    }

    /** AE2 only accesses slots exposed by the sided item capability. */
    static InventorySnapshot readCapability(ServerLevel level, BlockPos pos, Direction face) {
        return read(level, pos, face, false);
    }

    private static InventorySnapshot read(ServerLevel level, BlockPos pos, Direction face, boolean allowContainer) {
        if (!HotspotInspector.loaded(level, pos) || hasUnopenedLoot(level, pos)) {
            return null;
        }
        IItemHandler items = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, face);
        if (allowContainer && items == null && level.getBlockEntity(pos) instanceof Container container) {
            items = face != null && container instanceof WorldlyContainer sided
                    ? new SidedInvWrapper(sided, face) : new InvWrapper(container);
        }
        return items == null ? null : of(items);
    }

    static InventorySnapshot of(IItemHandler items) {
        int slots = items.getSlots();
        if (slots <= 0) {
            return null;
        }
        int scanned = Math.min(slots, MAX_SCANNED);
        int occupied = 0;
        int full = 0;
        for (int slot = 0; slot < scanned; slot++) {
            ItemStack stack = items.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            occupied++;
            if (stack.getCount() >= capacity(items.getSlotLimit(slot), stack)) {
                full++;
            }
        }
        return new InventorySnapshot(slots, occupied, full, scanned);
    }

    // Only bulk storage reports a slot limit above the largest possible stack, and there the stack size does not apply.
    private static int capacity(int slotLimit, ItemStack stack) {
        return slotLimit > Item.ABSOLUTE_MAX_STACK_SIZE ? slotLimit : Math.min(slotLimit, stack.getMaxStackSize());
    }

    // Reading such a container generates its loot, also through the other half of a double chest.
    private static boolean hasUnopenedLoot(ServerLevel level, BlockPos pos) {
        if (unopened(level, pos)) {
            return true;
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (unopened(level, pos.relative(side))) {
                return true;
            }
        }
        return false;
    }

    private static boolean unopened(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof RandomizableContainer container && container.getLootTable() != null;
    }
}
