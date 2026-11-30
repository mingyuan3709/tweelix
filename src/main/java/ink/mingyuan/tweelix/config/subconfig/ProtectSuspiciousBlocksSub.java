package ink.mingyuan.tweelix.config.subconfig;

import com.google.common.collect.ImmutableList;
import fi.dy.masa.malilib.config.IConfigBase;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import fi.dy.masa.malilib.config.options.ConfigStringList;
import ink.mingyuan.tweelix.Reference;
import ink.mingyuan.tweelix.feature.MiningTweaks;

import java.util.List;

public class ProtectSuspiciousBlocksSub {

    private static final String TRANSLATION_KEY = Reference.MOD_ID + ".sub_config.protect_suspicious_blocks";

    private static final ImmutableList<String> DEFAULT_JUNK_ITEMS = ImmutableList.of(
            // 常见杂物
            "minecraft:flower_pot",
            "minecraft:suspicious_stew",
            "minecraft:coal",
            "minecraft:lead",
            "minecraft:wooden_hoe",
            "minecraft:brick",
            "minecraft:clay",
            "minecraft:dead_bush",
            "minecraft:wheat_seeds",
            "minecraft:beetroot_seeds",
            "minecraft:tnt",
            "minecraft:gunpowder",
            "minecraft:wheat",
            "minecraft:stick",
            "minecraft:iron_axe",
            "minecraft:gold_nugget",
            "minecraft:string",
            // 整类杂物
            "#minecraft:dyes",
            "#minecraft:candles",
            "#minecraft:hanging_signs",
            // 染色玻璃板
            "minecraft:white_stained_glass_pane",
            "minecraft:orange_stained_glass_pane",
            "minecraft:magenta_stained_glass_pane",
            "minecraft:light_blue_stained_glass_pane",
            "minecraft:yellow_stained_glass_pane",
            "minecraft:lime_stained_glass_pane",
            "minecraft:pink_stained_glass_pane",
            "minecraft:gray_stained_glass_pane",
            "minecraft:light_gray_stained_glass_pane",
            "minecraft:cyan_stained_glass_pane",
            "minecraft:purple_stained_glass_pane",
            "minecraft:blue_stained_glass_pane",
            "minecraft:brown_stained_glass_pane",
            "minecraft:green_stained_glass_pane",
            "minecraft:red_stained_glass_pane",
            "minecraft:black_stained_glass_pane"
    );

    public static final ConfigBoolean ALLOW_BREAK_JUNK_SUSPICIOUS_BLOCKS = new ConfigBoolean(
            "allowBreakJunkSuspiciousBlocks", false,
            "Left-clicking suspicious sand/gravel with a brush in the offhand brushes it once to reveal its archaeology drop.\nBreaking is allowed when the drop is in the junk list."
    ).apply(TRANSLATION_KEY);

    public static final ConfigStringList JUNK_SUSPICIOUS_BLOCK_ITEMS = new ConfigStringList(
            "junkSuspiciousBlockItems", DEFAULT_JUNK_ITEMS,
            "Archaeology drops treated as junk, one item ID per line.\nSupports item IDs (e.g. minecraft:pottery_sherd) or #tags.\nNo effect when the list is empty."
    ) {
        @Override
        public void onValueChanged() {
            super.onValueChanged();
            MiningTweaks.refreshSuspiciousJunkItems(getStrings());
        }
    }.apply(TRANSLATION_KEY);

    public static final ConfigBoolean SHOW_PROBED_DROP = new ConfigBoolean(
            "showProbedDrop", true,
            "Shows the archaeology drop when right-clicking suspicious sand/gravel with a brush."
    ).apply(TRANSLATION_KEY);

    public static final List<IConfigBase> OPTIONS = ImmutableList.of(
            ALLOW_BREAK_JUNK_SUSPICIOUS_BLOCKS,
            JUNK_SUSPICIOUS_BLOCK_ITEMS,
            SHOW_PROBED_DROP
    );
}
