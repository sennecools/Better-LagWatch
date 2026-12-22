package com.betterlagwatch.profiler;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.items.IItemHandler;
import org.slf4j.Logger;

/** Explains SFM managers, Just Dire Things machines, Mekanism transporters and Create machines from their live settings. */
final class AutomationInspector {
    private static final Logger LOGGER = LogUtils.getLogger();

    private AutomationInspector() {
    }

    /** Null when the block is gone, has nothing to explain or belongs to an unsupported mod version. */
    static Row.Inspection inspect(ServerLevel level, BlockPos pos, Row row) {
        BlockEntity block = level.getBlockEntity(pos);
        if (block == null) {
            return null;
        }
        return switch (row.mod()) {
            case "sfm" -> SfmHolder.ACCESS == null ? null : SfmHolder.ACCESS.inspect(block, loadedStates(level));
            case "justdirethings" -> DireHolder.ACCESS == null ? null : DireHolder.ACCESS.inspect(block, row.name());
            case "mekanism" -> MekanismHolder.ACCESS == null ? null : MekanismHolder.ACCESS.inspect(block,
                    side -> InventorySnapshot.read(level, pos.relative(side), side.getOpposite()));
            // Create addons keep their own mod id, so every other row that reaches this family is a Create machine.
            default -> CreateHolder.ACCESS == null ? null
                    : CreateHolder.ACCESS.inspect(block, block.getBlockState(), level.getBlockEntity(pos.below(2)));
        };
    }

    private static LongFunction<BlockState> loadedStates(ServerLevel level) {
        return packed -> {
            BlockPos pos = BlockPos.of(packed);
            LevelChunk chunk = level.getChunkSource()
                    .getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
            return chunk == null ? null : chunk.getBlockState(pos);
        };
    }

    /** Reads the compiled program for its timers and label sizes only; its text, name and label names never leave this class. */
    static final class Sfm {
        static final int MAX_CHECKED = 1024;
        private static final int FEW_RUNS = 5;
        private static final int SLOW_INTERVAL = 100;
        private static final int MAX_INTERVALS = 3;

        private final Class<?> manager;
        private final Class<?> timer;
        private final Supplier<DataComponentType<?>> labelComponent;
        private final Getter disk;
        private final Getter program;
        private final Getter runs;
        private final Getter referencedLabels;
        private final Getter triggers;
        private final Getter interval;
        private final Getter ticks;
        private final Getter labels;

        Sfm(Class<?> manager, Class<?> program, Class<?> timer, Class<?> interval, Class<?> labelHolder,
                Supplier<DataComponentType<?>> labelComponent) throws ReflectiveOperationException {
            this.manager = manager;
            this.timer = timer;
            this.labelComponent = labelComponent;
            disk = Getter.method(manager, "getDisk");
            this.program = Getter.method(manager, "getProgram");
            runs = Getter.method(manager, "getTickTimes");
            referencedLabels = Getter.method(program, "referencedLabels");
            triggers = Getter.method(program, "triggers");
            this.interval = Getter.method(timer, "interval");
            ticks = Getter.method(interval, "ticks");
            labels = Getter.method(labelHolder, "labels");
        }

        Row.Inspection inspect(Object block, LongFunction<BlockState> states) {
            if (!manager.isInstance(block)) {
                return null;
            }
            ItemStack stack = (ItemStack) disk.get(block);
            if (stack == null) {
                return new Row.Inspection("It has no disk now, so it is not moving anything.", "Remove the manager if it is no longer used.");
            }
            Object compiled = program.get(block);
            if (compiled == null) {
                return new Row.Inspection("Its disk has no working program now, so it is not moving anything.",
                        "Open the manager and fix the program, or remove the disk.");
            }
            TreeMap<Integer, Integer> timers = new TreeMap<>();
            Map<Object, Integer> moments = new HashMap<>();
            int pulses = 0;
            for (Object trigger : (List<?>) triggers.get(compiled)) {
                if (timer.isInstance(trigger)) {
                    Object moment = interval.get(trigger);
                    timers.merge((Integer) ticks.get(moment), 1, Integer::sum);
                    // SFM's interval is a record of ticks, clock and offset, so equal ones always run on the same tick.
                    moments.merge(moment, 1, Integer::sum);
                } else {
                    pulses++;
                }
            }
            Duration[] history = (Duration[]) runs.get(block);
            long[] nanos = Arrays.stream(history).filter(Objects::nonNull).mapToLong(Duration::toNanos).sorted().toArray();
            Object holder = stack.get(labelComponent.get());
            int together = moments.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            return explain(timers, together, pulses, countLabels(holder, (Collection<?>) referencedLabels.get(compiled), states), nanos,
                    history.length);
        }

