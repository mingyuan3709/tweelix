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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 纯客户端地画出火方块与熔岩方块理论上可能引燃的几何范围。
 * 红色：可能变成火的空气格；灰色：与红色区域 6 邻接（含正上/正下，不含斜角）、
 * 可能被引燃并把火传递过去的方块。火向外传播时同样依赖这些方块，因此火的范围也带灰色外圈。
 * 火：以火方块为中心，横向 3×3、向上 4 格、向下 1 格；
 * 熔岩：正上方第一层 3×3、第二层 5×5。
 * 不读取服务端数据，也不代表实际会蔓延。
 */
public final class FireSpreadRange {

    private static final Logger LOGGER = LoggerFactory.getLogger(FireSpreadRange.class);

    private static final int SCAN_RADIUS_CHUNKS = 8;
    private static final int SCAN_INTERVAL_TICKS = 20;
    private static final String SCAN_COOLDOWN_KEY = "fire_spread_scan";

    private static final int MAX_FIRE_BLOCKS = 512;
    private static final int MAX_LAVA_BLOCKS = 1024;
    private static final int MAX_LIT_CELLS = 4096;
    private static final int MAX_SHELL_CELLS = 4096;

    /** 火方块的蔓延检测范围 */
    private static final Color4f FIRE_COLOR = Color4f.fromColor(0x33FF4400);
    /** 熔岩正上方第一层 3×3、第二层 5×5，与火共用同一种半透明红色 */
    private static final Color4f LAVA_COLOR = FIRE_COLOR;
    /** 外圈：与红色区域毗邻、可能被引燃并把火传递过去的方块 */
    private static final Color4f OUTER_COLOR = Color4f.fromColor(0x40BBBBBB);

    /** 外圈格子比红色格子略小一点，避免红/灰面重合闪烁 */
    private static final float INNER_INSET = 0.0001F;

    private static final Direction[] DIRECTIONS = Direction.values();

    private static final List<BlockPos> FIRE_POSITIONS = new ArrayList<>();
    private static final List<BlockPos> LAVA_POSITIONS = new ArrayList<>();
    /** 熔岩上方可能变成火的空气格（所有熔岩合并、去重后） */
    private static final Set<BlockPos> LIT_CELLS = new LinkedHashSet<>();
    /** 与红色格子 6 邻接、可能被引燃的格子 */
    private static final Set<BlockPos> SHELL_CELLS = new LinkedHashSet<>();

    private static boolean registered;

    private FireSpreadRange() {
    }

    public static void init() {
        if (registered) return;
        registered = true;

        ClientTickEvents.END.register(FireSpreadRange::onClientTickEnd);
        ClientRenderEvents.END_MAIN.register(FireSpreadRange::onRenderWorldLast);
    }

