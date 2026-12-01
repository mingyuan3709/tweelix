package ink.mingyuan.tweelix.feature;

import com.mojang.blaze3d.vertex.BufferBuilder;
import fi.dy.masa.malilib.render.MaLiLibPipelines;
import fi.dy.masa.malilib.render.RenderContext;
import fi.dy.masa.malilib.render.RenderUtils;
import fi.dy.masa.malilib.util.data.Color4f;
import ink.mingyuan.tweelix.config.category.Display;
import ink.mingyuan.tweelix.event.ClientRenderEvents;
import ink.mingyuan.tweelix.event.ClientTickEvents;
import ink.mingyuan.tweelix.util.TimeManager;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 纯客户端地画出传送门被触发时会产生的区块加载范围。
 * 原版传送门票据的等级是 30、半径是 3：中心 3×3 强加载（实体计算），
 * 5×5 为弱加载（方块计算），最外 7×7 为加载边界（仅加载、不计算）。
 * 不读取服务端数据，也不代表服务器实际的加载状态。
 */
public final class PortalChunkRange {

    private static final Logger LOGGER = LoggerFactory.getLogger(PortalChunkRange.class);

    private static final int SCAN_RADIUS_CHUNKS = 8;
    private static final int SCAN_INTERVAL_TICKS = 20;
    private static final String SCAN_COOLDOWN_KEY = "portal_range_scan";

    /** 7×7 最外圈：加载边界（仅加载区块，不计算） */
    private static final Color4f BORDER_COLOR = Color4f.fromColor(0x33CCCCCC);
    /** 5×5 外圈：弱加载（只计算方块实体与计划刻） */
    private static final Color4f WEAK_COLOR = Color4f.fromColor(0x3333AAFF);
    /** 中心 3×3：强加载（处理实体） */
    private static final Color4f STRONG_COLOR = Color4f.fromColor(0x55FFAA00);

    /** 门中心区块 → 门的最低 Y */
    private static final Map<ChunkPos, Integer> PORTAL_CHUNKS = new LinkedHashMap<>();

    private static boolean registered;

    private PortalChunkRange() {
    }

    public static void init() {
        if (registered) return;
        registered = true;

        ClientTickEvents.END.register(PortalChunkRange::onClientTickEnd);
        ClientRenderEvents.END_MAIN.register(PortalChunkRange::onRenderWorldLast);
    }

    private static void onClientTickEnd(Minecraft client) {
        if (!Display.DRAW_PORTAL_CHUNK_RANGE.getBooleanValue()) {
            clearCache();
            return;
        }

        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            clearCache();
            return;
        }

        if (TimeManager.isTickCoolingDown(SCAN_COOLDOWN_KEY)) return;
        TimeManager.setTickCooldown(SCAN_COOLDOWN_KEY, SCAN_INTERVAL_TICKS);

        ChunkPos playerChunk = ChunkPos.containing(client.player.blockPosition());
        Set<BlockPos> portalBlocks = new HashSet<>();

        for (int dx = -SCAN_RADIUS_CHUNKS; dx <= SCAN_RADIUS_CHUNKS; dx++) {
            for (int dz = -SCAN_RADIUS_CHUNKS; dz <= SCAN_RADIUS_CHUNKS; dz++) {
                scanChunk(level, new ChunkPos(playerChunk.x() + dx, playerChunk.z() + dz), portalBlocks);
            }
        }

        Map<ChunkPos, Integer> found = new LinkedHashMap<>();
        Set<BlockPos> visited = new HashSet<>();

        for (BlockPos start : portalBlocks) {
            if (!visited.add(start)) continue;

            Deque<BlockPos> queue = new ArrayDeque<>();
            queue.add(start);
            int minX = start.getX();
            int maxX = minX;
            int minY = start.getY();
            int minZ = start.getZ();
            int maxZ = minZ;

            while (!queue.isEmpty()) {
                BlockPos pos = queue.poll();
                minX = Math.min(minX, pos.getX());
                maxX = Math.max(maxX, pos.getX());
                minY = Math.min(minY, pos.getY());
                minZ = Math.min(minZ, pos.getZ());
                maxZ = Math.max(maxZ, pos.getZ());

                for (Direction direction : Direction.values()) {
                    BlockPos next = pos.relative(direction);
                    if (portalBlocks.contains(next) && visited.add(next)) {
                        queue.add(next);
                    }
                }
            }

            int chunkXMin = minX >> 4;
            int chunkXMax = maxX >> 4;
            int chunkZMin = minZ >> 4;
            int chunkZMax = maxZ >> 4;

            // 跨区块的门视为异常门，不画范围
            if (chunkXMin != chunkXMax || chunkZMin != chunkZMax) continue;

            found.merge(new ChunkPos(chunkXMin, chunkZMin), minY, Math::min);
        }

