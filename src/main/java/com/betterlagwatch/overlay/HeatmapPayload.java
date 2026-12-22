package com.betterlagwatch.overlay;

import com.betterlagwatch.BetterLagWatch;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = BetterLagWatch.MOD_ID)
public record HeatmapPayload(List<Entry> entries) implements CustomPacketPayload {
    public static final int MAX_ENTRIES = 1024;
    // Together with MAX_ENTRIES these keep a full heatmap under the 1 MiB custom payload limit.
    static final int MAX_DIM_LENGTH = 512;
    static final int MAX_LABEL_LENGTH = 128;
    // Not "heatmap": clients using that id reject over 256 entries, and a version mismatch would block their login.
    public static final Type<HeatmapPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(BetterLagWatch.MOD_ID, "nearby_heatmap"));
    public static final StreamCodec<ByteBuf, HeatmapPayload> STREAM_CODEC =
            Entry.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ENTRIES)).map(HeatmapPayload::new, HeatmapPayload::entries);

    private static final String PROTOCOL_VERSION = "1";

    public HeatmapPayload {
        entries = List.copyOf(entries);
    }

    /** Whether the player's client has this mod and can receive a heatmap; false for vanilla clients. */
    public static boolean supported(ServerPlayer player) {
        return player.connection.hasChannel(TYPE);
    }

    /** Replaces the player's heatmap with the first {@link #MAX_ENTRIES} entries; does nothing when unsupported. */
    public static void send(ServerPlayer player, List<Entry> entries) {
        if (supported(player)) {
            PacketDistributor.sendToPlayer(player, limited(entries));
        }
    }

    static HeatmapPayload limited(List<Entry> entries) {
        return new HeatmapPayload(entries.subList(0, Math.min(entries.size(), MAX_ENTRIES)));
    }

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(PROTOCOL_VERSION).optional()
                .playToClient(TYPE, STREAM_CODEC, (payload, context) -> ClientHeatmap.accept(payload));
    }

    @Override
    public Type<HeatmapPayload> type() {
        return TYPE;
    }

    public record Entry(String dim, int x, int y, int z, double microsPerTick, String label) {
        static final StreamCodec<ByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(MAX_DIM_LENGTH), Entry::dim,
                ByteBufCodecs.VAR_INT, Entry::x,
                ByteBufCodecs.VAR_INT, Entry::y,
                ByteBufCodecs.VAR_INT, Entry::z,
                ByteBufCodecs.DOUBLE, Entry::microsPerTick,
                ByteBufCodecs.stringUtf8(MAX_LABEL_LENGTH), Entry::label,
                Entry::new);

        public Entry {
            label = StringUtil.truncateStringIfNecessary(label, MAX_LABEL_LENGTH, true);
        }
    }
}