    private static void onClientTickEnd(Minecraft client) {
        if (!Display.DRAW_FIRE_SPREAD_RANGE.getBooleanValue()) {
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

        FIRE_POSITIONS.clear();
        LAVA_POSITIONS.clear();

        ChunkPos playerChunk = ChunkPos.containing(client.player.blockPosition());

        scan:
        for (int dx = -SCAN_RADIUS_CHUNKS; dx <= SCAN_RADIUS_CHUNKS; dx++) {
            for (int dz = -SCAN_RADIUS_CHUNKS; dz <= SCAN_RADIUS_CHUNKS; dz++) {
                scanChunk(level, new ChunkPos(playerChunk.x() + dx, playerChunk.z() + dz));
                if (FIRE_POSITIONS.size() >= MAX_FIRE_BLOCKS && LAVA_POSITIONS.size() >= MAX_LAVA_BLOCKS) {
                    break scan;
                }
            }
        }

        rebuildLavaCells(level);
    }

    private static void scanChunk(ClientLevel level, ChunkPos chunkPos) {
        LevelChunk chunk = level.getChunkSource().getChunk(chunkPos.x(), chunkPos.z(), ChunkStatus.FULL, false);
        if (chunk == null) return;

        LevelChunkSection[] sections = chunk.getSections();
        int minSectionY = chunk.getMinSectionY();
        int baseX = chunkPos.getMinBlockX();
        int baseZ = chunkPos.getMinBlockZ();

        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) continue;
            if (!section.getStates().maybeHas(FireSpreadRange::isFireOrLava)) continue;

            int baseY = (minSectionY + i) << 4;

            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        BlockState state = section.getBlockState(x, y, z);

                        if (state.is(Blocks.FIRE)) {
                            if (FIRE_POSITIONS.size() < MAX_FIRE_BLOCKS) {
                                FIRE_POSITIONS.add(new BlockPos(baseX + x, baseY + y, baseZ + z));
                            }
                        } else if (state.is(Blocks.LAVA)) {
                            if (LAVA_POSITIONS.size() >= MAX_LAVA_BLOCKS) continue;

                            BlockPos pos = new BlockPos(baseX + x, baseY + y, baseZ + z);

                            // 被其他熔岩盖住的格子不会在正上方生成火，忽略以减少岩浆海的开销
                            if (!level.getBlockState(pos.above()).is(Blocks.LAVA)) {
                                LAVA_POSITIONS.add(pos);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean isFireOrLava(BlockState state) {
        return state.is(Blocks.FIRE) || state.is(Blocks.LAVA);
    }

    /**
     * 把所有熔岩的 3×3 / 5×5 区域合并成一张去重的格子表，再按 6 邻域算出外圈。
     * 逐格合并而不是每格熔岩各画一遍，岩浆湖内部才不会出现互相覆盖的红/灰格子。
     */
    private static void rebuildLavaCells(ClientLevel level) {
        LIT_CELLS.clear();
        SHELL_CELLS.clear();

        for (BlockPos lava : LAVA_POSITIONS) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (LIT_CELLS.size() >= MAX_LIT_CELLS) break;
                    BlockPos cell = lava.offset(dx, 1, dz);
                    if (level.getBlockState(cell).isAir()) {
                        LIT_CELLS.add(cell);
                    }
                }
            }

            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (LIT_CELLS.size() >= MAX_LIT_CELLS) break;
                    BlockPos cell = lava.offset(dx, 2, dz);
                    if (level.getBlockState(cell).isAir()) {
                        LIT_CELLS.add(cell);
                    }
                }
            }
        }

        for (BlockPos cell : LIT_CELLS) {
            if (SHELL_CELLS.size() >= MAX_SHELL_CELLS) break;

            for (Direction direction : DIRECTIONS) {
                BlockPos neighbor = cell.relative(direction);
                if (LIT_CELLS.contains(neighbor)) continue;
                if (level.getBlockState(neighbor).is(Blocks.LAVA)) continue;

                SHELL_CELLS.add(neighbor);
                if (SHELL_CELLS.size() >= MAX_SHELL_CELLS) break;
            }
        }
    }

    private static void onRenderWorldLast(Matrix4fc modelViewMatrix, Camera camera, DeltaTracker deltaTracker) {
        if (!Display.DRAW_FIRE_SPREAD_RANGE.getBooleanValue()) return;
        if (FIRE_POSITIONS.isEmpty() && LIT_CELLS.isEmpty() && SHELL_CELLS.isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        Vec3 cameraPos = camera.position();

        try (RenderContext ctx = new RenderContext(
                () -> "FireSpreadRange",
                MaLiLibPipelines.POSITION_COLOR_TRANSLUCENT_LEQUAL_DEPTH_OFFSET_1, 0)) {

            BufferBuilder buffer = ctx.getBuilder();

            for (BlockPos pos : FIRE_POSITIONS) {
                drawBox(buffer, cameraPos,
                        pos.getX() - 1, pos.getY() - 1, pos.getZ() - 1,
                        pos.getX() + 2, pos.getY() + 5, pos.getZ() + 2,
                        FIRE_COLOR);
                drawFireOuter(buffer, cameraPos, pos);
            }

            for (BlockPos cell : LIT_CELLS) {
                drawLavaCell(buffer, cameraPos, cell, LIT_CELLS, 0.0F, LAVA_COLOR);
            }

            for (BlockPos cell : SHELL_CELLS) {
                drawLavaCell(buffer, cameraPos, cell, SHELL_CELLS, INNER_INSET, OUTER_COLOR);
            }

            var meshData = buffer.build();
            if (meshData != null) {
                ctx.upload(meshData, false);
                meshData.close();
                ctx.drawPost();
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to render fire spread ranges", e);
        }
    }

    /**
     * 画一个熔岩格子的可见面：同色格子之间的共面直接跳过，
     * 这样相邻格子不会重复叠加出格子线。
     */
    private static void drawLavaCell(BufferBuilder buffer, Vec3 cameraPos, BlockPos cell,
                                     Set<BlockPos> sameColor, float inset, Color4f color) {
        float minX = (float) (cell.getX() - cameraPos.x) + inset;
        float minY = (float) (cell.getY() - cameraPos.y) + inset;
        float minZ = (float) (cell.getZ() - cameraPos.z) + inset;
        float maxX = (float) (cell.getX() - cameraPos.x) + 1.0F - inset;
        float maxY = (float) (cell.getY() - cameraPos.y) + 1.0F - inset;
        float maxZ = (float) (cell.getZ() - cameraPos.z) + 1.0F - inset;

        for (Direction direction : DIRECTIONS) {
            if (sameColor.contains(cell.relative(direction))) continue;
            drawFace(buffer, direction, minX, minY, minZ, maxX, maxY, maxZ, color);
        }
    }

    /** 按方向输出一个面的 4 个顶点，winding 与 malilib 的 drawBoxAllSidesBatchedQuads 一致 */
    private static void drawFace(BufferBuilder buffer, Direction direction,
                                 float minX, float minY, float minZ,
                                 float maxX, float maxY, float maxZ, Color4f color) {
        float r = color.r;
        float g = color.g;
        float b = color.b;
        float a = color.a;

        switch (direction) {
            case WEST -> {
                buffer.addVertex(minX, minY, minZ).setColor(r, g, b, a);
                buffer.addVertex(minX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(minX, maxY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(minX, maxY, minZ).setColor(r, g, b, a);
            }
            case EAST -> {
                buffer.addVertex(maxX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, minY, minZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, minZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, maxZ).setColor(r, g, b, a);
            }
            case NORTH -> {
                buffer.addVertex(maxX, minY, minZ).setColor(r, g, b, a);
                buffer.addVertex(minX, minY, minZ).setColor(r, g, b, a);
                buffer.addVertex(minX, maxY, minZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, minZ).setColor(r, g, b, a);
            }
            case SOUTH -> {
                buffer.addVertex(minX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(minX, maxY, maxZ).setColor(r, g, b, a);
            }
            case UP -> {
                buffer.addVertex(minX, maxY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, maxY, minZ).setColor(r, g, b, a);
                buffer.addVertex(minX, maxY, minZ).setColor(r, g, b, a);
            }
            case DOWN -> {
                buffer.addVertex(maxX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(minX, minY, maxZ).setColor(r, g, b, a);
                buffer.addVertex(minX, minY, minZ).setColor(r, g, b, a);
                buffer.addVertex(maxX, minY, minZ).setColor(r, g, b, a);
            }
        }
    }

    private static void drawBox(BufferBuilder buffer, Vec3 cameraPos,
                                float minX, float minY, float minZ,
                                float maxX, float maxY, float maxZ, Color4f color) {
        RenderUtils.drawBoxAllSidesBatchedQuads(
                (float) (minX - cameraPos.x),
                (float) (minY - cameraPos.y),
                (float) (minZ - cameraPos.z),
                (float) (maxX - cameraPos.x),
                (float) (maxY - cameraPos.y),
                (float) (maxZ - cameraPos.z),
                color, buffer);
    }

    /**
     * 火范围的外圈：与红色盒子 6 邻接、可能被引燃并把火传递过去的方块，
     * 即四个侧面加正上方、正下方（不含斜角）。
     */
    private static void drawFireOuter(BufferBuilder buffer, Vec3 cameraPos, BlockPos pos) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        float e = INNER_INSET;

        // 四个侧面
        drawBox(buffer, cameraPos, x - 2, y - 1, z - 1, x - 1 - e, y + 5, z + 2, OUTER_COLOR);
        drawBox(buffer, cameraPos, x + 2 + e, y - 1, z - 1, x + 3, y + 5, z + 2, OUTER_COLOR);
        drawBox(buffer, cameraPos, x - 1, y - 1, z - 2, x + 2, y + 5, z - 1 - e, OUTER_COLOR);
        drawBox(buffer, cameraPos, x - 1, y - 1, z + 2 + e, x + 2, y + 5, z + 3, OUTER_COLOR);
        // 正上方 / 正下方
        drawBox(buffer, cameraPos, x - 1, y + 5 + e, z - 1, x + 2, y + 6, z + 2, OUTER_COLOR);
        drawBox(buffer, cameraPos, x - 1, y - 2, z - 1, x + 2, y - 1 - e, z + 2, OUTER_COLOR);
    }

    private static void clearCache() {
        FIRE_POSITIONS.clear();
        LAVA_POSITIONS.clear();
        LIT_CELLS.clear();
        SHELL_CELLS.clear();
    }
}
