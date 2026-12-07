package ru.SocialMoods.SWorldEdit;

import java.util.ArrayList;

import lombok.Getter;
import ru.SocialMoods.SWorldEdit.utils.BlocksArray;
import ru.SocialMoods.SWorldEdit.utils.Selection;

@Getter
public class PlayerData {
    private cn.nukkit.Player player;
    private final Selection selection;
    private final ru.SocialMoods.SWorldEdit.utils.ToolBindings tools = new ru.SocialMoods.SWorldEdit.utils.ToolBindings();
    private final ru.SocialMoods.SWorldEdit.utils.WorkProgress workProgress = new ru.SocialMoods.SWorldEdit.utils.WorkProgress();
    private final ru.SocialMoods.SWorldEdit.utils.UndoHistory undoHistory;
    public BlocksArray copiedBlocks = null;
    public final ArrayList<BlocksArray> undoSteps = new ArrayList<>();
    public final ArrayList<BlocksArray> redoSteps = new ArrayList<>();

    public PlayerData(cn.nukkit.Player p) {
        this(p,new ru.SocialMoods.SWorldEdit.utils.UndoHistory(10,100000,BlocksArray::close));
    }

    public PlayerData(cn.nukkit.Player p,ru.SocialMoods.SWorldEdit.utils.UndoHistory undoHistory) {
        this.player = p;
        this.undoHistory=undoHistory;
        this.selection = new Selection();
    }

    public void attachPlayer(cn.nukkit.Player player) { this.player = java.util.Objects.requireNonNull(player); }

    public void addUndoBlocks(BlocksArray blocks) {
        undoHistory.add(this,blocks);
    }

    public boolean hasSelection() {
        return this.getSelection().getPosOne() != null && this.getSelection().getPosTwo() != null;
    }
}

