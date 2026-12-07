package ru.SocialMoods.SWorldEdit.commands;

import ru.SocialMoods.SWorldEdit.i18n.Messages;

import cn.nukkit.command.Command;
import cn.nukkit.command.data.CommandParameter;
import cn.nukkit.command.data.CommandParamType;
import cn.nukkit.command.CommandSender;
import ru.SocialMoods.SWorldEdit.PlayerData;
import ru.SocialMoods.SWorldEdit.SWorldEdit;

@SuppressWarnings("unused")
public abstract class WECommand extends Command {
    public WECommand(String name, String description) {
        super(name, description);
        setPermission("we.command");
        commandParameters.clear();
        CommandParameter[] parameters = switch (name) {
            case "tool" -> new CommandParameter[]{CommandParameter.newEnum("mode",new String[]{"info","none"})};
            case "/help" -> new CommandParameter[]{CommandParameter.newType("page",true,CommandParamType.INT)};
            case "/set", "/walls" -> new CommandParameter[]{CommandParameter.newType("block",CommandParamType.STRING)};
            case "/replace" -> new CommandParameter[]{CommandParameter.newType("from",CommandParamType.STRING),CommandParameter.newType("to",CommandParamType.STRING)};
            case "/cyl", "/hcyl", "/sphere", "/hsphere" -> new CommandParameter[]{CommandParameter.newType("block",CommandParamType.STRING),CommandParameter.newType("radius",CommandParamType.INT)};
            case "/rotate" -> new CommandParameter[]{CommandParameter.newEnum("axis",new String[]{"y"}),CommandParameter.newType("degrees",CommandParamType.INT)};
            default -> new CommandParameter[0];
        };
        commandParameters.put("default",parameters);
    }

    @Override
    public boolean execute(CommandSender sender, String commandLabel, String[] args) {
        if (!(sender instanceof cn.nukkit.Player player)) {
            sender.sendMessage(Messages.text("text.worldedit.is.only.available.in.game"));
            return false;
        }

        if (!player.hasPermission("we.command")) {
            player.sendMessage(Messages.text("text.you.don.t.have.permission.to.use.worldedit"));
            return false;
        }

        var parameters = commandParameters.get("default");
        long required = java.util.Arrays.stream(parameters).filter(parameter -> !parameter.optional).count();
        boolean rawTail = parameters.length > 0 && parameters[parameters.length - 1].type == CommandParamType.RAWTEXT
                && parameters[parameters.length - 1].enumData == null;
        if (args.length < required || (!rawTail && args.length > parameters.length)) {
            sender.sendMessage(Messages.text("text.command.usage", syntax()));
            return false;
        }

        try {
            PlayerData wePlayerData = SWorldEdit.get().getWEPlayer(player);
            if (wePlayerData == null) {
                player.sendMessage(Messages.text("text.failed.to.get.worldedit.player.data"));
                return false;
            }

            var tracker=SWorldEdit.get().getWorkTracker();
            if(longRunning()){
                if (tracker != null && (tracker.busy(wePlayerData) || tracker.full() || tracker.hasQueued(wePlayerData))) {
                    var selection = wePlayerData.getSelection();
                    var first = snapshot(selection.getPosOne());
                    var second = snapshot(selection.getPosTwo());
                    var world = player.getLevel();
                    String[] queuedArgs = args.clone();
                    String label = "/" + getName() + (args.length == 0 ? "" : " " + String.join(" ", args));
                    long id = tracker.enqueue(wePlayerData, label,
                            () -> player.isOnline() && player.hasPermission("we.command") && player.getLevel() == world
                                    && worldLoaded(world) && (first == null || worldLoaded(first.level))
                                    && (second == null || worldLoaded(second.level)),
                            () -> {
                                var previousFirst = selection.getPosOne();
                                var previousSecond = selection.getPosTwo();
                                selection.setPosOne(first);
                                selection.setPosTwo(second);
                                try { runWork(player, wePlayerData, queuedArgs); }
                                finally { selection.setPosOne(previousFirst); selection.setPosTwo(previousSecond); }
                            });
                    player.sendMessage(Messages.text("work.queued-command", id, label));
                    return true;
                }
                runWork(player, wePlayerData, args);
            } else {
                this.execute(player, wePlayerData, args);
            }


        } catch (Exception e) {
            player.sendMessage(Messages.text("text.error.executing.command", e.getMessage()));
        }

        return true;
    }

    private void runWork(cn.nukkit.Player player, PlayerData owner, String[] args) {
        owner.getWorkProgress().resetCancellation();
        owner.getWorkProgress().report("work.phase.running", 0, 0);
        execute(player, owner, args);
    }

    private static cn.nukkit.level.Position snapshot(cn.nukkit.level.Position point) {
        return point == null ? null : new cn.nukkit.level.Position(point.x, point.y, point.z, point.level);
    }

    private static boolean worldLoaded(cn.nukkit.level.Level level) {
        return level != null && SWorldEdit.get().getServer().getLevel(level.getId()) == level;
    }

    public String syntax() {
        StringBuilder usage = new StringBuilder("/").append(getName());
        for (var parameter : commandParameters.get("default")) {
            String label = parameter.enumData == null ? parameter.name : String.join("|",parameter.enumData.getValues());
            usage.append(' ').append(parameter.optional ? "[" : "<").append(label).append(parameter.optional ? "]" : ">");
        }
        return usage.toString();
    }

    public void checkForErrors(cn.nukkit.Player player, PlayerData dat) {
        if (dat == null) {
            player.sendMessage(Messages.text("text.player.data.not.found"));
            return;
        }

        if (!dat.hasSelection()) {
            player.sendMessage(Messages.text("text.you.need.to.select.both.positions.first.using"));
            return;
        }

        if (dat.getSelection().getPosOne() == null) {
            player.sendMessage(Messages.text("text.first.position.not.set.use.pos1.to.set"));
            return;
        }

        if (dat.getSelection().getPosTwo() == null) {
            player.sendMessage(Messages.text("text.second.position.not.set.use.pos2.to.set"));
        }
    }

    public abstract void execute(cn.nukkit.Player player, PlayerData wePlayerData, String[] args);

    public boolean longRunning(){
        return java.util.Set.of("/copy","/paste","/undo","/redo","/cut","/set","/replace","/walls","/rotate",
                "/cyl","/hcyl","/sphere","/hsphere","/smooth","/stack","green","/naturalize","/schem").contains(getName());
    }

    protected <T> java.util.concurrent.CompletableFuture<T> track(PlayerData owner,java.util.concurrent.CompletableFuture<T> work){
        var plugin=SWorldEdit.get();
        return plugin==null || plugin.getWorkTracker()==null?work:plugin.getWorkTracker().watch(owner,"/"+getName(),work);
    }
}
