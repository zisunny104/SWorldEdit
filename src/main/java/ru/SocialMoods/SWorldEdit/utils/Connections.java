package ru.SocialMoods.SWorldEdit.utils;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockFence;
import cn.nukkit.block.BlockThin;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import cn.nukkit.network.protocol.UpdateBlockPacket;

/** Refresh only connection-dependent blocks, without triggering unrelated growth/physics. */
final class Connections {
    private static final int[][] OFFSETS = {{0,0,0},{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private Connections() { }

    /** Bounded per-edit cache. A collision only causes a repeated check. */
    static final class RefreshBatch {
        private static final int SIZE = 8192;
        private final int[] xs = new int[SIZE], ys = new int[SIZE], zs = new int[SIZE];
        private final boolean[] seen = new boolean[SIZE];

        boolean refresh(Level level, Vector3 changed, int side) {
            int[] offset = OFFSETS[side];
            int x = changed.getFloorX() + offset[0];
            int y = changed.getFloorY() + offset[1];
            int z = changed.getFloorZ() + offset[2];
            int slot = (x * 73856093 ^ y * 19349663 ^ z * 83492791) & (SIZE - 1);
            if (seen[slot] && xs[slot] == x && ys[slot] == y && zs[slot] == z) return false;
            seen[slot] = true;
            xs[slot] = x;
            ys[slot] = y;
            zs[slot] = z;
            refreshAt(level, new Vector3(x, y, z));
            return true;
        }
    }

    static void refresh(Level level, Vector3 changed, int side) {
        int[] offset = OFFSETS[side];
        Vector3 position = new Vector3(changed.getFloorX() + offset[0], changed.getFloorY() + offset[1], changed.getFloorZ() + offset[2]);
        refreshAt(level, position);
    }

    private static void refreshAt(Level level, Vector3 position) {
        if (position.y < level.getMinBlockY() || position.y > level.getMaxBlockY()) return;
        Block block = level.getBlock(position);
        if (!isConnectedBlock(block)) return;
        block.onUpdate(Level.BLOCK_UPDATE_NORMAL);
        // A core may recalculate the state without sending it when the stored state is unchanged.
        Block actual = level.getBlock(position);
        Player[] viewers = level.getChunkPlayers(position.getFloorX() >> 4, position.getFloorZ() >> 4)
                .values().toArray(new Player[0]);
        if (viewers.length != 0) level.sendBlocks(viewers, new Block[]{actual}, UpdateBlockPacket.FLAG_ALL_PRIORITY);
    }

    // Wall base classes differ between Nukkit forks; no fork-specific linkage is required.
    private static final ClassValue<Boolean> WALLS = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> blockClass) {
            for (Class<?> type = blockClass; type != null; type = type.getSuperclass()) {
                if (type.getName().equals("cn.nukkit.block.BlockWall") ||
                        type.getName().equals("cn.nukkit.block.BlockCobbleWall")) return true;
            }
            return false;
        }
    };

    private static boolean isConnectedBlock(Block block) {
        return block instanceof BlockFence || block instanceof BlockThin || WALLS.get(block.getClass());
    }
}
