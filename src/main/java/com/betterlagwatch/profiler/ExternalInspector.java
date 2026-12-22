package com.betterlagwatch.profiler;

import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.BlockCapability;
import org.slf4j.Logger;

/** Explains AE2 and ExtendedAE buses and pattern providers by what they and the blocks they face hold right after the scan. */
final class ExternalInspector {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TARGET_SEPARATOR = " -> ";
    private static final int MAX_LISTED = 3;

    private ExternalInspector() {
    }

    /** The block on one side of a device; items is null when it has no item slots that can be read. */
    record Target(Direction side, String id, InventorySnapshot items) {
        private String describe() {
            return items == null ? id : id + " (" + usage(items) + ")";
        }
    }

    record Stack(String id, long amount) {
    }

    /** Stacks a provider still has to move; sendTarget is null when it is not sending or has not picked a side. */
    record Provider(List<Stack> sending, Target sendTarget, List<Stack> returning, int returnSlots, List<Target> targets) {
    }

    static Row.Inspection inspect(ServerLevel level, BlockPos pos, Row row) {
        BlockEntity host = level.getBlockEntity(pos);
        if (!row.kind().equals("ae2_node") || host == null || Ae.API == null) {
            return null;
        }
        try {
            if (row.side().isEmpty()) {
                return row.name().equals(BuiltInRegistries.BLOCK.getKey(host.getBlockState().getBlock()).toString())
                        ? Ae.API.provider(level, pos, host) : null;
            }
            Direction side = side(row.side());
            return side == null ? null : Ae.API.part(level, pos, host, side, row.name());
        } catch (Throwable e) {
            if (e instanceof Error error) {
                throw error;
            }
            throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
    }

    static Direction side(String side) {
        int separator = side.indexOf(TARGET_SEPARATOR);
        return Direction.byName(separator < 0 ? side : side.substring(0, separator));
    }

    static Row.Inspection storageBus(Target target, boolean meStorage, boolean extractableOnly) {
        if (meStorage) {
            return new Row.Inspection("This bus reads the ME storage behind " + target.id() + " instead of scanning item slots.",
                    "Keep the storage in one network where possible and avoid networks that read each other through interfaces.");
        }
        InventorySnapshot items = target.items();
        if (items == null) {
            return new Row.Inspection("No item slots of " + target.id() + " could be read from the side this bus uses.",
                    "This is normal for fluid or chemical storage. Otherwise check that the bus faces the right block, or remove it.");
        }
        String why = "Every update of this bus scans all " + slots(items.slots()) + " of " + target.id() + ", empty ones too; "
                + usage(items) + ".";
        String fix = "Move items whose amounts keep changing to ME drives, because an unchanged storage is scanned less often, "
                + "or point the bus at fewer slots. A filter on the bus does not shorten the scan.";
        if (extractableOnly) {
            why += " It also simulates taking items out of every filled slot, because Report Inaccessible Items is off.";
            fix = "Set Report Inaccessible Items to Yes on this bus to skip the extraction test, if all its items may be shown. " + fix;
        }
        return new Row.Inspection(why, fix);
    }

    static Row.Inspection importBus(Target target) {
        InventorySnapshot items = target.items();
        if (items != null && items.scanned() == items.slots() && items.occupied() == 0) {
            return new Row.Inspection("This bus had nothing to import: all " + slots(items.slots()) + " of " + target.id() + " were empty.",
                    "Remove the bus if it is rarely needed, or let redstone enable it only when there is something to import.");
        }
        return new Row.Inspection("This bus searches " + target.describe() + " for things to import and runs more often while it finds some.",
                "Limit what flows into this block, import from fewer slots and replace several buses on it with one that has acceleration cards.");
    }

    static Row.Inspection exportBus(Target target) {
        InventorySnapshot items = target.items();
        if (items != null && items.full() == items.slots()) {
            return new Row.Inspection("This bus had no room to export into: all " + slots(items.slots()) + " of " + target.id() + " were full.",
                    "Empty " + target.id() + " faster, or let redstone switch the bus off while it is full.");
        }
        return new Row.Inspection("This bus exports into " + target.describe() + " and runs more often while it can move something.",
                "Remove filter entries it does not need and let redstone switch the bus off while the target has enough.");
    }

    static Row.Inspection provider(Provider provider) {
        List<String> why = new ArrayList<>();
        List<String> fix = new ArrayList<>();
        if (!provider.returning().isEmpty()) {
            int used = provider.returning().size();
            String stacks = list(provider.returning());
            why.add("Right after the scan its return buffer held " + stacks + " in " + used + " of " + slots(provider.returnSlots())
                    + ". Every run tries to insert each of these stacks into the ME network."
                    + (used == provider.returnSlots() ? " With no empty slot left, other results cannot be returned." : ""));
            fix.add("Rescan: if the same stacks are still there, make sure the ME network has room for them and that no partition or filter "
                    + "rejects them. If they change, results arrive in many small runs, so spread the pattern over more providers.");
        }
        if (!provider.sending().isEmpty()) {
            Target target = provider.sendTarget();
            why.add("Right after the scan it still had to push " + list(provider.sending())
                    + (target == null ? "" : " " + target.side().getSerializedName() + " into " + target.describe()) + ".");
            fix.add("Rescan: if the same ingredients are still waiting, make room in " + (target == null ? "the machine" : target.id())
                    + " and check that it accepts them from this side.");
        }
        if (why.isEmpty()) {
            String targets = provider.targets().stream()
                    .map(target -> target.side().getSerializedName() + TARGET_SEPARATOR + target.describe())
                    .collect(Collectors.joining(", "));
            why.add("Right after the scan it had nothing left to push or return, so this was work it finished during the scan."
                    + (targets.isEmpty() ? "" : " It pushes into: " + targets + "."));
            fix.add("Nothing is stuck here. If it stays costly in a longer scan, spread its patterns over more providers and machines.");
        }
        return new Row.Inspection(String.join(" ", why), String.join(" ", fix));
    }

    private static String usage(InventorySnapshot items) {
        String scanned = items.scanned() < items.slots() ? "the first " + items.scanned() + " of " + items.slots() : "" + items.slots();
        return items.occupied() + " of " + scanned + " slots in use, " + items.full() + " full";
    }

    private static String slots(int count) {
        return count + (count == 1 ? " slot" : " slots");
    }

    private static String list(List<Stack> stacks) {
        Map<String, Long> amounts = new LinkedHashMap<>();
        stacks.forEach(stack -> amounts.merge(stack.id(), stack.amount(), Long::sum));
        String listed = amounts.entrySet().stream().limit(MAX_LISTED)
                .map(entry -> entry.getValue() + " " + entry.getKey())
                .collect(Collectors.joining(", "));
        return amounts.size() > MAX_LISTED ? listed + " and " + (amounts.size() - MAX_LISTED) + " more" : listed;
    }

    private static Target target(ServerLevel level, BlockPos pos, Direction side) {
        BlockPos target = pos.relative(side);
        return new Target(side, BuiltInRegistries.BLOCK.getKey(level.getBlockState(target).getBlock()).toString(),
                InventorySnapshot.readCapability(level, target, side.getOpposite()));
    }

    // Holder class: AE2 is only looked up once one of its rows is inspected.
    private static final class Ae {
        private static final Ae API = load();

        private final Class<?> partHostType;
        private final Class<?> providerType;
        private final BlockCapability<?, Direction> meStorage;
        private final Object storageFilter;
        private final MethodHandle part;
        private final MethodHandle partItem;
        private final MethodHandle configManager;
        private final MethodHandle setting;
        private final MethodHandle targets;
        private final MethodHandle logic;
        private final MethodHandle sendList;
        private final MethodHandle sendDirection;
        private final MethodHandle returnInv;
        private final MethodHandle returnSize;
        private final MethodHandle returnStack;
        private final MethodHandle stackKey;
        private final MethodHandle stackAmount;
        private final MethodHandle keyId;

        @SuppressWarnings("unchecked")
        private Ae() throws ReflectiveOperationException {
            Class<?> partType = type("appeng.api.parts.IPart");
            Class<?> configurable = type("appeng.api.util.IConfigurableObject");
            Class<?> manager = type("appeng.api.util.IConfigManager");
            Class<?> logicType = type("appeng.helpers.patternprovider.PatternProviderLogic");
            Class<?> returnType = type("appeng.helpers.patternprovider.PatternProviderReturnInventory");
            Class<?> stack = type("appeng.api.stacks.GenericStack");
            Class<?> key = type("appeng.api.stacks.AEKey");
            partHostType = type("appeng.api.parts.IPartHost");
            providerType = type("appeng.helpers.patternprovider.PatternProviderLogicHost");
            meStorage = (BlockCapability<?, Direction>) type("appeng.api.AECapabilities").getField("ME_STORAGE").get(null);
            storageFilter = type("appeng.api.config.Settings").getField("STORAGE_FILTER").get(null);
            part = method(partHostType, "getPart", partType, Direction.class);
            partItem = method(partType, "getPartItem", type("appeng.api.parts.IPartItem"));
            configManager = method(configurable, "getConfigManager", manager);
            setting = method(manager, "getSetting", Enum.class, type("appeng.api.config.Setting"));
            targets = method(providerType, "getTargets", EnumSet.class);
            logic = method(providerType, "getLogic", logicType);
            sendList = field(logicType, "sendList");
            sendDirection = field(logicType, "sendDirection");
            returnInv = method(logicType, "getReturnInv", returnType);
            returnSize = method(returnType, "size", int.class);
            returnStack = method(returnType, "getStack", stack, int.class);
            stackKey = method(stack, "what", key);
            stackAmount = method(stack, "amount", long.class);
            keyId = method(key, "getId", ResourceLocation.class);
        }

        private static Ae load() {
            try {
                return new Ae();
            } catch (ReflectiveOperationException | InaccessibleObjectException | LinkageError e) {
                LOGGER.error("Unsupported AE2 version, buses and pattern providers are not explained", e);
                return null;
            }
        }

        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(name, false, ExternalInspector.class.getClassLoader());
        }

        private static MethodHandle method(Class<?> owner, String name, Class<?> result, Class<?>... parameters)
                throws ReflectiveOperationException {
            return MethodHandles.publicLookup().findVirtual(owner, name, MethodType.methodType(result, parameters));
        }

        private static MethodHandle field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(field);
        }

