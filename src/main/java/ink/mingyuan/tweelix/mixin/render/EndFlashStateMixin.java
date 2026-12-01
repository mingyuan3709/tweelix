package ink.mingyuan.tweelix.mixin.render;

import ink.mingyuan.tweelix.config.category.Display;
import net.minecraft.client.renderer.EndFlashState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndFlashState.class)
public class EndFlashStateMixin {

    @Inject(method = "getIntensity", at = @At("HEAD"), cancellable = true)
    private void tweelix$disableEndFlash(float partialTick, CallbackInfoReturnable<Float> cir) {
        if (Display.DISABLE_END_FLASH.getBooleanValue()) {
            cir.setReturnValue(0.0F);
        }
    }

    @Inject(method = "flashStartedThisTick", at = @At("HEAD"), cancellable = true)
    private void tweelix$disableEndFlashSound(CallbackInfoReturnable<Boolean> cir) {
        if (Display.DISABLE_END_FLASH.getBooleanValue()) {
            cir.setReturnValue(false);
        }
    }
}
