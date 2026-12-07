package ru.SocialMoods.SWorldEdit.commands;

import cn.nukkit.Player;
import ru.SocialMoods.SWorldEdit.PlayerData;
import ru.SocialMoods.SWorldEdit.i18n.Messages;
import ru.SocialMoods.SWorldEdit.utils.WorldUtils;

public final class RedoCommand extends WECommand {
    public RedoCommand() {
        super("/redo", Messages.text("redo.description"));
    }

    @Override
    public void execute(Player player, PlayerData owner, String[] args) {
        int step = owner.getRedoSteps().size() - 1;
        if (step < 0) {
            player.sendMessage(Messages.text("redo.empty"));
            return;
        }
        track(owner, WorldUtils.redoAsync(owner, step)).whenComplete((count, error) ->
                player.sendMessage(error == null ? Messages.text("redo.done", count)
                        : Messages.text("redo.failed", error.getMessage())));
    }
}