        private Row.Inspection part(ServerLevel level, BlockPos pos, BlockEntity host, Direction side, String name) throws Throwable {
            Object device = partHostType.isInstance(host) ? (Object) part.invoke(host, side) : null;
            // The part can have been replaced since it was measured.
            if (device == null || !name.equals(BuiltInRegistries.ITEM.getKey(((ItemLike) partItem.invoke(device)).asItem()).toString())) {
                return null;
            }
            if (name.endsWith("storage_bus")) {
                boolean network = level.getCapability(meStorage, pos.relative(side), side.getOpposite()) != null;
                Enum<?> filter = (Enum<?>) setting.invoke((Object) configManager.invoke(device), storageFilter);
                return storageBus(target(level, pos, side), network, filter.name().equals("EXTRACTABLE_ONLY"));
            }
            if (name.contains("import_bus")) {
                return importBus(target(level, pos, side));
            }
            return name.contains("export_bus") ? exportBus(target(level, pos, side)) : provider(level, pos, device);
        }

        private Row.Inspection provider(ServerLevel level, BlockPos pos, Object device) throws Throwable {
            if (!providerType.isInstance(device)) {
                return null;
            }
            Object state = (Object) logic.invoke(device);
            List<Stack> sending = new ArrayList<>();
            for (Object stack : (List<?>) sendList.invoke(state)) {
                sending.add(stack(stack));
            }
            List<Stack> returning = new ArrayList<>();
            Object buffer = (Object) returnInv.invoke(state);
            int returnSlots = (int) returnSize.invoke(buffer);
            for (int slot = 0; slot < returnSlots; slot++) {
                Object stack = (Object) returnStack.invoke(buffer, slot);
                if (stack != null) {
                    returning.add(stack(stack));
                }
            }
            Direction direction = sending.isEmpty() ? null : (Direction) sendDirection.invoke(state);
            return ExternalInspector.provider(new Provider(sending, direction == null ? null : target(level, pos, direction),
                    returning, returnSlots, sending.isEmpty() && returning.isEmpty() ? machines(level, pos, device) : List.of()));
        }

        // Cables and other providers also expose item slots but are not machines to push into.
        private List<Target> machines(ServerLevel level, BlockPos pos, Object device) throws Throwable {
            List<Target> machines = new ArrayList<>();
            for (Object side : (EnumSet<?>) targets.invoke(device)) {
                BlockEntity neighbour = level.getBlockEntity(pos.relative((Direction) side));
                if (neighbour == null || partHostType.isInstance(neighbour) || providerType.isInstance(neighbour)) {
                    continue;
                }
                Target target = target(level, pos, (Direction) side);
                if (target.items() != null) {
                    machines.add(target);
                }
            }
            return machines;
        }

        private Stack stack(Object stack) throws Throwable {
            ResourceLocation id = (ResourceLocation) keyId.invoke((Object) stackKey.invoke(stack));
            return new Stack(id.toString(), (long) stackAmount.invoke(stack));
        }
    }
}
