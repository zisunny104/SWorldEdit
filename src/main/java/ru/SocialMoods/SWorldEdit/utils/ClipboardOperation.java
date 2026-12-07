package ru.SocialMoods.SWorldEdit.utils;

import cn.nukkit.block.Block;
import ru.SocialMoods.SWorldEdit.preview.Previews;
import cn.nukkit.level.Level;
import cn.nukkit.level.Position;
import cn.nukkit.math.Vector3;
import ru.SocialMoods.SWorldEdit.PlayerData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Tick-batched clipboard work. The caller schedules each batch on the server thread. */
public final class ClipboardOperation {
    private ClipboardOperation() { }

    public static CompletableFuture<Integer> copy(Position first, Position second, Vector3 origin,
            BlocksArray output, int limit, int batch, Consumer<Runnable> schedule) {
        return copy(null,first,second,origin,output,limit,batch,schedule);
    }

    public static CompletableFuture<Integer> copy(PlayerData owner,Position first, Position second, Vector3 origin,
            BlocksArray output, int limit, int batch, Consumer<Runnable> schedule) {
        if (first.level == null || first.level != second.level) throw new IllegalArgumentException("Select positions in the same world");
        Level level = first.level;
        int minX = Math.min(first.getFloorX(), second.getFloorX()), minY = Math.min(first.getFloorY(), second.getFloorY()), minZ = Math.min(first.getFloorZ(), second.getFloorZ());
        int width = Math.toIntExact((long)Math.max(first.getFloorX(), second.getFloorX()) - minX + 1);
        int height = Math.toIntExact((long)Math.max(first.getFloorY(), second.getFloorY()) - minY + 1);
        int length = Math.toIntExact((long)Math.max(first.getFloorZ(), second.getFloorZ()) - minZ + 1);
        int volume = Math.multiplyExact(Math.multiplyExact(width, height), length);
        if (volume > limit || batch < 1) throw new IllegalArgumentException("Clipboard exceeds configured limit");
        if (minY < level.getMinBlockY() || (long)minY + height - 1 > level.getMaxBlockY()) throw new IllegalArgumentException("Selection exceeds world height");
        Vector3 anchor = new Vector3(origin.getFloorX(), origin.getFloorY(), origin.getFloorZ());
        CompletableFuture<Integer> future = new CompletableFuture<>();
        List<Block> snapshot = new ArrayList<>();
        BlocksArray layers = new BlocksArray();
        java.util.Map<Integer, cn.nukkit.nbt.tag.CompoundTag> tags = new java.util.HashMap<>();
        Runnable work = new Runnable() {
            int index;
            @Override public void run() {
                if(future.isDone())return;
                try {
                    if(owner!=null)owner.getWorkProgress().checkCancellation();
                    long deadline=TickBudget.deadline("clipboard.tick-millis");
                    if(owner!=null)owner.getWorkProgress().report("work.phase.capture",index,volume);
                    int end = (int)Math.min((long)volume, (long)index + batch);
                    while (index < end && System.nanoTime()<deadline) {
                        int x = index % width, z = index / width % length, y = index / width / length;
                        Vector3 position = new Vector3(minX + x, minY + y, minZ + z);
                        Block source = level.getBlock(position);
                        var tag = BlockEntities.capture(level, position, source);
                        if (tag != null) tags.put(index, tag);
                        layers.setSecondary(index, BlockLayers.read(level, position));
                        snapshot.add(BlockSnapshots.relative(source, minX + x, minY + y, minZ + z, anchor));
                        index++;
                    }
                    if (index < volume) schedule.accept(this);
                    else {
                        output.blocks.clear();
                        output.blocks.addAll(snapshot);
                        output.blockEntities.clear();
                        output.blockEntities.putAll(tags);
                        output.copySecondaryFrom(layers);
                        future.complete(volume);
                    }
                } catch (RuntimeException | LinkageError e) { BlockEntities.report("Clipboard operation failed", e); future.completeExceptionally(e); }
            }
        };
        try { schedule.accept(work); } catch (RuntimeException | LinkageError e) { BlockEntities.report("Clipboard operation failed", e); future.completeExceptionally(e); }
        return WorldTasks.track(future);
    }

    public static CompletableFuture<Integer> paste(PlayerData player, Position center, BlocksArray clipboard,
            boolean skipAir, int limit, int batch, Consumer<Runnable> schedule) {
        return paste(player, center, clipboard, skipAir, limit, batch, schedule, true, null);
    }