        private Labels countLabels(Object holder, Collection<?> used, LongFunction<BlockState> states) {
            if (holder == null) {
                return new Labels(0, 0, 0, 0);
            }
            Map<?, ?> all = (Map<?, ?>) labels.get(holder);
            LongOpenHashSet blocks = new LongOpenHashSet();
            int filled = 0;
            for (Object label : used) {
                if (all.get(label) instanceof LongSet positions && !positions.isEmpty()) {
                    filled++;
                    blocks.addAll(positions);
                }
            }
            int loaded = 0;
            int air = 0;
            LongIterator positions = blocks.iterator();
            for (int i = 0; i < MAX_CHECKED && positions.hasNext(); i++) {
                BlockState state = states.apply(positions.nextLong());
                if (state != null) {
                    loaded++;
                    air += state.isAir() ? 1 : 0;
                }
            }
            return new Labels(filled, blocks.size(), loaded, air);
        }

        private static Row.Inspection explain(TreeMap<Integer, Integer> timers, int together, int pulses, Labels labels, long[] nanos,
                int history) {
            List<String> why = new ArrayList<>();
            List<String> fix = new ArrayList<>();
            why.add("Its program has " + triggers(timers, pulses) + ", using " + count(labels.labels(), "label") + " on "
                    + count(labels.blocks(), "block") + ".");
            if (nanos.length > 0) {
                why.add("SFM's own timing of the last " + count(nanos.length, "run") + ": typically " + millis(nanos[nanos.length / 2]) + ", at most "
                        + millis(nanos[nanos.length - 1]) + ".");
            }
            // An unfilled history still holds the first run, and SFM compiles on the first tick after loading.
            if (nanos.length < history) {
                why.add("It was loaded recently, so this can include compiling the program once.");
            }
            if (nanos.length < FEW_RUNS) {
                fix.add("Rescan once it has run for a while.");
            }
            if (labels.air() > 0) {
                why.add((labels.air() == labels.loaded() ? "All " + labels.loaded() : labels.air() + " of the " + labels.loaded())
                        + " labelled blocks that were checked are air now.");
            }
            if (!timers.isEmpty()) {
                int fastest = timers.firstKey();
                int slower = fastest < SLOW_INTERVAL ? SLOW_INTERVAL : fastest * 2;
                fix.add("Run the program less often, for example EVERY " + slower + " TICKS instead of " + fastest + ", which is about "
                        + Math.round((double) slower / fastest) + " times fewer runs.");
            } else if (pulses > 0) {
                fix.add("Send it redstone pulses less often.");
            }
            if (together > 1) {
                why.add(together + " of its timers run on the same tick.");
                fix.add("If their order does not matter, spread those timers with a different offset each, for example PLUS 5.");
            }
            if (labels.air() > 0) {
                fix.add("Remove the labels from the empty positions with the label gun.");
            }
            return fix.isEmpty() ? null : new Row.Inspection(String.join(" ", why), String.join(" ", fix));
        }

        private static String triggers(TreeMap<Integer, Integer> timers, int pulses) {
            List<String> parts = new ArrayList<>();
            timers.entrySet().stream().limit(MAX_INTERVALS)
                    .forEach(entry -> parts.add(count(entry.getValue(), "timer") + " every " + count(entry.getKey(), "tick")));
            int slower = timers.values().stream().skip(MAX_INTERVALS).mapToInt(Integer::intValue).sum();
            if (slower > 0) {
                parts.add(count(slower, "slower timer"));
            }
            if (pulses > 0) {
                parts.add(count(pulses, "redstone trigger"));
            }
            return parts.isEmpty() ? "no triggers" : String.join(", ", parts);
        }

        /** Labels with blocks and their distinct blocks; loaded and air only cover the positions that were checked. */
        private record Labels(int labels, int blocks, int loaded, int air) {
        }
    }

    static final class Dire {
        private static final int ONLY_NEARBY = 27;

