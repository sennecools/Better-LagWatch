package com.betterlagwatch.overlay;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.minecraft.network.VarInt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HeatmapPayloadTest {
    private static final HeatmapPayload.Entry FURNACE =
            new HeatmapPayload.Entry("minecraft:overworld", 1, 64, 3, 12.75, "minecraft:furnace");
    private static final HeatmapPayload.Entry FAR =
            new HeatmapPayload.Entry("minecraft:the_nether", -29_999_984, -64, 29_999_984, 0.001, "Größe ⚙");

    @AfterEach
    void clearHeatmap() {
        ClientHeatmap.clear();
    }

    @Test
    void roundTripKeepsEveryFieldAndTheOrder() {
        HeatmapPayload payload = new HeatmapPayload(List.of(FAR, FURNACE));

        assertEquals(payload, roundTrip(payload));
    }

    @Test
    void roundTripsAnEmptyHeatmap() {
        assertEquals(List.of(), roundTrip(new HeatmapPayload(List.of())).entries());
    }

    @Test
    void roundTripsTheMaximumNumberOfEntries() {
        HeatmapPayload payload = new HeatmapPayload(numbered(HeatmapPayload.MAX_ENTRIES));

        assertEquals(payload, roundTrip(payload));
    }

    @Test
    void limitedKeepsOnlyTheFirstEntries() {
        assertEquals(numbered(HeatmapPayload.MAX_ENTRIES),
                HeatmapPayload.limited(numbered(HeatmapPayload.MAX_ENTRIES + 1)).entries());
        assertEquals(List.of(FURNACE), HeatmapPayload.limited(List.of(FURNACE)).entries());
    }

    @Test
    void refusesToEncodeTooManyEntries() {
        HeatmapPayload payload = new HeatmapPayload(numbered(HeatmapPayload.MAX_ENTRIES + 1));

        assertThrows(EncoderException.class, () -> HeatmapPayload.STREAM_CODEC.encode(Unpooled.buffer(), payload));
    }

    @Test
    void refusesToDecodeTooManyEntries() {
        ByteBuf buffer = Unpooled.buffer();
        VarInt.write(buffer, HeatmapPayload.MAX_ENTRIES + 1);

        assertThrows(DecoderException.class, () -> HeatmapPayload.STREAM_CODEC.decode(buffer));
    }

    @Test
    void entriesAreAnImmutableCopy() {
        List<HeatmapPayload.Entry> source = new ArrayList<>(List.of(FURNACE));
        HeatmapPayload payload = new HeatmapPayload(source);
        source.add(FAR);

        assertEquals(List.of(FURNACE), payload.entries());
        assertThrows(UnsupportedOperationException.class, () -> payload.entries().add(FAR));
    }

    @Test
    void clientKeepsTheLatestHeatmapUntilCleared() {
        ClientHeatmap.accept(new HeatmapPayload(List.of(FURNACE)));
        ClientHeatmap.accept(new HeatmapPayload(List.of(FAR)));
        assertEquals(List.of(FAR), ClientHeatmap.entries());
        assertThrows(UnsupportedOperationException.class, () -> ClientHeatmap.entries().clear());

        ClientHeatmap.clear();
        assertEquals(List.of(), ClientHeatmap.entries());
    }

    private static List<HeatmapPayload.Entry> numbered(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new HeatmapPayload.Entry("minecraft:overworld", i, 64, -i, i / 2.0, "source " + i))
                .toList();
    }

    private static HeatmapPayload roundTrip(HeatmapPayload payload) {
        ByteBuf buffer = Unpooled.buffer();
        HeatmapPayload.STREAM_CODEC.encode(buffer, payload);
        HeatmapPayload decoded = HeatmapPayload.STREAM_CODEC.decode(buffer);
        assertEquals(0, buffer.readableBytes());
        return decoded;
    }
}
