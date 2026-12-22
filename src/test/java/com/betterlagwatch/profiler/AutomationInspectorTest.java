package com.betterlagwatch.profiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AutomationInspectorTest {
    private static DataComponentType<LabelHolder> labels;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        labels = DataComponentType.<LabelHolder>builder()
                .persistent(Unit.CODEC.xmap(unit -> new LabelHolder(Map.of()), holder -> Unit.INSTANCE)).build();
    }

    @Test
    void sfmReportsTimersAndLabelSizesWithoutTheProgram() throws ReflectiveOperationException {
        Program program = new Program("secret program", List.of(timer(20), timer(20), timer(200), new Pulse()), Set.of("secret_in", "secret_out"));
        Manager manager = new Manager(disk(Map.of("secret_in", positions(1, 2, 3), "secret_out", positions(3, 4), "secret_unused", positions(5, 6))),
                program, runs(20, 3, 88));

        Row.Inspection inspection = sfm().inspect(manager, all(Blocks.CHEST.defaultBlockState()));

        assertEquals("Its program has 2 timers every 20 ticks, 1 timer every 200 ticks, 1 redstone trigger, using 2 labels on 4 blocks. "
                + "SFM's own timing of the last 20 runs: typically 3.0 ms, at most 88.0 ms. 2 of its timers run on the same tick.", inspection.why());
        assertEquals("Run the program less often, for example EVERY 100 TICKS instead of 20, which is about 5 times fewer runs. "
                + "If their order does not matter, spread those timers with a different offset each, for example PLUS 5.", inspection.fix());
        assertFalse((inspection.why() + inspection.fix()).contains("secret"));
    }

    @Test
    void sfmMentionsCompilingWhileTheRunHistoryIsNotFull() throws ReflectiveOperationException {
        Program program = new Program("", List.of(timer(100)), Set.of("a"));
        Manager manager = new Manager(disk(Map.of("a", positions(1))), program, runs(1, 88, 88));

        Row.Inspection inspection = sfm().inspect(manager, all(Blocks.CHEST.defaultBlockState()));

        assertTrue(inspection.why().endsWith("It was loaded recently, so this can include compiling the program once."), inspection.why());
        assertEquals("Rescan once it has run for a while. Run the program less often, for example EVERY 200 TICKS instead of 100, "
                + "which is about 2 times fewer runs.", inspection.fix());
    }

    @Test
    void sfmReportsStaleLabelsInLoadedChunksOnly() throws ReflectiveOperationException {
        Program program = new Program("", List.of(timer(20)), Set.of("a"));
        Manager manager = new Manager(disk(Map.of("a", positions(1, 2, 3, 4))), program, runs(20, 1, 1));
        LongFunction<BlockState> firstUnloaded = packed -> BlockPos.of(packed).getX() == 1 ? null : Blocks.AIR.defaultBlockState();
        LongFunction<BlockState> oneAir = packed -> (BlockPos.of(packed).getX() == 1 ? Blocks.AIR : Blocks.CHEST).defaultBlockState();

        assertTrue(sfm().inspect(manager, firstUnloaded).why().contains("All 3 labelled blocks that were checked are air now."));
        assertTrue(sfm().inspect(manager, oneAir).why().contains("1 of the 4 labelled blocks that were checked are air now."));
        assertTrue(sfm().inspect(manager, oneAir).fix().endsWith("Remove the labels from the empty positions with the label gun."));
        assertFalse(sfm().inspect(manager, packed -> null).why().contains("air"));
    }

    @Test
    void sfmExplainsManagersThatDoNotRun() throws ReflectiveOperationException {
        assertTrue(sfm().inspect(new Manager(null, null, new Duration[20]), packed -> null).why().contains("no disk"));
        assertTrue(sfm().inspect(new Manager(disk(Map.of()), null, new Duration[20]), packed -> null).why().contains("no working program"));
        assertNull(sfm().inspect(new Object(), packed -> null));
    }

    @Test
    void direReportsTargetAreaAndTickSpeed() throws ReflectiveOperationException {
        RangedClicker clicker = new RangedClicker(20, Target.HOSTILE, RedstoneMode.IGNORED, new Area(5, 4, 4.5));

        Row.Inspection inspection = dire().inspect(clicker, "justdirethings:clickert2");

        assertEquals("It clicks one target every 20 ticks. When it has no targets left it searches for hostile mobs in its area of 11x9x10 blocks.",
                inspection.why());
        assertEquals("Raise its tick speed setting, for example from 20 to 40 ticks, so it runs half as often. Make its area smaller. "
                + "It ignores redstone now, so use its redstone control to stop it while it is not needed.", inspection.fix());
    }

    @Test
    void direIgnoresTickSpeedForPulses() throws ReflectiveOperationException {
        Clicker clicker = new Clicker(20, Target.BLOCK, RedstoneMode.PULSE);
        clicker.clickType = 2;
        clicker.maxHoldTicks = 45;

        Row.Inspection inspection = dire().inspect(clicker, "justdirethings:clickert1");

        assertEquals("A redstone pulse starts it, after which it clicks one target per tick regardless of its tick speed. "
                + "It holds each click for up to 45 ticks.", inspection.why());
        assertEquals("Send it redstone pulses less often.", inspection.fix());
    }

    @Test
    void direOnlyExplainsMachinesWithAKnownWorkCycle() throws ReflectiveOperationException {
        Machine machine = new Machine(20, RedstoneMode.LOW);

        assertEquals("It places one block every 20 ticks.", dire().inspect(machine, "justdirethings:blockplacert1").why());
        assertNull(dire().inspect(machine, "justdirethings:generatort1"));
        assertNull(dire().inspect(new Object(), "justdirethings:blockplacert1"));
    }

    @Test
    void mekanismReportsLostStacksAndPulledInventories() throws ReflectiveOperationException {
        Pipe pipe = new Pipe(new Transporter(List.of(new Travelling(Path.NONE), new Travelling(Path.DEST), new Travelling(Path.HOME)),
                Direction.EAST));

        Row.Inspection inspection = mekanism().inspect(pipe, side -> side == Direction.EAST ? new InventorySnapshot(500, 400, 10, 256) : null);

        assertEquals("1 of the 3 stacks in this pipe has no destination, so it keeps searching for a new path. "
                + "It pulls items on 1 side from 500 slots; every attempt reads all those slots and then searches a path for what it found.",
                inspection.why());
        assertTrue(inspection.fix().endsWith("Pull from a small buffer instead of the large inventory."), inspection.fix());
    }

    @Test
    void mekanismHasNothingToSayAboutAPassingPipe() throws ReflectiveOperationException {
        assertNull(mekanism().inspect(new Pipe(new Transporter(List.of(new Travelling(Path.DEST)), null)), side -> null));
    }

    @Test
    void createSawReportsBlockedOutputOrRecipeSearch() throws ReflectiveOperationException {
        BlockState up = Blocks.DISPENSER.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP);
        Saw saw = new Saw(32);
        assertTrue(create().inspect(saw, up, null).why().startsWith("It searches all cutting and stonecutting recipes"));

        saw.inventory.appliedRecipe = true;
        assertTrue(create().inspect(saw, up, null).why().startsWith("It searches"), "an empty saw is not blocked");

        saw.inventory.setStackInSlot(1, new ItemStack(Items.STICK));
        assertEquals("Its finished items cannot leave, so it retries the output every tick.", create().inspect(saw, up, null).why());

        assertTrue(create().inspect(saw, up.setValue(BlockStateProperties.FACING, Direction.NORTH), null).why().contains("tree"));
        assertNull(create().inspect(new Saw(0), up, null));
    }

    @Test
    void createPressOnlyMattersAboveABasin() throws ReflectiveOperationException {
        BlockState state = Blocks.STONE.defaultBlockState();

        assertTrue(create().inspect(new Press(-256), state, new Basin()).why().startsWith("It works on a basin"));
        assertNull(create().inspect(new Press(-256), state, null));
        assertNull(create().inspect(new Press(0), state, new Basin()));
        assertNull(create().inspect(new Kinetic(64), state, new Basin()));
    }

    private static AutomationInspector.Sfm sfm() throws ReflectiveOperationException {
        return new AutomationInspector.Sfm(Manager.class, Program.class, Timer.class, Interval.class, LabelHolder.class, () -> labels);
    }

    private static AutomationInspector.Dire dire() throws ReflectiveOperationException {
        return new AutomationInspector.Dire(Machine.class, Clicker.class, Ranged.class, Area.class, Controlled.class, Redstone.class);
    }

    private static AutomationInspector.Mekanism mekanism() throws ReflectiveOperationException {
        return new AutomationInspector.Mekanism(Pipe.class, Transporter.class, Travelling.class);
    }

    private static AutomationInspector.Create create() throws ReflectiveOperationException {
        return new AutomationInspector.Create(Kinetic.class, Saw.class, Processing.class, Press.class, Basin.class);
    }

    private static Timer timer(int ticks) {
        return new Timer(new Interval(ticks));
    }

    private static ItemStack disk(Map<String, LongOpenHashSet> positions) {
        ItemStack disk = new ItemStack(Items.PAPER);
        disk.set(labels, new LabelHolder(positions));
        return disk;
    }

    private static LongOpenHashSet positions(int... xs) {
        return new LongOpenHashSet(Arrays.stream(xs).mapToLong(x -> new BlockPos(x, 64, 0).asLong()).toArray());
    }

    // The history of a manager has 20 entries, null until that many runs happened.
    private static Duration[] runs(int filled, long typical, long slowest) {
        Duration[] runs = new Duration[20];
        Arrays.fill(runs, 20 - filled, 20, Duration.ofMillis(typical));
        runs[20 - filled] = Duration.ofMillis(slowest);
        return runs;
    }

    private static LongFunction<BlockState> all(BlockState state) {
        return packed -> state;
    }

    public record Manager(ItemStack getDisk, Program getProgram, Duration[] getTickTimes) {
    }

    public record Program(String name, List<Object> triggers, Set<String> referencedLabels) {
    }

    public record Timer(Interval interval) {
    }

    public record Interval(int ticks) {
    }

    public record Pulse() {
    }

    public record LabelHolder(Map<String, LongOpenHashSet> labels) {
    }

    public enum Target { BLOCK, HOSTILE }

    public enum RedstoneMode { IGNORED, LOW, PULSE }

    public static class Redstone {
        public RedstoneMode redstoneMode;
    }

    public interface Controlled {
        Redstone getRedstoneControlData();
    }

    public interface Ranged {
        Area getAreaAffectingData();
    }

    public static class Area {
        public double xRadius;
        public double yRadius;
        public double zRadius;

        Area(double x, double y, double z) {
            xRadius = x;
            yRadius = y;
            zRadius = z;
        }
    }

    public static class Machine implements Controlled {
        private final int tickSpeed;
        private final Redstone redstone = new Redstone();

        Machine(int tickSpeed, RedstoneMode mode) {
            this.tickSpeed = tickSpeed;
            redstone.redstoneMode = mode;
        }

        public int getTickSpeed() {
            return tickSpeed;
        }

        @Override
        public Redstone getRedstoneControlData() {
            return redstone;
        }
    }

    public static class Clicker extends Machine {
        public int clickType;
        public Target clickTarget;
        public int maxHoldTicks = 1;

        Clicker(int tickSpeed, Target target, RedstoneMode mode) {
            super(tickSpeed, mode);
            clickTarget = target;
        }
    }

    public static class RangedClicker extends Clicker implements Ranged {
        private final Area area;

        RangedClicker(int tickSpeed, Target target, RedstoneMode mode, Area area) {
            super(tickSpeed, target, mode);
            this.area = area;
        }

        @Override
        public Area getAreaAffectingData() {
            return area;
        }
    }

    public enum Path { DEST, HOME, NONE }

    public enum Connection { NORMAL, PULL }

    public record Travelling(Path getPathType) {
    }

    public record Pipe(Transporter getTransmitter) {
    }

    public record Transporter(Collection<Travelling> getTransit, Direction pulling) {
        public Connection getConnectionType(Direction side) {
            return side == pulling ? Connection.PULL : Connection.NORMAL;
        }
    }

    public static class Kinetic {
        private final float speed;

        Kinetic(float speed) {
            this.speed = speed;
        }

        public float getSpeed() {
            return speed;
        }
    }

    public static class Processing extends ItemStackHandler {
        public float remainingTime;
        public boolean appliedRecipe;

        Processing() {
            super(2);
        }
    }

    public static class Saw extends Kinetic {
        public Processing inventory = new Processing();

        Saw(float speed) {
            super(speed);
        }
    }

    public static class Press extends Kinetic {
        Press(float speed) {
            super(speed);
        }
    }

    public static class Basin {
    }
}