        private final Class<?> machine;
        private final Class<?> clicker;
        private final Class<?> ranged;
        private final Class<?> controlled;
        private final Getter tickSpeed;
        private final Getter clickType;
        private final Getter clickTarget;
        private final Getter maxHoldTicks;
        private final Getter area;
        private final Getter xRadius;
        private final Getter yRadius;
        private final Getter zRadius;
        private final Getter redstone;
        private final Getter redstoneMode;

        Dire(Class<?> machine, Class<?> clicker, Class<?> ranged, Class<?> area, Class<?> controlled, Class<?> redstone)
                throws ReflectiveOperationException {
            this.machine = machine;
            this.clicker = clicker;
            this.ranged = ranged;
            this.controlled = controlled;
            tickSpeed = Getter.method(machine, "getTickSpeed");
            clickType = Getter.field(clicker, "clickType");
            clickTarget = Getter.field(clicker, "clickTarget");
            maxHoldTicks = Getter.field(clicker, "maxHoldTicks");
            this.area = Getter.method(ranged, "getAreaAffectingData");
            xRadius = Getter.field(area, "xRadius");
            yRadius = Getter.field(area, "yRadius");
            zRadius = Getter.field(area, "zRadius");
            this.redstone = Getter.method(controlled, "getRedstoneControlData");
            redstoneMode = Getter.field(redstone, "redstoneMode");
        }

        Row.Inspection inspect(Object block, String name) {
            boolean clicks = clicker.isInstance(block);
            // Other machines of this mod do not all share the scan, queue and one target per run of these three.
            if (!machine.isInstance(block) || !clicks && !name.contains("blockplacer") && !name.contains("fluidcollector")) {
                return null;
            }
            int speed = (Integer) tickSpeed.get(block);
            String mode = controlled.isInstance(block) ? name(redstoneMode.get(redstone.get(block))) : "";
            boolean pulsed = mode.equals("PULSE");
            String target = clicks ? name(clickTarget.get(block)) : "BLOCK";
            String action = clicks ? "clicks one target" : name.contains("blockplacer") ? "places one block" : "collects one fluid block";

            StringBuilder why = new StringBuilder(pulsed
                    ? "A redstone pulse starts it, after which it " + action + " per tick regardless of its tick speed."
                    : "It " + action + " every " + count(speed, "tick") + ".");
            boolean wide = false;
            if (ranged.isInstance(block)) {
                Object data = area.get(block);
                int x = size(xRadius.get(data));
                int y = size(yRadius.get(data));
                int z = size(zRadius.get(data));
                wide = x * y * z > ONLY_NEARBY;
                String where = " its area of " + x + "x" + y + "x" + z + " blocks";
                why.append(target.equals("BLOCK") || target.equals("AIR")
                        ? " When it has no targets left it checks every position in" + where + "."
                        : " When it has no targets left it searches for " + creatures(target) + " in" + where + ".");
            } else if (clicks && !target.equals("BLOCK") && !target.equals("AIR")) {
                why.append(" It targets ").append(creatures(target)).append(" in front of it.");
            }
            if (clicks && (Integer) clickType.get(block) == 2) {
                why.append(" It holds each click for up to ").append(count((Integer) maxHoldTicks.get(block), "tick")).append(".");
            }

            List<String> fix = new ArrayList<>();
            fix.add(pulsed ? "Send it redstone pulses less often."
                    : "Raise its tick speed setting, for example from " + speed + " to " + speed * 2 + " ticks, so it runs half as often.");
            if (wide) {
                fix.add("Make its area smaller.");
            }
            if (mode.equals("IGNORED")) {
                fix.add("It ignores redstone now, so use its redstone control to stop it while it is not needed.");
            }
            return new Row.Inspection(why.toString(), String.join(" ", fix));
        }

        private static int size(Object radius) {
            return (int) Math.round(1 + 2 * (Double) radius);
        }

        private static String creatures(String target) {
            return switch (target) {
                case "HOSTILE" -> "hostile mobs";
                case "PASSIVE" -> "animals";
                case "ADULT" -> "adult animals";
                case "CHILD" -> "baby animals";
                case "PLAYER" -> "players";
                default -> "living entities";
            };
        }
    }

    static final class Mekanism {
        private static final int LARGE_SOURCE = 100;

        private final Class<?> tile;
        private final Getter transmitter;
        private final Getter transit;
        private final Getter pathType;
        private final MethodHandle connection;

