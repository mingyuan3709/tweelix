package ink.mingyuan.tweelix.mixin.gui;

import ink.mingyuan.tweelix.util.ISignScreenBridge;
import ink.mingyuan.tweelix.util.SignPasteBridge;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.List;

@Mixin(AbstractSignEditScreen.class)
public abstract class AbstractSignEditScreenMixin implements ISignScreenBridge {

    @Shadow @Final protected SignBlockEntity sign;
    @Shadow @Final private String[] messages;
    @Shadow @Final private SignTextSlot slot;
    @Shadow @Final private SignText.Mutable text;

    // 26.4：单行 TextFieldHelper signField / line 字段已移除，改为 signLines(SignLineEditBox[]) 数组。
    // SignLineEditBox 为包级私有类，通过反射访问该数组。
    @Unique
    private static Field tweelix$signLinesField() {
        try {
            Field f = AbstractSignEditScreen.class.getDeclaredField("signLines");
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new RuntimeException("tweelix: signLines field not found in 26.4", e);
        }
    }

    @Unique
    private Object tweelix$getSignLines() {
        try {
            return tweelix$signLinesField().get(this);
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    // 暂存屏幕用于粘贴（保持原有逻辑）
    @Inject(method = "keyPressed", at = @At("HEAD"))
    private void onKeyPressedHead(KeyEvent keyEvent, CallbackInfoReturnable<Boolean> cir) {
        SignPasteBridge.setScreen((AbstractSignEditScreen) (Object) this);
    }

    @Inject(method = "keyPressed", at = @At("TAIL"))
    private void onKeyPressedTail(KeyEvent arg, CallbackInfoReturnable<Boolean> cir) {
        SignPasteBridge.clear();
    }

    @Override
    public int tweelix$getCurrentLine() {
        Object signLines = this.tweelix$getSignLines();
        if (signLines == null) return 0;
        int len = Array.getLength(signLines);
        for (int i = 0; i < len; i++) {
            Object line = Array.get(signLines, i);
            if (line instanceof AbstractWidget widget && widget.isFocused()) {
                return i;
            }
        }
        return 0;
    }

    @Override
    public String[] tweelix$getMessages() {
        return this.messages;
    }

    @Override
    public boolean tweelix$isBackSide() {
        return this.slot == SignTextSlot.BACK;
    }

    @Override
    public int tweelix$getMaxLineWidth() {
        return this.sign.getMaxTextLineWidth();
    }

    @Override
    public void tweelix$bulkUpdateLines(List<String> lines, int targetCursorLine) {
        for (int i = 0; i < 4; i++) {
            String lineContent = (i < lines.size()) ? lines.get(i) : "";
            this.messages[i] = lineContent;
            this.text.setLine(i, Component.literal(lineContent));
        }
        this.sign.setText(this.text.asImmutable(), this.slot);

        // 2. 设置焦点行与光标到行尾（26.4：通过 signLines 数组）
        int target = Math.min(Math.max(targetCursorLine, 0), 3);
        Object signLines = this.tweelix$getSignLines();
        if (signLines != null && target < Array.getLength(signLines)) {
            Object lineWidget = Array.get(signLines, target);
            if (lineWidget instanceof EditBox editBox) {
                editBox.setValue(this.messages[target]);
                editBox.setFocused(true);
                editBox.setCursorPosition(this.messages[target].length());
                editBox.setHighlightPos(this.messages[target].length());
            }
        }
    }
}
