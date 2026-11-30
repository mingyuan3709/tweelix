package ink.mingyuan.tweelix.feature;

import fi.dy.masa.malilib.config.options.ConfigBooleanHotkeyed;
import ink.mingyuan.tweelix.config.category.Tweaks;
import ink.mingyuan.tweelix.config.subconfig.AntiOverMiningSub;
import ink.mingyuan.tweelix.config.subconfig.BlacklistDiggerSub;
import ink.mingyuan.tweelix.config.subconfig.ProtectSuspiciousBlocksSub;
import ink.mingyuan.tweelix.event.ClientAttackEvents;
import ink.mingyuan.tweelix.event.ClientTickEvents;
import ink.mingyuan.tweelix.event.ClientUseEvents;
import ink.mingyuan.tweelix.util.NotifyUtil;
import ink.mingyuan.tweelix.util.TimeManager;
import fi.dy.masa.malilib.config.IConfigBase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public class MiningTweaks {
    private static boolean registered = false;
    private static final MiningTweaks INSTANCE = new MiningTweaks();
    private static final List<Block> PERIMETER_OUTLINE_BLOCKS = new ArrayList<>();
    // 缓存谓词列表
    private static List<Predicate<BlockState>> BLACKLIST_BLOCKS = List.of();
    private static List<Predicate<BlockState>> FORTUNE_BLOCKS = List.of();
    private static List<Predicate<BlockState>> SILK_TOUCH_BLOCKS = List.of();
    private static List<Predicate<ItemStack>> JUNK_ITEM_PREDICATES = List.of();

    // 主动探测：副手刷子刷一次，让服务端揭示可疑方块的掉落物
    private static final int PROBE_DURATION_TICKS = 10;
    private static BlockPos probingPos;
    private static int probingTicks;
    private static BlockPos probedPos;

    // 刷子右键探测到掉落物时提示战利品
    private static BlockPos lootHintPos;
    private static int lootHintTicks;

    private static final String MINING_COOLDOWN_KEY = "mining_cooldown";
    private static final String ANTI_OVER_MINING_KEY = "tweelix.mining_tweaks.anti_over_mining.message";

    public static MiningTweaks getInstance() {
        return INSTANCE;
    }

    private MiningTweaks() {
    }


    public void init() {
        if (registered) return;
        registered = true;
        // 默认垃圾列表不会触发 onValueChanged，这里补一次初始化
        refreshSuspiciousJunkItems(ProtectSuspiciousBlocksSub.JUNK_SUSPICIOUS_BLOCK_ITEMS.getStrings());
        registerEventHandlers();
    }

    private void registerEventHandlers() {
        ClientAttackEvents.BREAK.register((player, pos) -> {
            if (player.isCreative() || !Tweaks.ANTI_OVER_MINING.getBooleanValue()) return;

            boolean onlyWhenSneaking = AntiOverMiningSub.ONLY_WHEN_SNEAKING.getBooleanValue();
            if (onlyWhenSneaking && !player.isShiftKeyDown()) return;

            TimeManager.setTickCooldown(MINING_COOLDOWN_KEY, AntiOverMiningSub.COOLDOWN_TICKS.getIntegerValue());
        });

        ClientAttackEvents.BLOCK.register((player, pos, direction) -> {
            if (player.isCreative()) return InteractionResult.PASS;

            if (checkCooldownBlocked(player)) {
                return InteractionResult.FAIL;
            }

            InteractionResult probeResult = handleSuspiciousProbe(player, pos, direction);
            if (probeResult != null) {
                return probeResult;
            }

            for (TweakRule rule : TweakRule.values()) {
                if (rule.shouldBlock(player, pos)) {
                    NotifyUtil.sendFeatureActionbar(rule.feature, rule.promptKey);
                    return InteractionResult.FAIL;
                }
            }

            return InteractionResult.PASS;
        });

        ClientUseEvents.BLOCK.register(MiningTweaks::onUseBlock);
        ClientTickEvents.END.register(MiningTweaks::onClientTickEnd);
    }

    private enum TweakRule {
        FLAT_DIGGER(
                Tweaks.FLAT_DIGGER,
                "tweelix.mining_tweaks.blocked.message",
                (player, pos) -> !player.isShiftKeyDown() && pos.getY() < player.getBlockY(),
                () -> true
        ),
        PERIMETER_WALL(
                Tweaks.PERIMETER_WALL_DIGGER,
                "tweelix.mining_tweaks.blocked.message",
                (player, pos) -> !player.isShiftKeyDown() && isPositionDisallowedByPerimeterOutlineList(pos),
                () -> true
        ),
        SUSPICIOUS_BLOCK(
                Tweaks.PROTECT_SUSPICIOUS_BLOCKS,
                "tweelix.mining_tweaks.blocked.message",
                (player, pos) -> !player.isShiftKeyDown()
                        && ((isSuspiciousBlock(pos) && !isJunkSuspiciousBlock(player, pos))
                        || wouldCauseSuspiciousBlockFall(pos)),
                () -> true
        ),

        BLACKLIST(
                Tweaks.BLACKLIST_DIGGER,
                "tweelix.mining_tweaks.blocked.message",
                (player, pos) -> {
                    ClientLevel level = Minecraft.getInstance().level;
                    if (level == null) return false;
                    BlockState state = level.getBlockState(pos);
                    return BLACKLIST_BLOCKS.stream().anyMatch(p -> p.test(state));
                },
                () -> false
        ),
        REQUIRE_SILK_TOUCH(
                Tweaks.BLACKLIST_DIGGER,
                "tweelix.mining_tweaks.require_silk_touch.message",
                (player, pos) -> {
                    ClientLevel level = Minecraft.getInstance().level;
                    if (level == null) return false;
                    BlockState state = level.getBlockState(pos);

                    boolean inSilk = SILK_TOUCH_BLOCKS.stream().anyMatch(p -> p.test(state));

                    if (!inSilk) return false;

                    boolean inFortune = FORTUNE_BLOCKS.stream().anyMatch(p -> p.test(state));

                    ItemStack mainHand = player.getMainHandItem();
                    ItemEnchantments enchantments = mainHand.getEnchantments();
                    boolean hasSilk = enchantments.entrySet().stream()
                            .anyMatch(entry -> entry.getKey().is(Enchantments.SILK_TOUCH));
                    if (inFortune) {
                        boolean hasFortune = enchantments.entrySet().stream().anyMatch(entry -> entry.getKey().is(Enchantments.FORTUNE));
                        return !(hasSilk || hasFortune); // 都没有则阻止
                    } else {
                        return !hasSilk;
                    }
                },
                BlacklistDiggerSub.ALLOW_SNEAK_BYPASS::getBooleanValue
        ),
        REQUIRE_FORTUNE(
                Tweaks.BLACKLIST_DIGGER, // 复用同一个总开关！
                "tweelix.mining_tweaks.require_fortune.message",
                (player, pos) -> {
                    ClientLevel level = Minecraft.getInstance().level;
                    if (level == null) return false;
                    BlockState state = level.getBlockState(pos);
                    boolean inFortune = FORTUNE_BLOCKS.stream().anyMatch(p -> p.test(state));
                    if (!inFortune) return false;

                    boolean inSilk = SILK_TOUCH_BLOCKS.stream().anyMatch(p -> p.test(state));
                    ItemStack mainHand = player.getMainHandItem();
                    ItemEnchantments enchantments = mainHand.getEnchantments();
                    boolean hasFortune = enchantments.entrySet().stream().anyMatch(entry -> entry.getKey().is(Enchantments.FORTUNE));
                    if (inSilk) {
                        boolean hasSilk = enchantments.entrySet().stream()
                                .anyMatch(entry -> entry.getKey().is(Enchantments.SILK_TOUCH));
                        return !(hasSilk || hasFortune);
                    } else {
                        return !hasFortune;
                    }
                },
                BlacklistDiggerSub.ALLOW_SNEAK_BYPASS::getBooleanValue
        );

        final IConfigBase feature;
        private final BooleanSupplier enabledSupplier;
        private final String promptKey;
        private final BiPredicate<LocalPlayer, BlockPos> condition;
        private final BooleanSupplier sneakBypassSupplier;

        TweakRule(IConfigBase feature, String promptKey,
                  BiPredicate<LocalPlayer, BlockPos> condition,
                  BooleanSupplier sneakBypassSupplier) {
            this.feature = feature;
            this.enabledSupplier = () -> ((ConfigBooleanHotkeyed) feature).getBooleanValue();
            this.promptKey = promptKey;
            this.condition = condition;
            this.sneakBypassSupplier = sneakBypassSupplier;
        }

        public boolean shouldBlock(LocalPlayer player, BlockPos pos) {
            if (!enabledSupplier.getAsBoolean()) return false;

            boolean conditionMet = condition.test(player, pos);
            if (!conditionMet) return false;

            if (player.isShiftKeyDown() && sneakBypassSupplier.getAsBoolean()) {
                return false;
            }

            return true;
        }
    }

    private boolean checkCooldownBlocked(LocalPlayer player) {
        if (!Tweaks.ANTI_OVER_MINING.getBooleanValue()) return false;

        if (!TimeManager.isTickCoolingDown(MINING_COOLDOWN_KEY)) return false;

        boolean onlyWhenSneaking = AntiOverMiningSub.ONLY_WHEN_SNEAKING.getBooleanValue();
        if (onlyWhenSneaking && !player.isShiftKeyDown()) return false;

        NotifyUtil.sendFeatureActionbar(Tweaks.ANTI_OVER_MINING, ANTI_OVER_MINING_KEY);
        return true;
    }

    private static boolean wouldCauseSuspiciousBlockFall(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null) return false;

        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos(pos.getX(), pos.getY() + 1, pos.getZ());
        int maxY = 200;

        while (mutablePos.getY() < maxY) {
            BlockState state = level.getBlockState(mutablePos);
            Block block = state.getBlock();

            if (isSuspiciousBlock(mutablePos)) {
                return true;
            }

            if (state.isAir() || !(block instanceof FallingBlock)) {
                return false;
            }

            mutablePos.move(Direction.UP);
        }
        return false;
    }

    private static boolean isSuspiciousBlock(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null) return false;
        Block block = level.getBlockState(pos).getBlock();
        return block == Blocks.SUSPICIOUS_GRAVEL || block == Blocks.SUSPICIOUS_SAND;
    }

    /**
     * 副手拿刷子时，允许破坏考古掉落物属于“垃圾”列表的可疑方块。
     */
    private static boolean isJunkSuspiciousBlock(LocalPlayer player, BlockPos pos) {
        if (!ProtectSuspiciousBlocksSub.ALLOW_BREAK_JUNK_SUSPICIOUS_BLOCKS.getBooleanValue()) return false;
        if (player.getOffhandItem().getItem() != Items.BRUSH) return false;
        if (!isSuspiciousBlock(pos)) return false;

        ItemStack drop = getSuspiciousDrop(pos);
        if (drop == null) return false;

        return JUNK_ITEM_PREDICATES.stream().anyMatch(predicate -> predicate.test(drop));
    }

    /**
     * 副手拿刷子左键可疑方块时，若掉落物尚未同步，则主动用刷子刷一次来探测。
     *
     * @return null 表示不处理，交给后续规则；FAIL 表示已开始探测或本次按住期间已探测过
     */
    @Nullable
    private static InteractionResult handleSuspiciousProbe(LocalPlayer player, BlockPos pos, Direction direction) {
        if (!Tweaks.PROTECT_SUSPICIOUS_BLOCKS.getBooleanValue()) return null;
        if (!ProtectSuspiciousBlocksSub.ALLOW_BREAK_JUNK_SUSPICIOUS_BLOCKS.getBooleanValue()) return null;
        if (JUNK_ITEM_PREDICATES.isEmpty()) return null;
        if (player.isShiftKeyDown()) return null;
        if (player.getOffhandItem().getItem() != Items.BRUSH) return null;
        if (!isSuspiciousBlock(pos)) return null;
        // 掉落物已知时走正常规则（垃圾放行，非垃圾拦截）
        if (getSuspiciousDrop(pos) != null) return null;

        // 探测进行中
        if (probingPos != null && probingPos.equals(pos)) {
            return InteractionResult.FAIL;
        }
        if (probingPos != null) {
            finishProbe(player);
        }
        // 同一次按住左键期间只探测一次，避免连续刷完整个方块
        if (pos.equals(probedPos)) {
            return InteractionResult.FAIL;
        }
        if (player.isUsingItem()) {
            return null;
        }

        startProbe(player, pos, direction);
        return InteractionResult.FAIL;
    }

    private static void startProbe(LocalPlayer player, BlockPos pos, Direction direction) {
        Minecraft client = Minecraft.getInstance();
        if (client.gameMode == null) return;

        probingPos = pos.immutable();
        probingTicks = 0;

        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), direction, pos, false);
        client.gameMode.useItemOn(player, InteractionHand.OFF_HAND, hit);
        NotifyUtil.sendFeatureActionbar(Tweaks.PROTECT_SUSPICIOUS_BLOCKS,
                "tweelix.mining_tweaks.suspicious_probing.message");
    }

    private static void finishProbe(LocalPlayer player) {
        probedPos = probingPos;
        probingPos = null;
        probingTicks = 0;

        Minecraft client = Minecraft.getInstance();
        if (client.gameMode != null) {
            client.gameMode.releaseUsingItem(player);
        }
    }

    /**
     * 是否正在主动探测可疑方块。探测期间需要阻止客户端因未按住右键而自动释放使用状态，
     * 否则服务端的刷子进度到不了第 5 tick，探测不会真正生效。
     */
    public static boolean isProbing() {
        return probingPos != null;
    }

    private static void onClientTickEnd(Minecraft client) {
        LocalPlayer player = client.player;

        // 右键刷子后等待服务端同步掉落物，再提示
        if (lootHintPos != null) {
            ItemStack drop = getSuspiciousDrop(lootHintPos);
            if (drop != null) {
                hintLoot(drop);
                lootHintPos = null;
                lootHintTicks = 0;
            } else if (++lootHintTicks > 40) {
                lootHintPos = null;
                lootHintTicks = 0;
            }
        }

        if (probingPos != null) {
            if (player == null || client.gameMode == null) {
                probingPos = null;
                probingTicks = 0;
                return;
            }
            // 掉落物一旦同步就提前结束探测，避免多刷一次
            ItemStack drop = getSuspiciousDrop(probingPos);
            if (drop != null) {
                hintLoot(drop);
                finishProbe(player);
            } else if (++probingTicks >= PROBE_DURATION_TICKS) {
                finishProbe(player);
            }
            return;
        }
        // 松开左键后允许重新探测同一方块
        if (probedPos != null && !client.options.keyAttack.isDown()) {
            probedPos = null;
        }
    }

    /**
     * 刷子右键点击可疑方块时记录位置，等掉落物同步后提示。
     */
    private static InteractionResult onUseBlock(LocalPlayer player, InteractionHand hand,
                                                BlockHitResult hitResult, ItemStack stack) {
        if (!ProtectSuspiciousBlocksSub.SHOW_PROBED_DROP.getBooleanValue()) return InteractionResult.PASS;
        if (stack.getItem() != Items.BRUSH) return InteractionResult.PASS;

        BlockPos pos = hitResult.getBlockPos();
        if (!isSuspiciousBlock(pos)) return InteractionResult.PASS;

        lootHintPos = pos.immutable();
        lootHintTicks = 0;

        ItemStack drop = getSuspiciousDrop(lootHintPos);
        if (drop != null) {
            hintLoot(drop);
            lootHintPos = null;
        }
        return InteractionResult.PASS;
    }

    /**
     * 在提示栏显示可疑方块的考古掉落物。
     */
    private static void hintLoot(ItemStack drop) {
        if (!ProtectSuspiciousBlocksSub.SHOW_PROBED_DROP.getBooleanValue()) return;
        NotifyUtil.sendFeatureActionbar(Tweaks.PROTECT_SUSPICIOUS_BLOCKS,
                "tweelix.mining_tweaks.suspicious_loot.message", drop.getHoverName());
    }

    @Nullable
    private static ItemStack getSuspiciousDrop(BlockPos pos) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return null;

        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (!(blockEntity instanceof BrushableBlockEntity brushable)) return null;

        ItemStack drop = brushable.getItem();
        return drop.isEmpty() ? null : drop;
    }

    public static boolean isPositionDisallowedByPerimeterOutlineList(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null) return false;

        BlockPos surfacePos = level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, pos);
        Block blockBelowSurface = level.getBlockState(surfacePos.below()).getBlock();
        return PERIMETER_OUTLINE_BLOCKS.contains(blockBelowSurface);
    }

    public static void setPerimeterOutlineBlocks(List<String> blocks) {
        PERIMETER_OUTLINE_BLOCKS.clear();
        for (String name : blocks) {
            Block block = getBlockFromName(name);
            if (block != null) {
                PERIMETER_OUTLINE_BLOCKS.add(block);
            }
        }
    }

    @Nullable
    private static Block getBlockFromName(String name) {
        try {
            return BuiltInRegistries.BLOCK.getValue(Identifier.parse(name));
        } catch (Exception e) {
            return null;
        }
    }

    private static List<Predicate<BlockState>> compilePredicates(List<String> rules) {
        return rules.stream()
                .map(rule -> {
                    if (rule.startsWith("#")) {
                        TagKey<Block> tag = TagKey.create(
                                BuiltInRegistries.BLOCK.key(),
                                Objects.requireNonNull(Identifier.tryParse(rule.substring(1)))
                        );
                        return (Predicate<BlockState>) state -> state.is(tag);
                    }
                    return (Predicate<BlockState>) state ->
                            BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(rule);
                })
                .toList();
    }

    public static void refreshBlacklistPredicates(List<String> rules) {
        BLACKLIST_BLOCKS = compilePredicates(rules);
    }

    public static void refreshFortunePredicates(List<String> rules) {
        FORTUNE_BLOCKS = compilePredicates(rules);
    }

    public static void refreshSilkTouchPredicates(List<String> rules) {
        SILK_TOUCH_BLOCKS = compilePredicates(rules);
    }

    public static void refreshSuspiciousJunkItems(List<String> rules) {
        List<Predicate<ItemStack>> predicates = new ArrayList<>();
        for (String rule : rules) {
            if (rule == null || rule.isBlank()) continue;
            if (rule.startsWith("#")) {
                Identifier id = Identifier.tryParse(rule.substring(1));
                if (id == null) continue;
                TagKey<Item> tag = TagKey.create(BuiltInRegistries.ITEM.key(), id);
                predicates.add(stack -> stack.typeHolder().is(tag));
            } else {
                predicates.add(stack ->
                        BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(rule));
            }
        }
        JUNK_ITEM_PREDICATES = List.copyOf(predicates);
    }

}