        PORTAL_CHUNKS.clear();
        PORTAL_CHUNKS.putAll(found);
    }

    private static void scanChunk(ClientLevel level, ChunkPos chunkPos, Set<BlockPos> out) {
        LevelChunk chunk = level.getChunkSource().getChunk(chunkPos.x(), chunkPos.z(), ChunkStatus.FULL, false);
        if (chunk == null) return;

        LevelChunkSection[] sections = chunk.getSections();
        int minSectionY = chunk.getMinSectionY();
        int baseX = chunkPos.getMinBlockX();
        int baseZ = chunkPos.getMinBlockZ();

        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.getStates().maybeHas(PortalChunkRange::isPortal)) continue;

            int baseY = (minSectionY + i) << 4;

            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        if (isPortal(section.getBlockState(x, y, z))) {
                            out.add(new BlockPos(baseX + x, baseY + y, baseZ + z));
                        }
                    }
                }
            }
        }
    }

    private static boolean isPortal(BlockState state) {
        return state.is(Blocks.NETHER_PORTAL);
    }

    private static void onRenderWorldLast(Matrix4fc modelViewMatrix, Camera camera, DeltaTracker deltaTracker) {
        if (!Display.DRAW_PORTAL_CHUNK_RANGE.getBooleanValue() || PORTAL_CHUNKS.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        Vec3 cameraPos = camera.position();

        try (RenderContext ctx = new RenderContext(
                () -> "PortalChunkRange",
                MaLiLibPipelines.POSITION_COLOR_TRANSLUCENT_LEQUAL_DEPTH_OFFSET_1, 0)) {

            BufferBuilder buffer = ctx.getBuilder();

            for (Map.Entry<ChunkPos, Integer> entry : PORTAL_CHUNKS.entrySet()) {
                float minY = entry.getValue();
                float maxY = minY + 0.02F;
                drawFilled(buffer, cameraPos, entry.getKey(), 1, minY, maxY, STRONG_COLOR);
                drawRing(buffer, cameraPos, entry.getKey(), 1, 2, minY, maxY, WEAK_COLOR);
                drawRing(buffer, cameraPos, entry.getKey(), 2, 3, minY, maxY, BORDER_COLOR);
            }

            var meshData = buffer.build();
            if (meshData != null) {
                ctx.upload(meshData, false);
                meshData.close();
                ctx.drawPost();
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to render portal chunk ranges", e);
        }
    }

    private static void drawFilled(BufferBuilder buffer, Vec3 cameraPos, ChunkPos center, int halfSize,
                                   float minY, float maxY, Color4f color) {
        drawBox(buffer, cameraPos,
                (center.x() - halfSize) * 16,
                (center.z() - halfSize) * 16,
                (center.x() + halfSize + 1) * 16,
                (center.z() + halfSize + 1) * 16,
                minY, maxY, color);
    }

    private static void drawRing(BufferBuilder buffer, Vec3 cameraPos, ChunkPos center,
                                 int innerHalf, int outerHalf, float minY, float maxY, Color4f color) {
        int outerMinX = (center.x() - outerHalf) * 16;
        int outerMaxX = (center.x() + outerHalf + 1) * 16;
        int outerMinZ = (center.z() - outerHalf) * 16;
        int outerMaxZ = (center.z() + outerHalf + 1) * 16;
        int innerMinX = (center.x() - innerHalf) * 16;
        int innerMaxX = (center.x() + innerHalf + 1) * 16;
        int innerMinZ = (center.z() - innerHalf) * 16;
        int innerMaxZ = (center.z() + innerHalf + 1) * 16;

        drawBox(buffer, cameraPos, outerMinX, outerMinZ, outerMaxX, innerMinZ, minY, maxY, color);
        drawBox(buffer, cameraPos, outerMinX, innerMaxZ, outerMaxX, outerMaxZ, minY, maxY, color);
        drawBox(buffer, cameraPos, outerMinX, innerMinZ, innerMinX, innerMaxZ, minY, maxY, color);
        drawBox(buffer, cameraPos, innerMaxX, innerMinZ, outerMaxX, innerMaxZ, minY, maxY, color);
    }

    private static void drawBox(BufferBuilder buffer, Vec3 cameraPos,
                                int blockMinX, int blockMinZ, int blockMaxX, int blockMaxZ,
                                float minY, float maxY, Color4f color) {
        RenderUtils.drawBoxAllSidesBatchedQuads(
                (float) (blockMinX - cameraPos.x),
                (float) (minY - cameraPos.y),
                (float) (blockMinZ - cameraPos.z),
                (float) (blockMaxX - cameraPos.x),
                (float) (maxY - cameraPos.y),
                (float) (blockMaxZ - cameraPos.z),
                color, buffer);
    }

    private static void clearCache() {
        if (!PORTAL_CHUNKS.isEmpty()) {
            PORTAL_CHUNKS.clear();
        }
    }
}
