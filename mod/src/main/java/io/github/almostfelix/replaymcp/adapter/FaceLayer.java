package io.github.almostfelix.replaymcp.adapter;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.almostfelix.replaymcp.model.FacePainter;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;

/**
 * Draws what is not flat in an animated face: eyebrows, nose and glasses in front of the head, and the
 * inside of the mouth behind the hole that {@link FacePainter} leaves in the skin.
 */
public final class FaceLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    /** Model units per block; the head is 8 of them wide and its front is at z = -4. */
    private static final float UNIT = 16;
    private static final float FRONT = -4;
    /** The middle of the first skin pixel, which the painter keeps white. */
    private static final float WHITE = 0.5f / 64;

    public FaceLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer) {
        super(renderer);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        FaceAdapter.Solids solids = FaceAdapter.solids(state.skin);
        if (solids == null || state.isInvisible) {
            return;
        }
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0);
        poseStack.pushPose();
        getParentModel().root().translateAndRotate(poseStack);
        getParentModel().head.translateAndRotate(poseStack);
        collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(state.skin.body().texturePath()), (pose, buffer) -> {
            Shape shape = new Shape(pose, buffer, light, overlay);
            solids.blocks().forEach(shape::block);
            solids.hollows().forEach(shape::hollow);
        });
        poseStack.popPose();
    }

    /** Corners go in the order of the game's own cubes, so that culled render types show the right side. */
    private record Shape(PoseStack.Pose pose, VertexConsumer buffer, int light, int overlay) {
        void block(FacePainter.Block b) {
            double turn = Math.toRadians(b.angle());
            float cos = (float) Math.cos(turn);
            float sin = (float) Math.sin(turn);
            float w = (float) b.width() / 2;
            float h = (float) b.height() / 2;
            float x = (float) b.x() - 4;
            float y = (float) b.y() - 8;
            // From the top left, clockwise as seen from the front.
            float[] xs = {x - w * cos + h * sin, x + w * cos + h * sin, x + w * cos - h * sin, x - w * cos - h * sin};
            float[] ys = {y - w * sin - h * cos, y + w * sin - h * cos, y + w * sin + h * cos, y - w * sin + h * cos};
            float front = FRONT - (float) b.front();
            float back = FRONT - (float) b.back();
            int c = b.colour();
            quad(c, 0, 0, -1, xs[1], ys[1], front, xs[0], ys[0], front, xs[3], ys[3], front, xs[2], ys[2], front);
            float[][] normals = {{sin, -cos}, {cos, sin}, {-sin, cos}, {-cos, -sin}};
            for (int i = 0; i < 4; i++) {
                int next = (i + 1) % 4;
                quad(c, normals[i][0], normals[i][1], 0, xs[next], ys[next], back, xs[i], ys[i], back,
                        xs[i], ys[i], front, xs[next], ys[next], front);
            }
        }

        void hollow(FacePainter.Hollow h) {
            float x0 = (float) h.x() - 4;
            float x1 = x0 + (float) h.width();
            float y0 = (float) h.y() - 8;
            float y1 = y0 + (float) h.height();
            // Just behind the face, or the edges would fight with it.
            float front = FRONT + 0.01f;
            float end = FRONT + (float) h.depth();
            quad(h.end(), 0, 0, -1, x1, y0, end, x0, y0, end, x0, y1, end, x1, y1, end);
            quad(h.walls(), 0, 1, 0, x1, y0, front, x0, y0, front, x0, y0, end, x1, y0, end);
            quad(h.walls(), 0, -1, 0, x1, y1, end, x0, y1, end, x0, y1, front, x1, y1, front);
            quad(h.walls(), 1, 0, 0, x0, y0, end, x0, y0, front, x0, y1, front, x0, y1, end);
            quad(h.walls(), -1, 0, 0, x1, y0, front, x1, y0, end, x1, y1, end, x1, y1, front);
        }

        private void quad(int colour, float nx, float ny, float nz, float... corners) {
            for (int i = 0; i < 12; i += 3) {
                buffer.addVertex(pose, corners[i] / UNIT, corners[i + 1] / UNIT, corners[i + 2] / UNIT).setColor(colour)
                        .setUv(WHITE, WHITE).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
            }
        }
    }
}
