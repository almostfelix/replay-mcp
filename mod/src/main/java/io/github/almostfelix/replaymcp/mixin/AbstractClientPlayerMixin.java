package io.github.almostfelix.replaymcp.mixin;

import io.github.almostfelix.replaymcp.adapter.FaceAdapter;
import io.github.almostfelix.replaymcp.adapter.SkinAdapter;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets players in a replay wear another skin and make faces. */
@Mixin(AbstractClientPlayer.class)
abstract class AbstractClientPlayerMixin {
    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void replaymcp$changeSkin(CallbackInfoReturnable<PlayerSkin> info) {
        AbstractClientPlayer player = (AbstractClientPlayer) (Object) this;
        String name = player.getGameProfile().name();
        PlayerSkin recorded = info.getReturnValue();
        PlayerSkin worn = FaceAdapter.animated(player, name, SkinAdapter.worn(name, recorded));
        if (worn != recorded) {
            info.setReturnValue(worn);
        }
    }
}
