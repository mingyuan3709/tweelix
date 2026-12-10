package ink.mingyuan.tweelix.mixin.accessor;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.commands.SuggestionBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CommandSuggestions.class)
public interface CommandSuggestionsAccessor {

    @Accessor("font")
    Font getFont();

    @Accessor("suggestionLineLimit")
    int getSuggestionLineLimit();

    @Accessor("input") // 对应原版的 EditBox input 字段
    EditBox getInput();

    // 26.4：currentParse 字段类型由 ParseResults<SharedSuggestionProvider> 改为 SuggestionBox.Result
    @Accessor("currentParse")
    SuggestionBox.Result getCurrentParseResult();
}
