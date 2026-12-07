package ru.SocialMoods.SWorldEdit.utils;

import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockStone;
import cn.nukkit.level.Level;
import cn.nukkit.math.Vector3;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockWritesTest {
    private final Level level = mock(Level.class);
    private final Player viewer = mock(Player.class);
    private final Block stone = new BlockStone();
    private int quiet;

    @Test void fewChangesKeepOrdinaryUpdates() {
        BlockWrites writes = new BlockWrites((l, t, b) -> { quiet++; return true; });
        for (int i = 0; i < BlockWrites.PER_CHUNK; i++) writes.write(level, new Vector3(0, i, 0), stone);
        writes.flush(level);
        verify(level, times(BlockWrites.PER_CHUNK)).setBlock(any(Vector3.class), eq(stone), eq(false), eq(false));
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
        assertEquals(0, quiet);
    }

    @Test void largeChangeResendsItsChunkOnce() {
        when(level.getChunkPlayers(-1, 2)).thenReturn(Map.of(1, viewer));
        BlockWrites writes = new BlockWrites((l, t, b) -> { quiet++; return true; });
        for (int i = 0; i < BlockWrites.PER_CHUNK + 100; i++) writes.write(level, new Vector3(-5, i, 40), stone);
        writes.flush(level);
        writes.flush(level);
        assertEquals(100, quiet);
        verify(level, times(1)).requestChunk(-1, 2, viewer);
    }

    @Test void coreWithoutQuietWritesNeverResends() {
        BlockWrites writes = new BlockWrites(null);
        for (int i = 0; i < 1000; i++) writes.write(level, new Vector3(0, 0, 0), stone);
        writes.flush(level);
        verify(level, times(1000)).setBlock(any(Vector3.class), eq(stone), eq(false), eq(false));
        verify(level, never()).requestChunk(anyInt(), anyInt(), any());
    }
}
