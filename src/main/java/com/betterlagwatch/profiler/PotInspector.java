package com.betterlagwatch.profiler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Explains what a Botany Pots pot grows and whether its output can leave, through vanilla interfaces only. */
final class PotInspector {
    // Far above the usual cost of working or blocked pots, so worth a hint, but no proof of a recipe cache build.
    static final double WARMUP_MICROS = 1_000.0;
    static final int DENSE_POTS = 32;

    private static final int SOIL_SLOT = 0;
    private static final int CROP_SLOT = 1;

    private PotInspector() {
    }

    enum Type { MANUAL, HOPPER, WAXED }

    /** The output slots of a pot; full means that no slot has room for even one more item. */
    record Output(int slots, int occupied, boolean full, Map<String, Integer> items) {
    }

    /** The block below a pot; its inventory is null when it has none that can be read from above. */
    record Below(String block, boolean air, boolean blockEntity, InventorySnapshot inventory) {
        Target target() {
            if (air) {
                return Target.NOTHING;
            }
            if (inventory == null) {
                return blockEntity ? Target.UNREADABLE : Target.NO_INVENTORY;
            }
            if (inventory.scanned() < inventory.slots() || inventory.occupied() < inventory.slots()) {
                return Target.OPEN;
            }
            return inventory.full() == inventory.slots() ? Target.FULL : Target.NO_FREE_SLOT;
        }
    }

    enum Target { NOTHING, NO_INVENTORY, UNREADABLE, FULL, NO_FREE_SLOT, OPEN }

    /** Soil and crop are item ids, empty when the slot is. */
    record Pot(Type type, String soil, String crop, Output output, Below below, int potsInChunk) {
        boolean planted() {
            return !soil.isEmpty() && !crop.isEmpty();
        }
    }

