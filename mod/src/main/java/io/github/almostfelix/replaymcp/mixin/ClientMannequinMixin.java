package io.github.almostfelix.replaymcp.mixin;

import io.github.almostfelix.replaymcp.adapter.FaceAdapter;
import io.github.almostfelix.replaymcp.adapter.SkinAdapter;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Mannequins that stand in for a player look like them, face included. */
@Mixin(ClientMannequin.class)
abstract class ClientMannequinMixin {
    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void replaymcp$changeSkin(CallbackInfoReturnable<PlayerSkin> info) {
        ClientMannequin mannequin = (ClientMannequin) (Object) this;
        Component custom = mannequin.getCustomName();
        String name = mannequin.getProfile().name().orElse(custom == null ? null : custom.getString());
        if (name == null) {
            return;
        }
        PlayerSkin recorded = info.getReturnValue();
        PlayerSkin worn = FaceAdapter.animated(mannequin, name, SkinAdapter.worn(name, recorded));
        if (worn != recorded) {
            info.setReturnValue(worn);
        }
    }
}
