package ink.mingyuan.tweelix.mixin.render;

import ink.mingyuan.tweelix.config.category.Tweaks;
import ink.mingyuan.tweelix.config.subconfig.FreeCameraSub;
import ink.mingyuan.tweelix.feature.FreeCam;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow private boolean initialized;
    @Shadow private boolean detached;
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow protected abstract void setPosition(Vec3 pos);
    @Shadow private @Nullable Level level;
    @Final
    @Shadow private BlockPos.MutableBlockPos blockPosition;

    @Inject(method = "alignWithEntity", at = @At("HEAD"), cancellable = true)
    private void onAlignWithEntity(float partialTick, CallbackInfo ci) {
        if (!Tweaks.FREE_CAM.getBooleanValue()) return;

        FreeCam handler = FreeCam.getInstance();
        if (!handler.isActive()) return;

        // 标记相机已初始化
        this.initialized = true;
        // 设置脱离状态
        this.detached = !FreeCameraSub.HIDE_PLAYER.getBooleanValue();

        // 计算插值位置和旋转（保持与原逻辑一致）
        Vec3 interpolatedPos = handler.getInterpolatedPos(partialTick);
        float interpolatedYaw = Mth.rotLerp(partialTick, handler.getPrevYaw(), handler.getYaw());
        float interpolatedPitch = Mth.lerp(partialTick, handler.getPrevPitch(), handler.getPitch());

        // 应用自由摄像机数据
        this.setRotation(interpolatedYaw, interpolatedPitch);
        this.setPosition(interpolatedPos);

        // 取消原方法执行，完全替换
        ci.cancel();
    }


    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void disableSmartCullIfNeeded(CameraRenderState cameraState, DeltaTracker deltaTracker, CallbackInfo ci) {
        // tweelix 的 freecam 不切换相机实体，本地玩家的 isSpectator() 恒为 false，
        // 因此 Camera.extractRenderState 里原生的 "isSpectator() && isSolidRender()" 分支永远不会触发。
        // 这里在渲染状态提交给 SectionOcclusionGraph 之前，直接关掉本帧的区块遮挡剔除：
        // 只改这一帧的 cameraState（引用传递，SectionOcclusionGraph 读的正是它），
        // 不碰全局 Minecraft.smartCull，也不伪装玩家实体——保持 tweelix 的相机劫持架构。
        // 只要 freecam 真正处于激活状态就关闭，避免 flood-fill 剔除在相机快速进入方块时的滞后导致看不见。
        if (Tweaks.FREE_CAM.getBooleanValue() && FreeCam.getInstance().isActive()) {
            cameraState.smartCull = false;
        }
    }

    @Inject(method = "calculateFogType", at = @At("HEAD"), cancellable = true)
    private void disableFluidFog(CallbackInfoReturnable<FogType> cir)
    {
        if (Tweaks.FREE_CAM.getBooleanValue())
        {
            cir.setReturnValue(FogType.NONE);
        }
    }

}