    static Row.Inspection inspect(ServerLevel level, BlockPos pos, Row row) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk == null || !(chunk.getBlockEntities().get(pos) instanceof WorldlyContainer pot) || hasUnopenedLoot(pot)
                || pot.getSlotsForFace(Direction.DOWN).length == 0) {
            return null;
        }
        BlockPos under = pos.below();
        BlockState state = chunk.getBlockState(under);
        Below below = new Below(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), state.isAir(), state.hasBlockEntity(),
                InventorySnapshot.read(level, under, Direction.UP));
        String block = BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(pos).getBlock()).getPath();
        int pots = (int) chunk.getBlockEntities().values().stream().filter(PotInspector::isPot).count();
        return describe(read(pot, block, below, pots), row.micros());
    }

    static Pot read(WorldlyContainer pot, String blockPath, Below below, int potsInChunk) {
        int[] slots = pot.getSlotsForFace(Direction.DOWN);
        Map<String, Integer> items = new LinkedHashMap<>();
        int occupied = 0;
        boolean full = true;
        boolean hopper = false;
        for (int slot : slots) {
            ItemStack stack = pot.getItem(slot);
            // Only hopper pots let their output slots be emptied from below.
            hopper |= pot.canTakeItemThroughFace(slot, stack, Direction.DOWN);
            full &= !stack.isEmpty() && stack.getCount() >= stack.getMaxStackSize();
            if (!stack.isEmpty()) {
                occupied++;
                items.merge(id(stack), stack.getCount(), Integer::sum);
            }
        }
        Type type = hopper ? Type.HOPPER : blockPath.contains("waxed") ? Type.WAXED : Type.MANUAL;
        return new Pot(type, id(pot.getItem(SOIL_SLOT)), id(pot.getItem(CROP_SLOT)),
                new Output(slots.length, occupied, full && slots.length > 0, items), below, potsInChunk);
    }

    static Row.Inspection describe(Pot pot, double micros) {
        List<String> why = new ArrayList<>();
        List<String> fix = new ArrayList<>();
        if (micros >= WARMUP_MICROS) {
            why.add("This time could include a one-off cost: the first pot to tick after a server start or /reload builds "
                    + "the recipe caches for all pots.");
            fix.add("Scan again before changing anything for performance; \"Built Server\" cache lines in the server log show the one-off cost.");
        }
        why.add(growth(pot));
        switch (pot.type()) {
            case WAXED -> why.add("It is waxed, so it is only decoration and does not grow.");
            case MANUAL -> why.add("It is not a hopper pot, so it waits for a player to harvest it.");
            case HOPPER -> {
                why.add(output(pot));
                why.add(below(pot.below()));
            }
        }
        if (pot.type() != Type.WAXED && !pot.planted()) {
            fix.add("Give this pot both soil and a crop, or remove it.");
        }
        String outlet = pot.type() == Type.HOPPER && (pot.planted() || pot.output().occupied() > 0) ? outletFix(pot) : null;
        if (outlet != null) {
            fix.add(outlet);
        }
        if (pot.potsInChunk() >= DENSE_POTS) {
            why.add("This chunk holds " + pot.potsInChunk() + " pots, and each adds its own cost.");
            if (fix.isEmpty()) {
                fix.add("Use fewer pots with better soil.");
            }
        }
        if (fix.isEmpty()) {
            fix.add("Nothing is wrong with this pot.");
        }
        return new Row.Inspection(String.join(" ", why), String.join(" ", fix));
    }

    private static String growth(Pot pot) {
        if (pot.planted()) {
            return "The pot holds " + pot.crop() + " in " + pot.soil() + ".";
        }
        if (pot.soil().isEmpty() && pot.crop().isEmpty()) {
            return "The pot is idle: it has no soil and no crop.";
        }
        return pot.crop().isEmpty()
                ? "The pot is idle: it has " + pot.soil() + " but no crop."
                : "The pot is idle: it has " + pot.crop() + " but no soil.";
    }

    private static String output(Pot pot) {
        Output output = pot.output();
        if (output.occupied() == 0) {
            return "Its output slots are empty, so nothing is stuck.";
        }
        String items = output.items().entrySet().stream()
                .map(item -> item.getValue() + " × " + item.getKey()).collect(Collectors.joining(", "));
        if (!output.full()) {
            return output.occupied() + " of " + output.slots() + " output slots hold items (" + items + "), with room left.";
        }
        return "All " + output.slots() + " output slots are full (" + items + ")"
                + (pot.planted() ? ", so new harvests are lost." : ".");
    }

    private static String below(Below below) {
        return switch (below.target()) {
            case NOTHING -> "There is no block below to push items into.";
            case NO_INVENTORY -> below.block() + " below is not an inventory.";
            case UNREADABLE -> below.block() + " below shows no inventory on its top side, so it has to pull the items out itself.";
            case FULL, NO_FREE_SLOT, OPEN -> {
                InventorySnapshot inventory = below.inventory();
                String slots = inventory.scanned() < inventory.slots()
                        ? "the first " + inventory.scanned() + " of " + inventory.slots() + " slots" : inventory.slots() + " slots";
                yield below.block() + " below uses " + inventory.occupied() + " of " + slots + ", " + inventory.full() + " of them full.";
            }
        };
    }

    // Null when items can leave: a block that cannot take items always blocks sooner or later, the others only when the pot fills up.
    private static String outletFix(Pot pot) {
        String block = pot.below().block();
        return switch (pot.below().target()) {
            case NOTHING -> "Put storage directly below the pot.";
            case NO_INVENTORY -> "Replace " + block + " below the pot with storage.";
            case UNREADABLE -> pot.output().full()
                    ? "Check that " + block + " below pulls items from the pot and that their destination has room." : null;
            case FULL -> pot.output().occupied() > 0 ? "Empty or enlarge " + block + " below the pot." : null;
            case NO_FREE_SLOT -> pot.output().full()
                    ? "Free a slot in " + block + " below; its used slots only take more of the same item." : null;
            case OPEN -> pot.output().full() ? "Check that " + block + " below accepts these items, such as its filters and locked slots." : null;
        };
    }

    private static boolean isPot(BlockEntity entity) {
        return BlockEntityType.getKey(entity.getType()).getNamespace().startsWith("botanypots");
    }

    // Reading such a container would generate its loot.
    private static boolean hasUnopenedLoot(WorldlyContainer pot) {
        return pot instanceof RandomizableContainer container && container.getLootTable() != null;
    }

    private static String id(ItemStack stack) {
        return stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
