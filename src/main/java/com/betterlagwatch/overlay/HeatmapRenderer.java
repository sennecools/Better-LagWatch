package com.betterlagwatch.overlay;

import com.betterlagwatch.BetterLagWatch;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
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
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

@EventBusSubscriber(modid = BetterLagWatch.MOD_ID, value = Dist.CLIENT)
public final class HeatmapRenderer {
    private static final double GROW = 0.002;
    private static final double CULL_MARGIN = 1.0;
    private static final double ENTITY_LABEL_LIFT = 0.75;
    private static final double FILL_ALPHA = 0.35;
    private static final double EDGE_ALPHA = 0.9;
    private static final double ENTITY_ALPHA_FACTOR = 0.4;
    private static final float LABEL_SCALE = 0.02F;
    private static final float LABEL_GAP = 0.01F;
    private static final float NEAR_PLANE = 0.05F;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int NO_BACKGROUND = 0;
    // Sorting glyphs by distance can put a shadow over its own text, so labels keep the order they are drawn in.
    private static final VertexSorting DRAW_ORDER = VertexSorting.byDistance(vertex -> 0.0F);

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
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || minecraft.level == null
                || minecraft.player == null) {
            return;
        }
        String dim = minecraft.level.dimension().location().toString();
        Vec3 camera = event.getCamera().getPosition();
        double range = minecraft.options.getEffectiveRenderDistance() * 16.0;
        List<Target> farthestFirst = ClientHeatmap.entries().stream()
                .filter(entry -> entry.dim().equals(dim))
                .filter(entry -> distanceSqr(entry, camera) <= range * range)
                .filter(entry -> event.getFrustum().isVisible(box(entry).inflate(CULL_MARGIN)))
                .sorted(Comparator.comparingDouble(
                        (HeatmapPayload.Entry entry) -> distanceSqr(entry, camera)).reversed())
                .map(entry -> new Target(entry, isEntity(minecraft.level, entry)))
                .toList();
        if (farthestFirst.isEmpty()) {
            return;
        }
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        DepthMode depth = DepthMode.of(minecraft.player.isSpectator());
        if (depth == DepthMode.XRAY) {
            RenderSystem.disableDepthTest();
        } else {
            restoreLevelDepth(minecraft);
        }
        drawBoxes(farthestFirst, event.getModelViewMatrix(), camera, buffers, depth);
        drawLabels(farthestFirst, event, camera, buffers, depth);
    }

    // Fabulous graphics clears the main depth buffer while merging its layers; the translucent layer still holds it.
    private static void restoreLevelDepth(Minecraft minecraft) {
        RenderTarget translucent = minecraft.levelRenderer.getTranslucentTarget();
        if (translucent != null) {
            RenderTarget main = minecraft.getMainRenderTarget();
            main.copyDepthFrom(translucent);
            main.bindWrite(false);
        }
    }

    // Every profiled block kind has a block entity, so a position without one was measured on an entity.
    private static boolean isEntity(Level level, HeatmapPayload.Entry entry) {
        return level.getBlockEntity(new BlockPos(entry.x(), entry.y(), entry.z())) == null;
    }

    private static void drawBoxes(List<Target> targets, Matrix4f view, Vec3 camera,
            MultiBufferSource.BufferSource buffers, DepthMode depth) {
        long now = Util.getMillis();
        PoseStack pose = new PoseStack();
        pose.mulPose(view);

        RenderType fillType = depth == DepthMode.XRAY ? Types.FILL_XRAY : Types.FILL;
        VertexConsumer fill = buffers.getBuffer(fillType);
        for (Target target : targets) {
            HeatColor heat = target.heat();
            fillBox(fill, pose.last().pose(), box(target.entry()).inflate(GROW).move(camera.reverse()),
                    heat.argb(FILL_ALPHA * target.alphaFactor() * heat.pulse(now)));
        }
        buffers.endBatch(fillType);

        RenderType edgeType = depth == DepthMode.XRAY ? Types.EDGES_XRAY : Types.EDGES;
        VertexConsumer edges = buffers.getBuffer(edgeType);
        for (Target target : targets) {
            HeatColor heat = target.heat();
            int rgb = heat.rgb();
            LevelRenderer.renderLineBox(pose, edges, box(target.entry()).inflate(GROW).move(camera.reverse()),
                    (rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F,
                    (float) (EDGE_ALPHA * target.alphaFactor() * heat.pulse(now)));
        }
        buffers.endBatch(edgeType);
    }

    private static void drawLabels(List<Target> targets, RenderLevelStageEvent event, Vec3 camera,
            MultiBufferSource.BufferSource buffers, DepthMode depth) {
        Font font = Minecraft.getInstance().font;
        Quaternionf rotation = event.getCamera().rotation();
        Vector3f look = event.getCamera().getLookVector();
        for (Target target : targets) {
            HeatmapPayload.Entry entry = target.entry();
            Vector3f anchor = new Vector3f((float) (entry.x() + 0.5 - camera.x),
                    (float) (entry.y() + 0.5 + (target.entity() ? ENTITY_LABEL_LIFT : 0.0) - camera.y),
                    (float) (entry.z() + 0.5 - camera.z));
            float pull = pullInFront(anchor, look);
            if (pull <= 0.0F) {
                continue;
            }
            String text = label(entry);
            Matrix4f matrix = new Matrix4f(event.getModelViewMatrix()).translate(anchor.mul(pull)).rotate(rotation)
                    .scale(LABEL_SCALE * pull, -LABEL_SCALE * pull, LABEL_SCALE * pull);
            font.drawInBatch(text, -font.width(text) / 2.0F, -font.lineHeight / 2.0F, TEXT_COLOR, true, matrix,
                    buffers, depth.text(), NO_BACKGROUND, LightTexture.FULL_BRIGHT);
        }
        VertexSorting sorting = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(RenderSystem.getProjectionMatrix(), DRAW_ORDER);
        buffers.endBatch();
        RenderSystem.setProjectionMatrix(RenderSystem.getProjectionMatrix(), sorting);
    }

    static String label(HeatmapPayload.Entry entry) {
        return HeatColor.time(entry.microsPerTick());
    }

    /** Factor that pulls a label towards the camera until it clears its block, or 0 when it would end up behind it. */
    static float pullInFront(Vector3f anchor, Vector3f look) {
        float reach = (float) (0.5 + GROW) * (Math.abs(look.x()) + Math.abs(look.y()) + Math.abs(look.z())) + LABEL_GAP;
        float distance = anchor.dot(look);
        return distance - reach <= NEAR_PLANE ? 0.0F : (distance - reach) / distance;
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

    /** Only spectators see the heatmap through walls. */
    enum DepthMode {
        OCCLUDED(Font.DisplayMode.NORMAL),
        XRAY(Font.DisplayMode.SEE_THROUGH);

        private final Font.DisplayMode text;

        DepthMode(Font.DisplayMode text) {
            this.text = text;
        }

        static DepthMode of(boolean spectator) {
            return spectator ? XRAY : OCCLUDED;
        }

        Font.DisplayMode text() {
            return text;
        }
    }

    private record Target(HeatmapPayload.Entry entry, boolean entity) {
        HeatColor heat() {
            return HeatColor.of(entry.microsPerTick());
        }

        double alphaFactor() {
            return entity ? ENTITY_ALPHA_FACTOR : 1.0;
        }
    }

    // Nested so mod loading does not initialize RenderType before the client is ready.
    private static final class Types {
        private static final int BUFFER_SIZE = 1536;

        static final RenderType FILL = fill("betterlagwatch_heat_fill", RenderStateShard.LEQUAL_DEPTH_TEST);
        static final RenderType FILL_XRAY = fill("betterlagwatch_heat_fill_xray", RenderStateShard.NO_DEPTH_TEST);
        static final RenderType EDGES = edges("betterlagwatch_heat_edges", RenderStateShard.LEQUAL_DEPTH_TEST);
        static final RenderType EDGES_XRAY = edges("betterlagwatch_heat_edges_xray", RenderStateShard.NO_DEPTH_TEST);

        // The polygon offset keeps distant faces from z-fighting, where GROW is below the depth buffer's precision.
        private static RenderType fill(String name, RenderStateShard.DepthTestStateShard depthTest) {
            return RenderType.create(name, DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, BUFFER_SIZE,
                    RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setDepthTestState(depthTest)
                            .setLayeringState(RenderStateShard.POLYGON_OFFSET_LAYERING)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setCullState(RenderStateShard.NO_CULL)
                            .createCompositeState(false));
        }

        private static RenderType edges(String name, RenderStateShard.DepthTestStateShard depthTest) {
            return RenderType.create(name, DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES,
                    BUFFER_SIZE, RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                            .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.empty()))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setDepthTestState(depthTest)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setCullState(RenderStateShard.NO_CULL)
                            .createCompositeState(false));
        }
    }
}
