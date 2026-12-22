package com.betterlagwatch.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.profiler.ExternalInspector.Provider;
import com.betterlagwatch.profiler.ExternalInspector.Stack;
import com.betterlagwatch.profiler.ExternalInspector.Target;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ExternalInspectorTest {
    private static final String CONTROLLER = "functionalstorage:storage_controller";
    private static final String FURNACE = "ironfurnaces:unobtainium_furnace";

    @Test
    void readsTheSideOfAMeasuredRow() {
        assertEquals(Direction.EAST, ExternalInspector.side("east -> " + CONTROLLER));
        assertEquals(Direction.DOWN, ExternalInspector.side("down"));
        assertNull(ExternalInspector.side("center"));
    }

    @Test
    void storageBusNamesItsTargetAndOnlyClaimsTheScannedSlots() {
        Row.Inspection partial = ExternalInspector.storageBus(controller(new InventorySnapshot(417, 230, 4, 256)), false, false);
        assertTrue(partial.why().contains("scans all 417 slots of " + CONTROLLER), partial.why());
        assertTrue(partial.why().contains("230 of the first 256 of 417 slots in use, 4 full"), partial.why());

        Row.Inspection complete = ExternalInspector.storageBus(controller(new InventorySnapshot(27, 20, 4, 27)), false, false);
        assertTrue(complete.why().contains("20 of 27 slots in use, 4 full"), complete.why());
    }

    @Test
    void storageBusOnlySuggestsReportingInaccessibleItemsWhenItTestsExtraction() {
        Target target = controller(new InventorySnapshot(417, 230, 4, 256));

        assertTrue(ExternalInspector.storageBus(target, false, true).fix().startsWith("Set Report Inaccessible Items to Yes"));
        assertFalse(ExternalInspector.storageBus(target, false, false).fix().contains("Report Inaccessible Items"));
    }

    @Test
    void storageBusWithoutSlotsToScanDoesNotBlameSlots() {
        Target network = new Target(Direction.UP, "extendedae:ex_interface", new InventorySnapshot(36, 0, 0, 36));
        assertTrue(ExternalInspector.storageBus(network, true, true).why().contains("ME storage behind extendedae:ex_interface"));

        assertTrue(ExternalInspector.storageBus(controller(null), false, true).why().startsWith("No item slots of " + CONTROLLER));
    }

    @Test
    void ioBusesReportEmptySourcesAndFullTargetsOnlyWhenAllSlotsAreKnown() {
        assertTrue(ExternalInspector.importBus(controller(new InventorySnapshot(9, 0, 0, 9))).why().contains("nothing to import"));
        assertFalse(ExternalInspector.importBus(controller(new InventorySnapshot(417, 0, 0, 256))).why().contains("nothing to import"));
        assertTrue(ExternalInspector.exportBus(controller(new InventorySnapshot(9, 9, 9, 9))).why().contains("no room to export"));
        assertFalse(ExternalInspector.exportBus(controller(new InventorySnapshot(417, 256, 256, 256))).why().contains("no room to export"));
        assertTrue(ExternalInspector.exportBus(controller(null)).why().contains("exports into " + CONTROLLER + " and"));
    }

    @Test
    void fullReturnBufferIsReportedWithoutCallingItStuck() {
        List<Stack> glass = new ArrayList<>(Collections.nCopies(8, new Stack("minecraft:glass", 64)));
        glass.add(new Stack("minecraft:glass", 63));
        Row.Inspection full = ExternalInspector.provider(new Provider(List.of(), null, glass, 9, List.of()));

        assertTrue(full.why().contains("held 575 minecraft:glass in 9 of 9 slots"), full.why());
        assertTrue(full.why().contains("no empty slot left"), full.why());
        assertFalse(full.why().contains("stuck"), full.why());
        assertTrue(full.fix().startsWith("Rescan: if the same stacks are still there"), full.fix());

        Row.Inspection partial = ExternalInspector.provider(new Provider(List.of(), null, glass.subList(0, 2), 9, List.of()));
        assertFalse(partial.why().contains("no empty slot left"), partial.why());
    }

    @Test
    void waitingIngredientsNameTheSideTheyGoTo() {
        Target tank = new Target(Direction.SOUTH, "oritech:small_tank_block", null);
        Row.Inspection inspection = ExternalInspector.provider(
                new Provider(List.of(new Stack("modern_industrialization:wood_pulp", 2)), tank, List.of(), 9, List.of()));

        assertTrue(inspection.why().endsWith("push 2 modern_industrialization:wood_pulp south into oritech:small_tank_block."), inspection.why());
        assertTrue(inspection.fix().contains("make room in oritech:small_tank_block"), inspection.fix());
    }

    @Test
    void longIngredientListsAreShortened() {
        List<Stack> stacks = List.of(new Stack("a:a", 1), new Stack("a:b", 2), new Stack("a:a", 3), new Stack("a:c", 4), new Stack("a:d", 5));
        String why = ExternalInspector.provider(new Provider(stacks, null, List.of(), 9, List.of())).why();

        assertTrue(why.endsWith("push 4 a:a, 2 a:b, 4 a:c and 1 more."), why);
    }

    @Test
    void idleProviderListsItsTargetsAndDoesNotInventAProblem() {
        Target furnace = new Target(Direction.DOWN, FURNACE, new InventorySnapshot(19, 14, 12, 19));
        Row.Inspection inspection = ExternalInspector.provider(new Provider(List.of(), null, List.of(), 9, List.of(furnace)));

        assertTrue(inspection.why().endsWith("It pushes into: down -> " + FURNACE + " (14 of 19 slots in use, 12 full)."), inspection.why());
        assertTrue(inspection.fix().startsWith("Nothing is stuck here."), inspection.fix());
    }

    private static Target controller(InventorySnapshot items) {
        return new Target(Direction.EAST, CONTROLLER, items);
    }
}
