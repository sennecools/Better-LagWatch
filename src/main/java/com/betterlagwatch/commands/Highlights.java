package com.betterlagwatch.commands;

import com.betterlagwatch.profiler.Spot;
import com.mojang.math.Transformation;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class Highlights {
    private static final float OUTLINE_SCALE = 1.01F;
    private static final float VIEW_RANGE = 16.0F;
    private static final double LABEL_HEIGHT = 1.25;
    private static final double YELLOW_MICROS = 1_000.0;
    private static final double RED_MICROS = 5_000.0;

    // Wall time, because 20 seconds of ticks last longer on a lagging server.
    private static final HighlightLifecycle ACTIVE = new HighlightLifecycle(TimeUnit.SECONDS.toNanos(20));

    private Highlights() {
    }

    public static void show(ServerPlayer player, Spot spot, double micros) {
        if (!dimension(player).equals(spot.dim())) {
            player.displayClientMessage(Component.literal("That spot is in " + spot.dim() + ", go there to highlight it")
                    .withStyle(ChatFormatting.RED), true);
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos pos = new BlockPos(spot.x(), spot.y(), spot.z());
        ChatFormatting color = color(micros);
        Display outline = outline(level, outlined(stateAt(level, pos)), color);
        Display label = label(level, micros, color);

        ServerGamePacketListenerImpl connection = player.connection;
        connection.send(new ClientboundBundlePacket(List.of(
                add(outline, Vec3.atLowerCornerOf(pos)), data(outline),
                add(label, Vec3.atBottomCenterOf(pos).add(0.0, LABEL_HEIGHT, 0.0)), data(label))));
        ACTIVE.show(player.getUUID(), spot, System.nanoTime(),
                () -> connection.send(new ClientboundRemoveEntitiesPacket(outline.getId(), label.getId())));
    }

    public static void tick(MinecraftServer server) {
        ACTIVE.tick(System.nanoTime(), viewer -> dimension(server, viewer));
    }

    public static void clear(ServerPlayer player) {
        ACTIVE.clear(player.getUUID());
    }

    public static void reset() {
        ACTIVE.clearAll();
    }

    private static String dimension(MinecraftServer server, UUID viewer) {
        ServerPlayer player = server.getPlayerList().getPlayer(viewer);
        return player == null ? null : dimension(player);
    }

    private static String dimension(ServerPlayer player) {
        return player.serverLevel().dimension().location().toString();
    }

    private static ClientboundAddEntityPacket add(Display display, Vec3 at) {
        return new ClientboundAddEntityPacket(display.getId(), display.getUUID(), at.x, at.y, at.z,
                0.0F, 0.0F, display.getType(), 0, Vec3.ZERO, 0.0);
    }

    private static ClientboundSetEntityDataPacket data(Display display) {
        return new ClientboundSetEntityDataPacket(display.getId(), display.getEntityData().getNonDefaultValues());
    }

    private static BlockState stateAt(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    // Only model blocks draw an outline in a block display.
    private static BlockState outlined(BlockState state) {
        return state.getRenderShape() == RenderShape.MODEL ? state : Blocks.GLASS.defaultBlockState();
    }

    static ChatFormatting color(double micros) {
        if (micros >= RED_MICROS) {
            return ChatFormatting.RED;
        }
        return micros >= YELLOW_MICROS ? ChatFormatting.YELLOW : ChatFormatting.GREEN;
    }

    static Display outline(Level level, BlockState state, ChatFormatting color) {
        Vector3f offset = new Vector3f((1.0F - OUTLINE_SCALE) / 2.0F);
        Transformation centred = new Transformation(offset, null, new Vector3f(OUTLINE_SCALE), null);
        CompoundTag tag = visible();
        tag.put("block_state", NbtUtils.writeBlockState(state));
        tag.putBoolean("Glowing", true);
        tag.putInt("glow_color_override", color.getColor());
        tag.put("transformation", Transformation.CODEC.encodeStart(NbtOps.INSTANCE, centred).getOrThrow());
        Display display = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, level);
        display.load(tag);
        return display;
    }

    static Display label(Level level, double micros, ChatFormatting color) {
        Component text = Component.literal(String.format(Locale.ROOT, "%.3f ms/t", micros / 1000.0)).withStyle(color);
        CompoundTag tag = visible();
        tag.putString("text", Component.Serializer.toJson(text, level.registryAccess()));
        tag.putString("alignment", "center");
        tag.putString("billboard", "center");
        tag.putBoolean("see_through", true);
        Display display = new Display.TextDisplay(EntityType.TEXT_DISPLAY, level);
        display.load(tag);
        return display;
    }

    private static CompoundTag visible() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("view_range", VIEW_RANGE);
        tag.put("brightness", Brightness.CODEC.encodeStart(NbtOps.INSTANCE, Brightness.FULL_BRIGHT).getOrThrow());
        return tag;
    }
}