    private static CompletableFuture<Integer> paste(PlayerData player, Position center, BlocksArray clipboard,
            boolean skipAir, int limit, int batch, Consumer<Runnable> schedule, boolean recordUndo, Boolean redo) {
        if (center.level == null || batch < 1) throw new IllegalArgumentException("Invalid paste destination or batch size");
        if(clipboard.paged!=null)throw new IllegalArgumentException("Paged clipboard requires the streaming paste API");
        if(clipboard.blocks.size()>limit)throw new IllegalArgumentException("Clipboard exceeds configured limit");
        Level level = center.level;
        int originX=center.getFloorX(),originY=center.getFloorY(),originZ=center.getFloorZ();
        List<Block> snapshot = List.copyOf(clipboard.blocks);
        BlocksArray layers = new BlocksArray();
        layers.copySecondaryFrom(clipboard);
        BlocksArray beforeLayers = new BlocksArray();
        java.util.Map<Integer, cn.nukkit.nbt.tag.CompoundTag> tags = new java.util.HashMap<>();
        clipboard.blockEntities.forEach((index, tag) -> tags.put(index, tag.clone()));
        List<Vector3> targets = new ArrayList<>(snapshot.size());
        BlocksArray undo = new BlocksArray();
        List<Block> before = new ArrayList<>(java.util.Collections.nCopies(snapshot.size(), null));
        java.util.Map<Integer,cn.nukkit.nbt.tag.CompoundTag> beforeTags = new java.util.HashMap<>();
        CompletableFuture<Integer> future = new CompletableFuture<>();
        Runnable work = new Runnable() {
            int validated,memoryCells,prepared, index, pairIndex, refreshIndex, side, placed;
            List<ChestPairs.Link> pairs;
            Connections.RefreshBatch connections;
            boolean registered, validationQueued, replayAttempted;
            Previews.Bounds affected;
            @Override public void run() {
                if(future.isDone())return;
                try {
                    player.getWorkProgress().checkCancellation();
                    int budget = batch;
                    long deadline=TickBudget.deadline("clipboard.tick-millis");
                    if(validated<snapshot.size())player.getWorkProgress().report("work.phase.validate",validated,snapshot.size());
                    else if(prepared<snapshot.size())player.getWorkProgress().report("streaming.phase.0",prepared,snapshot.size());
                    else if(index<snapshot.size())player.getWorkProgress().report("streaming.phase.1",index,snapshot.size());
                    else if(pairs!=null && pairIndex<pairs.size())player.getWorkProgress().report("streaming.phase.2",pairIndex,pairs.size());
                    else player.getWorkProgress().report("streaming.phase.3",refreshIndex,targets.size());
                    while(validated<snapshot.size() && budget-->0 && System.nanoTime()<deadline){
                        Block block=snapshot.get(validated++);
                        if (layers.hasSecondary(validated - 1)) BlockLayers.requireWritable(level);
                        if(!skipAir || block.getId()!=0 || layers.hasSecondary(validated - 1))memoryCells++;
                        int x=Math.toIntExact((long)originX+block.getFloorX());
                        int y=Math.toIntExact((long)originY+block.getFloorY());
                        int z=Math.toIntExact((long)originZ+block.getFloorZ());
                        if(y<level.getMinBlockY() || y>level.getMaxBlockY())throw new IllegalArgumentException("Paste exceeds world height");
                        targets.add(new Vector3(x,y,z));
                    }
                    if(validated<snapshot.size()){schedule.accept(this);return;}
                    if(recordUndo)player.getUndoHistory().checkMemoryRecord(memoryCells);
                    if(pairs==null)pairs=ChestPairs.plan(tags,targets::get,redo == null ? java.util.Map.of() : clipboard.externalChestPairs);
                    // Snapshot every destination before unpairing either half of any existing chest.
                    while (prepared < snapshot.size() && budget-- > 0 && System.nanoTime()<deadline) {
                        int cursor = prepared++;
                        if (skipAir && snapshot.get(cursor).getId() == 0 && !layers.hasSecondary(cursor)) continue;
                        Vector3 target = targets.get(cursor);
                        Block captured=level.getBlock(target);
                        var previous = BlockEntities.capture(level, target,captured);
                        if (previous != null) {
                            beforeTags.put(cursor, previous);
                            if (recordUndo) ChestPairs.rememberPeer(level, previous, undo.externalChestPairs);
                        }
                        before.set(cursor, captured.clone());
                        if (recordUndo) beforeLayers.setSecondary(cursor, BlockLayers.read(level, target));
                    }
                    while (prepared == snapshot.size() && index < snapshot.size() && budget-- > 0 && System.nanoTime()<deadline) {
                        Block block = snapshot.get(index);
                        Vector3 target = targets.get(index++);
                        if (skipAir && block.getId() == 0 && !layers.hasSecondary(index - 1)) continue;
                        if (!registered && recordUndo && redo == null) { player.addUndoBlocks(undo); registered = true; }
                        var previous = beforeTags.get(index - 1);
                        if (previous != null) undo.blockEntities.put(undo.blocks.size(), previous);
                        undo.setSecondary(undo.blocks.size(), beforeLayers.secondary(index - 1));
                        undo.blocks.add(before.get(index - 1));
                        replayAttempted = redo != null;
                        BlockEntities.place(level, target, block, tags.get(index - 1));
                        layers.applySecondary(index - 1, level, target);
                        placed++;
                        affected = Previews.Bounds.include(affected,target);
                    }
                    while (index == snapshot.size() && pairIndex < pairs.size() && budget-- > 0 && System.nanoTime()<deadline) {
                        ChestPairs.apply(level, pairs.get(pairIndex++));
                    }
                    if (index == snapshot.size() && pairIndex == pairs.size() && !validationQueued) {
                        validationQueued = true; schedule.accept(this); return;
                    }
                    // Pair restoration and every placement precede connection refresh.
                    while (index == snapshot.size() && pairIndex == pairs.size() && refreshIndex < targets.size() && budget-- > 0 && System.nanoTime()<deadline) {
                        if (skipAir && snapshot.get(refreshIndex).getId() == 0 && !layers.hasSecondary(refreshIndex)) { refreshIndex++; side = 0; continue; }
                        if (side == 0) BlockEntities.verify(level, targets.get(refreshIndex), snapshot.get(refreshIndex), tags.get(refreshIndex));
                        if (connections == null) connections = new Connections.RefreshBatch();
                        if (!connections.refresh(level, targets.get(refreshIndex), side++)) budget++;
                        if (side == 7) { side = 0; refreshIndex++; }
                    }
                    if (index == snapshot.size() && pairIndex == pairs.size() && refreshIndex == targets.size()) {
                        if (recordUndo && placed > 0) Previews.pasted(player.getPlayer(),level,affected);
                        else if (!recordUndo) Previews.clearPaste(player.getPlayer());
                        if (redo != null) player.getUndoHistory().replayed(player, clipboard, clipboard.interruptedReplay ? null : undo, redo);
                        future.complete(placed);
                    }
                    else schedule.accept(this);
                } catch (RuntimeException | LinkageError e) { if (replayAttempted) clipboard.interruptedReplay = true; BlockEntities.report("Clipboard operation failed", e); future.completeExceptionally(e); }
            }
        };
        try { schedule.accept(work); } catch (RuntimeException | LinkageError e) { BlockEntities.report("Clipboard operation failed", e); future.completeExceptionally(e); }
        future.whenComplete((count,error)->player.getUndoHistory().completed(player));
        return WorldTasks.track(future);
    }

    public static CompletableFuture<Integer> undo(PlayerData player, int step, int batch, Consumer<Runnable> schedule) {
        if (step < 0 || step >= player.undoSteps.size()) return CompletableFuture.completedFuture(0);
        return replay(player, player.undoSteps.get(step), batch, schedule, false);
    }

    public static CompletableFuture<Integer> redo(PlayerData player, int step, int batch, Consumer<Runnable> schedule) {
        if (step < 0 || step >= player.redoSteps.size()) return CompletableFuture.completedFuture(0);
        return replay(player, player.redoSteps.get(step), batch, schedule, true);
    }

    private static CompletableFuture<Integer> replay(PlayerData player, BlocksArray original, int batch,
            Consumer<Runnable> schedule, boolean redo) {
        if (original.paged != null) throw new IllegalArgumentException("Paged history requires the streaming API");
        if (original.blocks.isEmpty()) {
            player.getUndoHistory().replayed(player, original, null, redo);
            return CompletableFuture.completedFuture(0);
        }
        return paste(player, new Position(0, 0, 0, original.blocks.get(0).level), original, false,
                Integer.MAX_VALUE, batch, schedule, true, redo);
    }
}
