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

import java.util.List;

/** Draws the eyebrows of an animated face as blocks on the head. */
public final class BrowLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    /** Model units per block; the head is 8 of them wide and its front is at z = -4. */
    private static final float UNIT = 16;
    private static final float FRONT = -4;
    /** The hat layer floats this far in front of the face. */
    private static final float HAT = 0.5f;
    /** The middle of the first skin pixel, which the painter gives the colour of the brows. */
    private static final float COLOUR = 0.5f / 64;

    public BrowLayer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer) {
        super(renderer);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        List<FacePainter.Block> brows = FaceAdapter.brows(state.skin);
        if (brows.isEmpty() || state.isInvisible) {
            return;
        }
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0);
        poseStack.pushPose();
        getParentModel().root().translateAndRotate(poseStack);
        getParentModel().head.translateAndRotate(poseStack);
        collector.submitCustomGeometry(poseStack, RenderTypes.entitySolid(state.skin.body().texturePath()), (pose, buffer) -> {
            for (FacePainter.Block brow : brows) {
                box(pose, buffer, brow, light, overlay);
            }
        });
        poseStack.popPose();
    }

    private static void box(PoseStack.Pose pose, VertexConsumer buffer, FacePainter.Block brow, int light, int overlay) {
        float x0 = (float) (brow.x() - 4) / UNIT;
        float x1 = (float) (brow.x() + brow.width() - 4) / UNIT;
        float y0 = (float) (brow.y() - 8) / UNIT;
        float y1 = (float) (brow.y() + brow.height() - 8) / UNIT;
        float z0 = (FRONT - (brow.overHat() ? HAT : 0) - (float) brow.depth()) / UNIT;
        float z1 = FRONT / UNIT;
        Quad quad = (nx, ny, nz, corners) -> {
            for (int i = 0; i < 12; i += 3) {
                buffer.addVertex(pose, corners[i], corners[i + 1], corners[i + 2]).setColor(-1).setUv(COLOUR, COLOUR)
                        .setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
            }
        };
        // Corners in the order of the game's own cubes, so that culled render types show the outside.
        quad.draw(0, 0, -1, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0);
        quad.draw(0, -1, 0, x1, y0, z1, x0, y0, z1, x0, y0, z0, x1, y0, z0);
        quad.draw(0, 1, 0, x1, y1, z0, x0, y1, z0, x0, y1, z1, x1, y1, z1);
        quad.draw(-1, 0, 0, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        quad.draw(1, 0, 0, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1);
    }

    @FunctionalInterface
    private interface Quad {
        void draw(float nx, float ny, float nz, float... corners);
    }
}
