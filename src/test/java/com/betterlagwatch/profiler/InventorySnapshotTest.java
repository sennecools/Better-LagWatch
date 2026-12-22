package com.betterlagwatch.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class InventorySnapshotTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void hasNoSnapshotWithoutSlots() {
        assertNull(InventorySnapshot.of(new ItemStackHandler(0)));
    }

    @Test
    void countsOccupiedAndFullSlotsByTheStackSizeOfTheItem() {
        ItemStackHandler items = new ItemStackHandler(6);
        put(items, 0, Items.STONE, 64);
        put(items, 1, Items.STONE, 63);
        put(items, 2, Items.ENDER_PEARL, 16);
        put(items, 3, Items.ENDER_PEARL, 15);
        put(items, 4, Items.DIAMOND_PICKAXE, 1);

        assertEquals(new InventorySnapshot(6, 5, 3, 6), InventorySnapshot.of(items));
    }

    @Test
    void usesASlotLimitBelowTheStackSize() {
        ItemStackHandler items = limited(2, 1);
        put(items, 0, Items.STONE, 1);

        assertEquals(new InventorySnapshot(2, 1, 1, 2), InventorySnapshot.of(items));
    }

    @Test
    void bulkSlotsAreOnlyFullAtTheirOwnLimit() {
        ItemStackHandler items = limited(2, 2048);
        put(items, 0, Items.STONE, 64);
        put(items, 1, Items.STONE, 2048);

        assertEquals(new InventorySnapshot(2, 2, 1, 2), InventorySnapshot.of(items));
    }

    @Test
    void scansEverySlotUpToTheBound() {
        ItemStackHandler items = new ItemStackHandler(InventorySnapshot.MAX_SCANNED);
        put(items, 416, Items.STONE, 64);
        put(items, InventorySnapshot.MAX_SCANNED - 1, Items.STONE, 1);

        assertEquals(new InventorySnapshot(1024, 2, 1, 1024), InventorySnapshot.of(items));
    }

    @Test
    void neverReadsSlotsBeyondTheBound() {
        int slots = InventorySnapshot.MAX_SCANNED + 1;
        int[] highest = {-1};
        ItemStackHandler items = new ItemStackHandler(slots) {
            @Override
            public ItemStack getStackInSlot(int slot) {
                highest[0] = Math.max(highest[0], slot);
                return super.getStackInSlot(slot);
            }
        };
        put(items, 0, Items.STONE, 64);
        put(items, slots - 1, Items.STONE, 64);

        assertEquals(new InventorySnapshot(slots, 1, 1, InventorySnapshot.MAX_SCANNED), InventorySnapshot.of(items));
        assertEquals(InventorySnapshot.MAX_SCANNED - 1, highest[0]);
    }

    private static ItemStackHandler limited(int slots, int limit) {
        return new ItemStackHandler(slots) {
            @Override
            public int getSlotLimit(int slot) {
                return limit;
            }
        };
    }

    private static void put(ItemStackHandler items, int slot, Item item, int count) {
        items.setStackInSlot(slot, new ItemStack(item, count));
    }
}
