package ru.SocialMoods.SWorldEdit.commands;

import cn.nukkit.Player;
import ru.SocialMoods.SWorldEdit.PlayerData;
import ru.SocialMoods.SWorldEdit.i18n.Messages;
import java.util.List;

public class HelpCommand extends WECommand {
    private static final int PAGE_SIZE = 8;
    private List<WECommand> commands = List.of();

    public HelpCommand() {
        super("/help", Messages.text("text.list.of.world.edit.commands"));
    }

    void commands(List<WECommand> commands) {
        this.commands = List.copyOf(commands);
    }

    @Override
    public void execute(Player sender, PlayerData data, String[] args) {
        int page = 1;
        try {
            if (args.length > 1) throw new NumberFormatException();
            if (args.length == 1) page = Integer.parseInt(args[0]);
        } catch (NumberFormatException invalid) {
            sender.sendMessage(Messages.text("text.usage.help.page.number"));
            return;
        }
        List<WECommand> available = commands.stream().filter(command -> command.testPermissionSilent(sender)).toList();
        int pages = Math.max(1, (available.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page < 1 || page > pages) {
            sender.sendMessage(Messages.text("help.pages", pages));
            return;
        }
        sender.sendMessage(Messages.text("help.header", page, pages));
        int end = Math.min(page * PAGE_SIZE, available.size());
        for (int index = (page - 1) * PAGE_SIZE; index < end; index++) {
            WECommand command = available.get(index);
            sender.sendMessage(command.syntax() + " — " + command.getDescription());
        }
    }
}
