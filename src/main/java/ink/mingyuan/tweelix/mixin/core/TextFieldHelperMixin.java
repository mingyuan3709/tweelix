package ink.mingyuan.tweelix.mixin.core;

import ink.mingyuan.tweelix.config.category.Generic;
import ink.mingyuan.tweelix.mixin.accessor.EditBoxAccessor;
import ink.mingyuan.tweelix.util.ISignScreenBridge;
import ink.mingyuan.tweelix.util.SignPasteBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 26.4：原 TextFieldHelper.paste 的注入点已改为 SignLineEditBox.insertText。
 * 每行是一个 EditBox，通过 SignPasteBridge 记录的屏幕与 bridge 完成跨行粘贴/自动换行。
 */
@Mixin(targets = "net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen$SignLineEditBox", remap = false)
public class TextFieldHelperMixin {

    @Inject(method = "insertText", at = @At("HEAD"), cancellable = true)
    private void onInsertTextHead(String text, CallbackInfo ci) {
        AbstractSignEditScreen screen = SignPasteBridge.getScreen();
        if (screen == null || text == null || text.isEmpty()) return;

        ISignScreenBridge bridge = (ISignScreenBridge) screen;
        boolean isBack = bridge.tweelix$isBackSide();
        EditBox self = (EditBox) (Object) this;

        // 背面：无限制粘贴——把这行内容压成单行塞入当前行
        if (isBack && Generic.SIGN_BACK_PASTE_UNLIMITED.getBooleanValue()) {
            String singleLine = text.replaceAll("\\r?\\n", " ");
            int currentLine = bridge.tweelix$getCurrentLine();
            String[] original = bridge.tweelix$getMessages();
            List<String> newLines = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                newLines.add(i < original.length ? original[i] : "");
            }
            newLines.set(currentLine, singleLine);
            bridge.tweelix$bulkUpdateLines(newLines, currentLine);
            ci.cancel();
            return;
        }

        // 正面：仅在开启自动换行时接管
        if (!isBack && !Generic.SIGN_AUTO_WRAP.getBooleanValue()) return;

        int maxWidth = bridge.tweelix$getMaxLineWidth();
        String currentLineText = self.getValue();
        if (currentLineText == null) currentLineText = "";

        int highlightPos = ((EditBoxAccessor) self).tweelix$getHighlightPos();
        int startPos = Math.min(self.getCursorPosition(), highlightPos);
        int endPos = Math.max(self.getCursorPosition(), highlightPos);
        startPos = Math.max(0, Math.min(startPos, currentLineText.length()));
        endPos = Math.max(0, Math.min(endPos, currentLineText.length()));

        String prefixText = currentLineText.substring(0, startPos);
        String suffixText = currentLineText.substring(endPos);
        String fullCombinedText = prefixText + text + suffixText;

        int currentLineIdx = bridge.tweelix$getCurrentLine();
        List<String> processedLines = new ArrayList<>();
        int finalCursorLine = tweelix$smartSplitTextRowAware(
                bridge, fullCombinedText, currentLineIdx, maxWidth, processedLines
        );

        bridge.tweelix$bulkUpdateLines(processedLines, finalCursorLine);
        ci.cancel();
    }

    @Unique
    private static int tweelix$smartSplitTextRowAware(ISignScreenBridge bridge, String combinedText,
                                                      int targetLine, int maxPixelWidth, List<String> outLines) {
        net.minecraft.client.gui.Font fontRenderer = Minecraft.getInstance().font;
        String[] originalMessages = bridge.tweelix$getMessages();

        for (int i = 0; i < targetLine; i++) {
            if (originalMessages != null && i < originalMessages.length) {
                outLines.add(originalMessages[i]);
            } else {
                outLines.add("");
            }
        }

        int pasteStartRow = outLines.size();

        String[] rawLines = combinedText.split("\\r?\\n", -1);
        for (String rawLine : rawLines) {
            if (fontRenderer.width(rawLine) <= maxPixelWidth) {
                outLines.add(rawLine);
            } else {
                StringBuilder lineBuilder = new StringBuilder();
                int currentWidth = 0;
                for (int i = 0; i < rawLine.length(); i++) {
                    char c = rawLine.charAt(i);
                    int charWidth = fontRenderer.width(String.valueOf(c));

                    if (currentWidth + charWidth > maxPixelWidth) {
                        outLines.add(lineBuilder.toString());
                        lineBuilder.setLength(0);
                        currentWidth = 0;
                    }
                    lineBuilder.append(c);
                    currentWidth += charWidth;
                }
                if (!lineBuilder.isEmpty()) {
                    outLines.add(lineBuilder.toString());
                }
            }
            if (outLines.size() >= 4) break;
        }

        int addedRowsCount = outLines.size() - pasteStartRow;
        int calculatedCursorLine = targetLine + Math.max(0, addedRowsCount - 1);
        calculatedCursorLine = Math.min(calculatedCursorLine, 3);

        if (originalMessages != null) {
            while (outLines.size() < 4 && outLines.size() < originalMessages.length) {
                outLines.add(originalMessages[outLines.size()]);
            }
        }

        while (outLines.size() > 4) {
            outLines.removeLast();
        }

        return calculatedCursorLine;
    }
}
