package ink.mingyuan.tweelix.mixin.render;

import ink.mingyuan.tweelix.config.category.Tweaks;
import ink.mingyuan.tweelix.feature.FreeCam;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minecraft 26.4 新增了 "视线遮挡方块" 屏幕遮罩机制：
 * {@code LevelExtractor.extractPlayerState} 会调用 {@code getViewBlockingState(player, cullFrustum)}，
 * 若相机近裁剪面内存在 isViewBlocking 的方块，就写入 {@code PlayerRenderState.blockOverlay}，
 * 之后由 {@code ScreenEffectRenderer} 把该方块的纹理糊满整个屏幕。
 * <p>
 * 观察者模式之所以在方块内仍能看见外面，是因为 {@code getViewBlockingState} 开头有
 * {@code if (player.noPhysics) return null;} —— 观察者 noPhysics 为 true，直接跳过检测。
 * <p>
 * tweelix 的 freecam 不切换相机实体，仅是劫持相机位置，本地玩家的 noPhysics 仍为 false，
 * 于是相机进入实心方块后会被判定为 "头在方块里" 并糊上一层方块纹理，导致看不见外面。
 * <p>
 * 修复：在源头让 freecam 激活时直接返回 null，跳过遮罩检测。只影响屏幕遮罩层，
 * 不改玩家实体、不改碰撞逻辑、不碰全局状态——完全在 tweelix 的相机劫持架构内。
 */
@Mixin(LevelExtractor.class)
public class LevelExtractorMixin {

    @Inject(method = "getViewBlockingState", at = @At("HEAD"), cancellable = true)
    private static void tweelix$disableViewBlockingOverlayInFreeCam(LocalPlayer player, Frustum frustum,
                                                                     CallbackInfoReturnable<BlockState> cir) {
        if (Tweaks.FREE_CAM.getBooleanValue() && FreeCam.getInstance().isActive()) {
            cir.setReturnValue(null);
        }
    }
}