        Mekanism(Class<?> tile, Class<?> transmitter, Class<?> stack) throws ReflectiveOperationException {
            this.tile = tile;
            this.transmitter = Getter.method(tile, "getTransmitter");
            transit = Getter.method(transmitter, "getTransit");
            pathType = Getter.method(stack, "getPathType");
            connection = MethodHandles.publicLookup().unreflect(transmitter.getMethod("getConnectionType", Direction.class))
                    .asType(MethodType.methodType(Object.class, Object.class, Direction.class));
        }

        Row.Inspection inspect(Object block, Function<Direction, InventorySnapshot> sources) {
            if (!tile.isInstance(block)) {
                return null;
            }
            Object pipe = transmitter.get(block);
            Collection<?> travelling = (Collection<?>) transit.get(pipe);
            long lost = travelling.stream().filter(stack -> name(pathType.get(stack)).equals("NONE")).count();
            int pulling = 0;
            int slots = 0;
            for (Direction side : Direction.values()) {
                if (name(connection(pipe, side)).equals("PULL")) {
                    pulling++;
                    InventorySnapshot source = sources.apply(side);
                    slots += source == null ? 0 : source.slots();
                }
            }
            if (lost == 0 && pulling == 0) {
                return null;
            }
            List<String> why = new ArrayList<>();
            List<String> fix = new ArrayList<>();
            if (lost > 0) {
                why.add(lost + " of the " + count(travelling.size(), "stack") + " in this pipe " + (lost == 1 ? "has" : "have")
                        + " no destination, so it keeps searching for a new path.");
                fix.add("Give those items a destination, for example an overflow chest, or empty the full one.");
            }
            if (pulling > 0) {
                why.add("It pulls items on " + count(pulling, "side") + (slots > 0 ? " from " + count(slots, "slot") : "")
                        + "; every attempt reads all those slots and then searches a path for what it found.");
                fix.add(slots >= LARGE_SOURCE ? "Pull from a small buffer instead of the large inventory."
                        : "Set sides that do not need to pull to normal or push, and shorten the pipe network behind it.");
            }
            return new Row.Inspection(String.join(" ", why), String.join(" ", fix));
        }

        private Object connection(Object pipe, Direction side) {
            try {
                return (Object) connection.invokeExact(pipe, side);
            } catch (Throwable e) {
                throw rethrow(e);
            }
        }
    }

    static final class Create {
        private static final String FIRST_USE = " The first machine to do this after a start or reload also builds the recipe list for all of them.";
        private static final String RESCAN = " If the server just started or reloaded, rescan first.";

        private final Class<?> saw;
        private final Class<?> basinOperator;
        private final Class<?> basin;
        private final Getter speed;
        private final Getter inventory;
        private final Getter remainingTime;
        private final Getter appliedRecipe;

        Create(Class<?> kinetic, Class<?> saw, Class<?> processing, Class<?> basinOperator, Class<?> basin) throws ReflectiveOperationException {
            this.saw = saw;
            this.basinOperator = basinOperator;
            this.basin = basin;
            speed = Getter.method(kinetic, "getSpeed");
            inventory = Getter.field(saw, "inventory");
            remainingTime = Getter.field(processing, "remainingTime");
            appliedRecipe = Getter.field(processing, "appliedRecipe");
        }

        Row.Inspection inspect(Object block, BlockState state, Object twoBelow) {
            boolean cuts = saw.isInstance(block);
            if (!cuts && !(basinOperator.isInstance(block) && basin.isInstance(twoBelow)) || (Float) speed.get(block) == 0) {
                return null;
            }
            if (!cuts) {
                return new Row.Inspection("It works on a basin and looks for a matching recipe when the basin contents change." + FIRST_USE,
                        "Keep only the ingredients of one recipe in the basin, and feed them in batches instead of one by one." + RESCAN);
            }
            Direction facing = state.getOptionalValue(BlockStateProperties.FACING).orElse(null);
            if (facing == null || facing == Direction.DOWN) {
                return null;
            }
            if (facing != Direction.UP) {
                return new Row.Inspection("It cuts the block in front of it; for a tree it searches all connected logs and leaves at once.",
                        "Let it cut smaller trees, or cut less often.");
            }
            Object items = inventory.get(block);
            if ((Boolean) appliedRecipe.get(items) && (Float) remainingTime.get(items) == 0 && !empty((IItemHandler) items)) {
                return new Row.Inspection("Its finished items cannot leave, so it retries the output every tick.",
                        "Empty or speed up the belt, funnel or container behind the saw.");
            }
            return new Row.Inspection(
                    "It searches all cutting and stonecutting recipes for every stack, at the start and again at the end." + FIRST_USE,
                    "Feed it full stacks instead of single items, so it searches less often." + RESCAN);
        }

