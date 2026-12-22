package com.betterlagwatch.overlay;

import com.betterlagwatch.BetterLagWatch;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalDouble;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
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
        double range = minecraft.options.getEffectiveRenderDistance() * 16.0;
        List<HeatmapPayload.Entry> farthestFirst = ClientHeatmap.entries().stream()
                .filter(entry -> entry.dim().equals(dim))
                .filter(entry -> distanceSqr(entry, camera) <= range * range)
                .filter(entry -> event.getFrustum().isVisible(box(entry).inflate(CULL_MARGIN)))
                .sorted(Comparator.comparingDouble(
                        (HeatmapPayload.Entry entry) -> distanceSqr(entry, camera)).reversed())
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

    // Drawn in screen space on whole pixels, which keeps the glyphs sharp at any distance and under view bobbing.
    private static void drawLabels(List<HeatmapPayload.Entry> entries, RenderLevelStageEvent event, Vec3 camera,
            MultiBufferSource.BufferSource buffers) {
        Minecraft minecraft = Minecraft.getInstance();
        float guiScale = (float) minecraft.getWindow().getGuiScale();
        float screenWidth = minecraft.getMainRenderTarget().width / guiScale;
        float screenHeight = minecraft.getMainRenderTarget().height / guiScale;
        Matrix4f toClip = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());

        List<Label> labels = new ArrayList<>();
        List<HeatmapPayload.Entry> heaviestFirst = entries.stream()
                .sorted(Comparator.comparingDouble(HeatmapPayload.Entry::microsPerTick).reversed()).toList();
        for (HeatmapPayload.Entry entry : heaviestFirst) {
            Vector4f clip = toClip.transform(new Vector4f((float) (entry.x() + 0.5 - camera.x),
                    (float) (entry.y() + 1.0 + LABEL_LIFT - camera.y), (float) (entry.z() + 0.5 - camera.z), 1.0F));
            if (clip.w() <= NEAR_PLANE) {
                continue;
            }
            float x = snap((clip.x() / clip.w() + 1.0F) / 2.0F * screenWidth, guiScale);
            float y = snap((1.0F - clip.y() / clip.w()) / 2.0F * screenHeight, guiScale);
            Label label = Label.at(text(entry), x, y, minecraft.font);
            if (label.onScreen(screenWidth, screenHeight) && labels.stream().noneMatch(label::overlaps)) {
                labels.add(label);
            }
        }

        Matrix4f projection = RenderSystem.getProjectionMatrix();
        VertexSorting sorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0.0F, screenWidth, screenHeight, 0.0F, -1.0F, 1.0F),
                VertexSorting.ORTHOGRAPHIC_Z);
        Matrix4f identity = new Matrix4f();
        VertexConsumer panels = buffers.getBuffer(Types.FILL);
        for (Label label : labels) {
            quad(panels, identity, PANEL_COLOR, label.x0, label.y0, 0, label.x0, label.y1, 0,
                    label.x1, label.y1, 0, label.x1, label.y0, 0);
        }
        buffers.endBatch(Types.FILL);
        for (Label label : labels) {
            minecraft.font.drawInBatch(label.text, label.x0 + PANEL_PADDING, label.y0 + PANEL_PADDING, TEXT_COLOR, false,
                    identity, buffers, Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
        }
        buffers.endBatch();
        RenderSystem.setProjectionMatrix(projection, sorting);
    }

    private static Component text(HeatmapPayload.Entry entry) {
        return Component.literal(HeatColor.time(entry.microsPerTick()))
                .withColor(HeatColor.of(entry.microsPerTick()).rgb())
                .append(Component.literal(" · " + entry.label()).withColor(TEXT_COLOR));
    }

    private static float snap(float guiPixels, float guiScale) {
        return Math.round(guiPixels * guiScale) / guiScale;
    }

    private static double distanceSqr(HeatmapPayload.Entry entry, Vec3 camera) {
        return camera.distanceToSqr(entry.x() + 0.5, entry.y() + 0.5, entry.z() + 0.5);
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

    private record Label(Component text, float x0, float y0, float x1, float y1) {
        static Label at(Component text, float x, float bottom, Font font) {
            int width = font.width(text);
            float left = x - width / 2 - PANEL_PADDING;
            return new Label(text, left, bottom - font.lineHeight - 2 * PANEL_PADDING,
                    left + width + 2 * PANEL_PADDING, bottom);
        }

        boolean onScreen(float width, float height) {
            return x1 > 0 && x0 < width && y1 > 0 && y0 < height;
        }

        boolean overlaps(Label other) {
            return x0 < other.x1 && other.x0 < x1 && y0 < other.y1 && other.y0 < y1;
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
