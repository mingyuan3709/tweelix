package ink.mingyuan.tweelix.mixin.accessor;

import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 26.4：highlightPos 是 EditBox 的 private 字段，无法从 SignLineEditBox 子类 mixin 直接 @Shadow，
 * 因此通过针对 EditBox 的 accessor 暴露。
 */
@Mixin(EditBox.class)
public interface EditBoxAccessor {
    @Accessor("highlightPos")
    int tweelix$getHighlightPos();
}
