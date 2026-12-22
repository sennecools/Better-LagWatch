package com.betterlagwatch.overlay;

import com.betterlagwatch.BetterLagWatch;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

@EventBusSubscriber(modid = BetterLagWatch.MOD_ID, value = Dist.CLIENT)
public final class HeatmapRenderer {
    private static final double GROW = 0.005;
    private static final double CULL_MARGIN = 1.0;
    private static final double LABEL_LIFT = 0.35;
    private static final double FILL_ALPHA = 0.35;
    private static final double EDGE_ALPHA = 0.9;
    private static final float NEAR_PLANE = 0.05F;
    private static final int PANEL_COLOR = 0xB0101010;
    private static final int PANEL_PADDING = 2;
    private static final int TEXT_COLOR = 0xFFFFFFFF;

    private HeatmapRenderer() {
    }

    @SubscribeEvent
    static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientHeatmap.clear();
    }

    // AFTER_LEVEL draws on the main target after Fabulous graphics has merged its layers.
    @SubscribeEvent
    static void onRenderLevel(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || minecraft.level == null) {
            return;
        }
        String dim = minecraft.level.dimension().location().toString();
        Vec3 camera = event.getCamera().getPosition();
        List<HeatmapPayload.Entry> farthestFirst = ClientHeatmap.entries().stream()
                .filter(entry -> entry.dim().equals(dim))
                .filter(entry -> event.getFrustum().isVisible(box(entry).inflate(CULL_MARGIN)))
                .sorted(Comparator.comparingDouble(
                        (HeatmapPayload.Entry entry) -> box(entry).getCenter().distanceToSqr(camera)).reversed())
                .toList();
        if (farthestFirst.isEmpty()) {
            return;
        }
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        drawBoxes(farthestFirst, event.getModelViewMatrix(), camera, buffers);
        drawLabels(farthestFirst, event, camera, buffers);
    }

    private static void drawBoxes(List<HeatmapPayload.Entry> entries, Matrix4f view, Vec3 camera,
            MultiBufferSource.BufferSource buffers) {
        long now = Util.getMillis();
        PoseStack pose = new PoseStack();
        pose.mulPose(view);

        VertexConsumer fill = buffers.getBuffer(Types.FILL);
        for (HeatmapPayload.Entry entry : entries) {
            HeatColor heat = HeatColor.of(entry.microsPerTick());
            fillBox(fill, pose.last().pose(), box(entry).inflate(GROW).move(camera.reverse()),
                    heat.argb(FILL_ALPHA * heat.pulse(now)));
        }
        buffers.endBatch(Types.FILL);

        VertexConsumer edges = buffers.getBuffer(Types.EDGES);
        for (HeatmapPayload.Entry entry : entries) {
            HeatColor heat = HeatColor.of(entry.microsPerTick());
            int rgb = heat.rgb();
            LevelRenderer.renderLineBox(pose, edges, box(entry).inflate(GROW).move(camera.reverse()),
                    (rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F,
                    (float) (EDGE_ALPHA * heat.pulse(now)));
        }
        buffers.endBatch(Types.EDGES);
    }

    private static void drawLabels(List<HeatmapPayload.Entry> entries, RenderLevelStageEvent event, Vec3 camera,
            MultiBufferSource.BufferSource buffers) {
        Minecraft minecraft = Minecraft.getInstance();
        Matrix4f projection = event.getProjectionMatrix();
        float focal = new Vector3f(projection.m01(), projection.m11(), projection.m21()).length();
        float pixelAtUnitDepth = 2.0F / (focal * minecraft.getMainRenderTarget().height);
        float guiScale = (float) minecraft.getWindow().getGuiScale();

        for (HeatmapPayload.Entry entry : entries) {
            AABB box = box(entry);
            Vector3f anchor = box.getCenter().with(Direction.Axis.Y, box.maxY + LABEL_LIFT)
                    .subtract(camera).toVector3f();
            event.getModelViewMatrix().transformPosition(anchor);
            float depth = projection.transform(new Vector4f(anchor, 1.0F)).w();
            if (depth > NEAR_PLANE) {
                // Whole screen pixels per font pixel at any distance keep the glyphs sharp.
                float scale = depth * pixelAtUnitDepth * guiScale;
                drawLabel(entry, new Matrix4f().translation(anchor).scale(scale, -scale, scale), minecraft.font, buffers);
            }
        }
    }

    // Panel and text are separate batches because one sorted text batch can put the panel over the glyphs.
    private static void drawLabel(HeatmapPayload.Entry entry, Matrix4f matrix, Font font,
            MultiBufferSource.BufferSource buffers) {
        Component text = Component.literal(String.format(Locale.ROOT, "%.1f ms/t", entry.microsPerTick() / 1_000.0))
                .withColor(HeatColor.of(entry.microsPerTick()).rgb())
                .append(Component.literal(" · " + entry.label()).withColor(TEXT_COLOR));
        int width = font.width(text);
        int left = -width / 2;
        int top = -font.lineHeight;

        VertexConsumer panel = buffers.getBuffer(Types.FILL);
        float x0 = left - PANEL_PADDING;
        float x1 = left + width + PANEL_PADDING;
        float y0 = top - PANEL_PADDING;
        float y1 = PANEL_PADDING;
        panel.addVertex(matrix, x0, y0, 0).setColor(PANEL_COLOR);
        panel.addVertex(matrix, x0, y1, 0).setColor(PANEL_COLOR);
        panel.addVertex(matrix, x1, y1, 0).setColor(PANEL_COLOR);
        panel.addVertex(matrix, x1, y0, 0).setColor(PANEL_COLOR);
        buffers.endBatch(Types.FILL);

        font.drawInBatch(text, left, top, TEXT_COLOR, false, matrix, buffers, Font.DisplayMode.SEE_THROUGH, 0,
                LightTexture.FULL_BRIGHT);
        buffers.endBatch();
    }

    private static AABB box(HeatmapPayload.Entry entry) {
        return new AABB(entry.x(), entry.y(), entry.z(), entry.x() + 1.0, entry.y() + 1.0, entry.z() + 1.0);
    }

    private static void fillBox(VertexConsumer out, Matrix4f matrix, AABB box, int color) {
        float x0 = (float) box.minX;
        float y0 = (float) box.minY;
        float z0 = (float) box.minZ;
        float x1 = (float) box.maxX;
        float y1 = (float) box.maxY;
        float z1 = (float) box.maxZ;
        quad(out, matrix, color, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        quad(out, matrix, color, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0);
        quad(out, matrix, color, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
        quad(out, matrix, color, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
        quad(out, matrix, color, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        quad(out, matrix, color, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
    }

    private static void quad(VertexConsumer out, Matrix4f matrix, int color, float... corners) {
        for (int i = 0; i < corners.length; i += 3) {
            out.addVertex(matrix, corners[i], corners[i + 1], corners[i + 2]).setColor(color);
        }
    }

    // Nested so mod loading does not initialize RenderType before the client is ready.
    private static final class Types {
        private static final int BUFFER_SIZE = 1536;

        static final RenderType FILL = RenderType.create("betterlagwatch_heat_fill",
                DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, BUFFER_SIZE,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setCullState(RenderStateShard.NO_CULL)
                        .createCompositeState(false));

        static final RenderType EDGES = RenderType.create("betterlagwatch_heat_edges",
                DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, BUFFER_SIZE,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                        .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.empty()))
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setCullState(RenderStateShard.NO_CULL)
                        .createCompositeState(false));
    }
}
