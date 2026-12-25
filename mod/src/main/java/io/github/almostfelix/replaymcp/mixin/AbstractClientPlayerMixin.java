package io.github.almostfelix.replaymcp.mixin;

import io.github.almostfelix.replaymcp.adapter.SkinAdapter;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lets players in a replay wear another skin. */
@Mixin(AbstractClientPlayer.class)
abstract class AbstractClientPlayerMixin {
    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void replaymcp$wearChosenSkin(CallbackInfoReturnable<PlayerSkin> info) {
        PlayerSkin recorded = info.getReturnValue();
        PlayerSkin worn = SkinAdapter.worn((AbstractClientPlayer) (Object) this, recorded);
        if (worn != recorded) {
            info.setReturnValue(worn);
        }
    }
}
