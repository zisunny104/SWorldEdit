package ru.SocialMoods.SWorldEdit.utils;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Per-job writes of plain blocks. A chunk with few changes uses ordinary block updates; past
 * {@link #PER_CHUNK} the core stores the block without a packet and the whole chunk is resent
 * on {@link #flush}. Block entity cells never come through here.
 */
final class BlockWrites {
    static final int PER_CHUNK = 256;

    @FunctionalInterface interface Quiet { boolean set(Level level, Vector3 target, Block block); }

    private static final Quiet CORE = discover();

    private final Quiet quiet;
    private final Map<Long, Integer> counts = new HashMap<>();
    private final Set<Long> resend = new LinkedHashSet<>();

    BlockWrites() { this(CORE); }
    BlockWrites(Quiet quiet) { this.quiet = quiet; }

    /** Null on cores without a send flag; every write then keeps its ordinary update. */
    private static Quiet discover() {
        try {
            Class<?> layerType = Class.forName("cn.nukkit.block.BlockLayer");
            MethodHandle setter = MethodHandles.publicLookup().unreflect(Level.class.getMethod("setBlock", int.class, int.class,
                    int.class, layerType, Block.class, boolean.class, boolean.class, boolean.class));
            MethodHandle bound = MethodHandles.insertArguments(
                    MethodHandles.insertArguments(setter, 4, layerType.getField("NORMAL").get(null)), 5, false, false, false);
            return (level, target, block) -> {
                try { return (boolean) bound.invoke(level, target.getFloorX(), target.getFloorY(), target.getFloorZ(), block); }
                catch (RuntimeException | Error failure) { throw failure; }
                catch (Throwable failure) { throw new IllegalStateException("Cannot write block", failure); }
            };
        } catch (ReflectiveOperationException unsupported) { return null; }
    }

    void write(Level level, Vector3 target, Block block) {
        long chunk = (long) (target.getFloorX() >> 4) << 32 | (target.getFloorZ() >> 4) & 0xffffffffL;
        if (quiet == null || counts.merge(chunk, 1, Integer::sum) <= PER_CHUNK) level.setBlock(target, block, false, false);
        else if (quiet.set(level, target, block)) resend.add(chunk);
    }

    /** Shows quietly written blocks to everyone who has those chunks. */
    void flush(Level level) {
        for (long chunk : resend) {
            int x = (int) (chunk >> 32), z = (int) chunk;
            for (Player player : level.getChunkPlayers(x, z).values().toArray(new Player[0])) {
                try { level.requestChunk(x, z, player); }
                catch (RuntimeException e) { BlockEntities.report("Cannot resend chunk " + x + "," + z, e); }
            }
        }
        resend.clear();
        counts.clear();
    }
}
