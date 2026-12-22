package com.betterlagwatch.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.profiler.PotInspector.Below;
import com.betterlagwatch.profiler.PotInspector.Pot;
import com.betterlagwatch.profiler.PotInspector.Target;
import com.betterlagwatch.profiler.PotInspector.Type;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PotInspectorTest {
    private static final Below STONE = new Below("minecraft:stone", false, false, null);
    private static final Below AIR = new Below("minecraft:air", true, false, null);
    private static final Below PIPE = new Below("pipez:item_pipe", false, true, null);
    private static final String HOPPER = "terracotta_hopper_botany_pot";
    private static final double NORMAL = 5.0;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void readsSoilCropAndOutputsFromTheirSlots() {
        FakePot pot = wart(true).with(2, Items.DIAMOND_HOE, 1).with(3, Items.NETHER_WART, 64).with(5, Items.NETHER_WART, 10)
                .with(14, Items.BONE, 2);

        Pot read = PotInspector.read(pot, HOPPER, STONE, 1);

        assertEquals(Type.HOPPER, read.type());
        assertEquals("minecraft:soul_sand", read.soil());
        assertEquals("minecraft:nether_wart", read.crop());
        assertEquals(12, read.output().slots());
        assertEquals(3, read.output().occupied());
        assertFalse(read.output().full());
        assertEquals(Map.of("minecraft:nether_wart", 74, "minecraft:bone", 2), read.output().items());
    }

    @Test
    void aSlotInUseIsNotAFullSlot() {
        assertTrue(PotInspector.read(wart(true).fill(Items.NETHER_WART, 64), HOPPER, STONE, 1).output().full());
        assertFalse(PotInspector.read(wart(true).fill(Items.NETHER_WART, 64).with(9, Items.NETHER_WART, 63), HOPPER, STONE, 1)
                .output().full());
        assertTrue(PotInspector.read(wart(true).fill(Items.ENDER_PEARL, 16), HOPPER, STONE, 1).output().full());
    }

    @Test
    void doesNotBlameTheRecipeCacheBuildOnTheBlockage() {
        FakePot pot = wart(true).fill(Items.NETHER_WART, 64).with(4, Items.BEETROOT, 64);

        Row.Inspection cold = inspect(pot, STONE, 777_707.65);
        Row.Inspection warm = inspect(pot, STONE, 5.13);

        assertContains(cold.why(), "could include a one-off cost", "recipe caches");
        assertContains(cold.fix(), "Scan again");
        assertFalse(warm.why().contains("one-off"), warm.why());
        assertEquals("The pot holds minecraft:nether_wart in minecraft:soul_sand. All 12 output slots are full "
                + "(704 × minecraft:nether_wart, 64 × minecraft:beetroot), so new harvests are lost. "
                + "minecraft:stone below is not an inventory.", warm.why());
        assertEquals("Replace minecraft:stone below the pot with storage.", warm.fix());
    }

    @Test
    void tellsAFullInventoryFromOneWithEverySlotInUse() {
        FakePot blocked = wart(true).fill(Items.NETHER_WART, 64);
        Below full = chest(27, 27, 27, 27);
        Below used = chest(27, 27, 20, 27);
        Below open = chest(27, 5, 5, 27);

        assertEquals(Target.FULL, full.target());
        assertEquals(Target.NO_FREE_SLOT, used.target());
        assertEquals(Target.OPEN, open.target());
        assertContains(inspect(blocked, full, NORMAL).why(), "minecraft:chest below uses 27 of 27 slots, 27 of them full.");
        assertContains(inspect(blocked, full, NORMAL).fix(), "Empty or enlarge minecraft:chest");
        assertContains(inspect(blocked, used, NORMAL).why(), "uses 27 of 27 slots, 20 of them full.");
        assertContains(inspect(blocked, used, NORMAL).fix(), "Free a slot in minecraft:chest");
        assertContains(inspect(blocked, open, NORMAL).fix(), "accepts these items");
    }

    @Test
    void neverCallsAPartlyScannedInventoryFull() {
        Below large = chest(1000, 256, 256, 256);

        assertEquals(Target.OPEN, large.target());
        assertContains(inspect(wart(true).fill(Items.NETHER_WART, 64), large, NORMAL).why(), "uses 256 of the first 256 of 1000 slots");
    }

    @Test
    void anInUseButFlowingPotIsNotBlocked() {
        Row.Inspection partial = inspect(wart(true).with(3, Items.NETHER_WART, 12), chest(27, 27, 20, 27), NORMAL);
        Row.Inspection voiding = inspect(wart(true), chest(1, 1, 1, 1), NORMAL);

        assertContains(partial.why(), "1 of 12 output slots hold items (12 × minecraft:nether_wart), with room left.");
        assertEquals("Nothing is wrong with this pot.", partial.fix());
        assertContains(voiding.why(), "nothing is stuck");
        assertEquals("Nothing is wrong with this pot.", voiding.fix());
    }

    @Test
    void aPipeBelowIsOnlyAProblemOnceThePotIsFull() {
        assertEquals("Nothing is wrong with this pot.", inspect(wart(true), PIPE, NORMAL).fix());
        assertContains(inspect(wart(true).fill(Items.NETHER_WART, 64), PIPE, NORMAL).fix(), "pipez:item_pipe below pulls items");
    }

    @Test
    void reportsAMissingOutletBeforeThePotFillsUp() {
        Row.Inspection inspection = inspect(wart(true), AIR, NORMAL);

        assertContains(inspection.why(), "There is no block below");
        assertEquals("Put storage directly below the pot.", inspection.fix());
    }

    @Test
    void reportsIdlePots() {
        Row.Inspection empty = inspect(new FakePot(true), chest(27, 0, 0, 27), NORMAL);

        assertContains(empty.why(), "no soil and no crop");
        assertEquals("Give this pot both soil and a crop, or remove it.", empty.fix());
        assertContains(inspect(new FakePot(true).with(0, Items.DIRT, 1), PIPE, NORMAL).why(), "minecraft:dirt but no crop");
        assertContains(inspect(new FakePot(true).with(1, Items.WHEAT_SEEDS, 1), PIPE, NORMAL).why(), "minecraft:wheat_seeds but no soil");
        assertFalse(inspect(new FakePot(true).fill(Items.WHEAT, 64), STONE, NORMAL).why().contains("lost"));
    }

    @Test
    void potsWithoutAHopperDoNotNeedAnOutlet() {
        Row.Inspection manual = inspect(wart(false), STONE, NORMAL);
        Row.Inspection waxed = PotInspector.describe(
                PotInspector.read(new FakePot(false), "red_waxed_botany_pot", STONE, 1), NORMAL);

        assertContains(manual.why(), "waits for a player");
        assertFalse(manual.why().contains("minecraft:stone"), manual.why());
        assertContains(waxed.why(), "only decoration");
        assertEquals("Nothing is wrong with this pot.", waxed.fix());
    }

    @Test
    void reportsDensityApartFromBlockage() {
        Pot dense = PotInspector.read(wart(true), HOPPER, chest(27, 1, 0, 27), 148);
        Pot sparse = PotInspector.read(wart(true), HOPPER, chest(27, 1, 0, 27), PotInspector.DENSE_POTS - 1);

        assertContains(PotInspector.describe(dense, NORMAL).why(), "nothing is stuck", "This chunk holds 148 pots");
        assertEquals("Use fewer pots with better soil.", PotInspector.describe(dense, NORMAL).fix());
        assertFalse(PotInspector.describe(sparse, NORMAL).why().contains("This chunk"));
        assertEquals("Put storage directly below the pot.",
                PotInspector.describe(PotInspector.read(wart(true), HOPPER, AIR, 148), NORMAL).fix());
    }

    private static Row.Inspection inspect(FakePot pot, Below below, double micros) {
        return PotInspector.describe(PotInspector.read(pot, HOPPER, below, 1), micros);
    }

    private static Below chest(int slots, int occupied, int full, int scanned) {
        return new Below("minecraft:chest", false, true, new InventorySnapshot(slots, occupied, full, scanned));
    }

    private static FakePot wart(boolean hopper) {
        return new FakePot(hopper).with(0, Items.SOUL_SAND, 1).with(1, Items.NETHER_WART, 1);
    }

    private static void assertContains(String text, String... parts) {
        for (String part : parts) {
            assertTrue(text.contains(part), text);
        }
    }

    /** Same slots and face rules as AbstractBotanyPotBlockEntity in Botany Pots 21.1.44. */
    private static final class FakePot extends SimpleContainer implements WorldlyContainer {
        private static final int[] OUTPUTS = IntStream.range(3, 15).toArray();

        private final boolean hopper;

        private FakePot(boolean hopper) {
            super(15);
            this.hopper = hopper;
        }

        private FakePot with(int slot, Item item, int count) {
            setItem(slot, new ItemStack(item, count));
            return this;
        }

        private FakePot fill(Item item, int count) {
            for (int slot : OUTPUTS) {
                with(slot, item, count);
            }
            return this;
        }

        @Override
        public int[] getSlotsForFace(Direction side) {
            return side == Direction.DOWN ? OUTPUTS : new int[0];
        }

        @Override
        public boolean canPlaceItemThroughFace(int slot, ItemStack stack, Direction side) {
            return false;
        }

        @Override
        public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) {
            return side == Direction.DOWN && hopper && slot > 2 && slot < 15;
        }
    }
}