        private static boolean empty(IItemHandler items) {
            for (int slot = 0; slot < items.getSlots(); slot++) {
                if (!items.getStackInSlot(slot).isEmpty()) {
                    return false;
                }
            }
            return true;
        }
    }

    // Holder classes: each mod is only looked up once one of its blocks is inspected.
    private static final class SfmHolder {
        private static final Sfm ACCESS = load("Super Factory Manager", () -> new Sfm(
                type("ca.teamdman.sfm.common.blockentity.ManagerBlockEntity"),
                type("ca.teamdman.sfml.ast.Program"),
                type("ca.teamdman.sfml.ast.TimerTrigger"),
                type("ca.teamdman.sfml.ast.Interval"),
                type("ca.teamdman.sfm.common.label.LabelPositionHolder"),
                // Read from the registry, because SFM's own accessor fills a cache.
                () -> BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(ResourceLocation.fromNamespaceAndPath("sfm", "labels")).orElseThrow()));
    }

    private static final class DireHolder {
        private static final Dire ACCESS = load("Just Dire Things", () -> new Dire(
                type("com.direwolf20.justdirethings.common.blockentities.basebe.BaseMachineBE"),
                type("com.direwolf20.justdirethings.common.blockentities.ClickerT1BE"),
                type("com.direwolf20.justdirethings.common.blockentities.basebe.AreaAffectingBE"),
                type("com.direwolf20.justdirethings.util.interfacehelpers.AreaAffectingData"),
                type("com.direwolf20.justdirethings.common.blockentities.basebe.RedstoneControlledBE"),
                type("com.direwolf20.justdirethings.util.interfacehelpers.RedstoneControlData")));
    }

    private static final class MekanismHolder {
        private static final Mekanism ACCESS = load("Mekanism", () -> new Mekanism(
                type("mekanism.common.tile.transmitter.TileEntityLogisticalTransporterBase"),
                type("mekanism.common.content.network.transmitter.LogisticalTransporterBase"),
                type("mekanism.common.content.transporter.TransporterStack")));
    }

    private static final class CreateHolder {
        private static final Create ACCESS = load("Create", () -> new Create(
                type("com.simibubi.create.content.kinetics.base.KineticBlockEntity"),
                type("com.simibubi.create.content.kinetics.saw.SawBlockEntity"),
                type("com.simibubi.create.content.processing.recipe.ProcessingInventory"),
                type("com.simibubi.create.content.processing.basin.BasinOperatingBlockEntity"),
                type("com.simibubi.create.content.processing.basin.BasinBlockEntity")));
    }

    @FunctionalInterface
    private interface Loader<T> {
        T load() throws ReflectiveOperationException;
    }

    private static <T> T load(String mod, Loader<T> loader) {
        try {
            return loader.load();
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.warn("Unsupported {} version, its blocks are not explained", mod, e);
            return null;
        }
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, false, AutomationInspector.class.getClassLoader());
    }

    private static RuntimeException rethrow(Throwable e) {
        if (e instanceof Error error) {
            throw error;
        }
        return e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
    }

    private static String name(Object constant) {
        return ((Enum<?>) constant).name();
    }

    private static String count(int amount, String noun) {
        return amount + " " + noun + (amount == 1 ? "" : "s");
    }

    private static String millis(long nanos) {
        return String.format(Locale.ROOT, "%.1f ms", nanos / 1_000_000.0);
    }

    private record Getter(MethodHandle handle) {
        private static final MethodType TYPE = MethodType.methodType(Object.class, Object.class);

        static Getter method(Class<?> owner, String name) throws ReflectiveOperationException {
            return new Getter(MethodHandles.publicLookup().unreflect(owner.getMethod(name)).asType(TYPE));
        }

        static Getter field(Class<?> owner, String name) throws ReflectiveOperationException {
            return new Getter(MethodHandles.publicLookup().unreflectGetter(owner.getField(name)).asType(TYPE));
        }

        Object get(Object target) {
            try {
                return (Object) handle.invokeExact(target);
            } catch (Throwable e) {
                throw rethrow(e);
            }
        }
    }
}
