package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.commands.arguments.GameModeArgument;
import net.minecraft.commands.arguments.coordinates.RotationArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.bot.CarpetBotIdentity;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction;
import org.leavesmc.leaves.bot.agent.actions.ServerDropAction;
import org.leavesmc.leaves.bot.agent.actions.ServerJumpAction;
import org.leavesmc.leaves.bot.agent.actions.ServerMountAction;
import org.leavesmc.leaves.bot.agent.actions.ServerMoveAction;
import org.leavesmc.leaves.bot.agent.actions.ServerSwapAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;
import org.leavesmc.leaves.carpet.ams.AmsTranslations;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisPossessionCommand;
import org.leavesmc.leaves.entity.bot.action.MoveAction.MoveDirection;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Carpet bots, authenticated real-player actions and Org inventory permissions use separate access checks. */
public final class CarpetPlayerCommand {
    private static final Set<String> RESOLVING = new HashSet<>();
    private static final List<String> EXAMPLES = List.of("Steve", "Alex");
    private static final Pattern NAME_FRAGMENT = Pattern.compile("[A-Za-z0-9_]{1,16}");

    private CarpetPlayerCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var target = argument("player", StringArgumentType.word())
            .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(suggestions(ctx.getSource()), builder))
            .then(spawnCommand())
            .then(literal("shadow").requires(CarpetPlayerCommand::canUseNative)
                .executes(ctx -> dispatch(ctx, "shadow", null, player -> CarpetFakeShadow.start(ctx.getSource(), player))))
            .then(literal("attach").requires(source -> canUseNative(source) && TisPossessionCommand.enabled(source)
                && (source.getPlayer() == null || canUseNative(source.getPlayer().createCommandSourceStack())))
                .executes(TisPossessionCommand::attach))
            .then(literal("respawn").requires(CarpetPlayerCommand::canUseNative)
                .executes(ctx -> dispatch(ctx, "respawn", null, player -> CarpetAmsPlayerActions.immediate(ctx, "respawn", player))))
            .then(literal("kill").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> control(ctx, "kill", bot -> BotList.INSTANCE.removeBot(bot,
                BotRemoveEvent.RemoveReason.COMMAND, ctx.getSource().getBukkitSender(), true, false))))
            .then(literal("stop").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "stop", ServerBot::stopCarpetActions)))
            .then(literal("hotbar").requires(CarpetPlayerCommand::canUseNative).then(argument("slot", IntegerArgumentType.integer(1, 9))
                .executes(ctx -> perform(ctx, "hotbar", bot -> bot.selectCarpetSlot(IntegerArgumentType.getInteger(ctx, "slot") - 1)))))
            .then(literal("mount").requires(CarpetPlayerCommand::canUseNative)
                .executes(ctx -> schedule(ctx, "mount", new ServerMountAction(), 1, 0, 1))
                .then(literal("anything").executes(ctx -> schedule(ctx, "mount anything", new ServerMountAction(true), 1, 0, 1))))
            .then(literal("dismount").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "dismount", ServerBot::stopRiding)))
            .then(literal("wakeUp").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "wakeUp", bot -> {
                if (bot.isSleeping()) bot.stopSleepInBed(false, true);
            })))
            .then(literal("sneak").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "sneak", bot -> {
                bot.setSprinting(false);
                bot.setShiftKeyDown(true);
            })))
            .then(literal("unsneak").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "unsneak", bot -> bot.setShiftKeyDown(false))))
            .then(literal("sprint").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "sprint", bot -> {
                bot.setShiftKeyDown(false);
                bot.setSprinting(true);
            })))
            .then(literal("unsprint").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "unsprint", bot -> bot.setSprinting(false))))
            .then(look()).then(turn());
        var move = literal("move").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> perform(ctx, "move", ServerBot::stopCarpetMovement));
        for (MoveDirection direction : MoveDirection.values()) {
            move.then(literal(direction.name).executes(ctx -> {
                var action = new ServerMoveAction();
                action.setDirection(direction);
                return schedule(ctx, "move " + direction.name, action, -1, 0, 1);
            }));
        }
        target.then(move);
        for (String name : List.of("attack", "use", "mine", "jump", "swapHands", "drop", "dropStack")) {
            target.then(timedAction(name));
        }
        for (String close : List.of("esc", "closeScreen")) {
            target.then(literal(close).requires(source -> GeneralCompatConfig.playerCommandCloseScreen)
                .executes(ctx -> control(ctx, close, bot -> { bot.closeContainer(); return true; })));
        }
        for (String inventory : List.of("inventory", "enderChest", "enderchest")) {
            target.then(literal(inventory).requires(CarpetPlayerCommand::canOpenInventory)
                .executes(ctx -> {
                    String name = StringArgumentType.getString(ctx, "player");
                    return CarpetFakeMenus.command(ctx.getSource(), name, !inventory.equals("inventory"))
                        ? 1 : fail(ctx.getSource(), "player.noAccess", name);
                }));
        }
        target.then(literal("teleport").requires(CarpetPlayerCommand::canTeleport).executes(ctx -> {
            var viewer = ctx.getSource().getPlayerOrException();
            return control(ctx, "teleport", bot -> {
                var location = viewer.getBukkitEntity().getLocation();
                location.setWorld(bot.level().getWorld()); // Org retains the fake player's dimension.
                var block = BlockPos.containing(viewer.position());
                if (!bot.level().isInWorldBounds(block) || !bot.level().getWorldBorder().isWithinBounds(block)
                        || !bot.getBukkitEntity().teleport(location, PlayerTeleportEvent.TeleportCause.COMMAND)) return false;
                bot.level().broadcastEntityEvent(bot, EntityEvent.TELEPORT);
                bot.level().playSound(null, bot.getX(), bot.getY(), bot.getZ(), SoundEvents.PLAYER_TELEPORT, bot.getSoundSource(), 1F, 1F);
                bot.resetFallDistance();
                return true;
            });
        }));
        target.then(literal("mannequin").requires(CarpetPlayerCommand::canSummonMannequin).executes(ctx -> {
            var viewer = ctx.getSource().getPlayerOrException();
            String name = StringArgumentType.getString(ctx, "player");
            if (!NAME_FRAGMENT.matcher(name).matches()) return fail(ctx.getSource(), "player.unavailable");
            var mannequin = new Mannequin(EntityTypes.MANNEQUIN, viewer.level());
            mannequin.setProfile(ResolvableProfile.createUnresolved(name));
            mannequin.snapTo(viewer.position(), viewer.getYRot(), viewer.getXRot());
            return viewer.level().addFreshEntity(mannequin) ? 1 : fail(ctx.getSource(), "player.cancelled");
        }));
        dispatcher.register(literal("player")
            .requires(source -> canUseNative(source) || canOpenInventory(source) || canTeleport(source)
                || canSummonMannequin(source) || GeneralCompatConfig.playerCommandCloseScreen)
            .executes(ctx -> usage(ctx.getSource()))
            .then(literal("list").requires(CarpetPlayerCommand::canUseNative).executes(ctx -> {
                List<String> bots = names(ctx.getSource());
                ctx.getSource().sendSuccess(() -> Component.literal("Carpet (" + bots.size() + ") " + String.join(", ", bots)), false);
                if (bots.isEmpty()) usage(ctx.getSource());
                return bots.size();
            })).then(target));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> timedAction(String name) {
        var action = literal(name).requires(CarpetPlayerCommand::canUseNative)
            .executes(ctx -> schedule(ctx, name, action(name), 1, 0, 1))
            .then(literal("once").executes(ctx -> schedule(ctx, name, action(name), 1, 0, 1)))
            .then(literal("continuous").executes(ctx -> schedule(ctx, name, action(name), -1, 0, 1, true)))
            .then(literal("interval").then(argument("ticks", IntegerArgumentType.integer(1)).executes(ctx -> {
                int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
                return schedule(ctx, name, action(name), -1, ticks - 1, ticks);
            })))
            .then(literal("perTick").requires(source -> CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerActionPerTick))
                .then(argument("perTick", IntegerArgumentType.integer(1, 64)).executes(ctx -> {
                    AbstractBotAction<?> repeated = action(name);
                    repeated.setCarpetPerTick(IntegerArgumentType.getInteger(ctx, "perTick"));
                    return schedule(ctx, name, repeated, -1, 0, 1);
                })))
            .then(literal("after").then(argument("delay", IntegerArgumentType.integer(1))
                .executes(ctx -> schedule(ctx, name, action(name), 1, IntegerArgumentType.getInteger(ctx, "delay"), 1))));
        if (name.equals("drop") || name.equals("dropStack")) {
            action.then(literal("mainhand").executes(ctx -> drop(ctx, name, ServerDropAction.MAIN_HAND)))
                .then(literal("offhand").executes(ctx -> drop(ctx, name, 40)))
                .then(literal("all").executes(ctx -> drop(ctx, name, ServerDropAction.ALL)))
                .then(argument("slot", IntegerArgumentType.integer(0, 40))
                    .executes(ctx -> drop(ctx, name, IntegerArgumentType.getInteger(ctx, "slot"))));
        }
        return action;
    }

    static AbstractBotAction<?> copyAction(String name, int slot) {
        if (name.equals("drop") || name.equals("dropStack")) return new ServerDropAction(slot, name.equals("dropStack"));
        if (name.equals("mount") || name.equals("mount anything")) return new ServerMountAction(name.endsWith("anything"));
        for (MoveDirection direction : MoveDirection.values()) {
            if (name.equals("move " + direction.name)) {
                var move = new ServerMoveAction();
                move.setDirection(direction);
                return move;
            }
        }
        return action(name);
    }

    private static AbstractBotAction<?> action(String name) {
        return switch (name) {
            case "attack" -> new ServerAttackAction();
            case "mine" -> new ServerBreakBlockAction();
            case "use" -> new ServerUseItemAutoAction();
            case "jump" -> new ServerJumpAction();
            case "swapHands" -> new ServerSwapAction();
            case "drop", "dropStack" -> new ServerDropAction(ServerDropAction.MAIN_HAND, name.equals("dropStack"));
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static int drop(CommandContext<CommandSourceStack> ctx, String name, int slot) {
        return schedule(ctx, name, new ServerDropAction(slot, name.equals("dropStack")), 1, 0, 1);
    }

    private static int schedule(CommandContext<CommandSourceStack> ctx, String name, AbstractBotAction<?> action,
                                int count, int delay, int interval) {
        return schedule(ctx, name, action, count, delay, interval, false);
    }

    private static int schedule(CommandContext<CommandSourceStack> ctx, String name, AbstractBotAction<?> action,
                                int count, int delay, int interval, boolean continuous) {
        action.setDoNumber(count);
        action.setStartDelayTick(delay);
        // Leaves stores the number of whole ticks to skip, not the period.
        action.setDoIntervalTick(interval - 1);
        action.setCarpetContinuous(continuous);
        return dispatch(ctx, name, bot -> bot.scheduleCarpetAction(action, ctx.getSource().getBukkitSender()),
            player -> CarpetAmsPlayerActions.schedule(ctx.getSource(), player, name, count, delay, interval, action.getCarpetPerTick(),
                action instanceof ServerDropAction drop ? drop.getSelectedSlot() : ServerDropAction.MAIN_HAND, continuous));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> look() {
        var look = literal("look").requires(CarpetPlayerCommand::canUseNative);
        for (String direction : List.of("north", "south", "west", "east", "up", "down")) {
            look.then(literal(direction).executes(ctx -> lookPlayer(ctx, "look", bot -> {
                switch (direction) {
                    case "north" -> rotate(bot, 180, 0);
                    case "south" -> rotate(bot, 0, 0);
                    case "east" -> rotate(bot, -90, 0);
                    case "west" -> rotate(bot, 90, 0);
                    case "up" -> rotate(bot, bot.getYRot(), -90);
                    case "down" -> rotate(bot, bot.getYRot(), 90);
                }
            })));
        }
        return look.then(literal("at").then(argument("position", Vec3Argument.vec3()).executes(ctx ->
            lookPlayer(ctx, "look", bot -> bot.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3Argument.getVec3(ctx, "position"))))))
            .then(argument("rotation", RotationArgument.rotation()).executes(ctx -> {
                Vec2 rot = rotation(ctx);
                if (!Float.isFinite(rot.x) || !Float.isFinite(rot.y)) return fail(ctx.getSource(), "player.invalidRotation");
                return lookPlayer(ctx, "look", bot -> rotate(bot, rot.y, rot.x));
            }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> turn() {
        return literal("turn").requires(CarpetPlayerCommand::canUseNative)
            .then(literal("left").executes(ctx -> turn(ctx, -90, 0)))
            .then(literal("right").executes(ctx -> turn(ctx, 90, 0)))
            .then(literal("back").executes(ctx -> turn(ctx, 180, 0)))
            .then(argument("rotation", RotationArgument.rotation()).executes(ctx -> {
                Vec2 delta = RotationArgument.getRotation(ctx, "rotation").getRotation(ctx.getSource().withRotation(Vec2.ZERO));
                return turn(ctx, delta.y, delta.x);
            }));
    }

    private static int turn(CommandContext<CommandSourceStack> ctx, float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return fail(ctx.getSource(), "player.invalidRotation");
        return lookPlayer(ctx, "turn", bot -> rotate(bot, bot.getYRot() + yaw, bot.getXRot() + pitch));
    }

    private static Vec2 rotation(CommandContext<CommandSourceStack> ctx) {
        return RotationArgument.getRotation(ctx, "rotation").getRotation(ctx.getSource());
    }

    private static void rotate(ServerPlayer bot, float yaw, float pitch) {
        if (bot instanceof ServerBot) bot.setRot(Mth.wrapDegrees(yaw), Mth.clamp(pitch, -90, 90));
        else bot.forceSetRotation(Mth.wrapDegrees(yaw), false, Mth.clamp(pitch, -90, 90), false);
        bot.setYHeadRot(bot.getYRot());
    }

    private static boolean canTeleport(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.playerCommandTeleportFakePlayer);
    }

    private static boolean canSummonMannequin(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.playerCommandSummonMannequin);
    }

    private static boolean canOpenInventory(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.playerCommandOpenPlayerInventory);
    }

    private static boolean canUseNative(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, FakePlayerCompatConfig.commandPlayer);
    }

    private static boolean admin(CommandSourceStack source) {
        return Commands.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    private static List<String> names(CommandSourceStack source) {
        return BotList.INSTANCE.bots.stream().filter(bot -> canControl(source, bot)).map(ServerBot::getScoreboardName).toList();
    }

    // Only creation transforms names. All later commands use the stored profile, even after a rule change.
    private static @Nullable String availableSpawnName(String name) {
        String prefix = GeneralCompatConfig.fakePlayerNamePrefix;
        String suffix = GeneralCompatConfig.fakePlayerNameSuffix;
        if (name.equalsIgnoreCase("list") || !NAME_FRAGMENT.matcher(name).matches()
                || !validAffix(prefix) || !validAffix(suffix)) return null;
        String team = GeneralCompatConfig.fancyFakePlayerName;
        if (!"false".equals(team)) {
            if (!NAME_FRAGMENT.matcher(team).matches()) return null;
            String mark = "_" + team;
            if (!name.endsWith(mark) && ("#none".equals(suffix) || !name.endsWith(mark + suffix))) name += mark;
        }
        if (!"#none".equals(prefix) && !name.startsWith(prefix)) name = prefix + name;
        if (!"#none".equals(suffix) && !name.endsWith(suffix)) name += suffix;
        return BotList.INSTANCE.canCreateCarpetBot(name) ? name : null;
    }

    private static boolean validAffix(String value) {
        return "#none".equals(value) || value != null && NAME_FRAGMENT.matcher(value).matches();
    }

    private static List<String> examples() {
        return EXAMPLES.stream().map(CarpetPlayerCommand::availableSpawnName).filter(Objects::nonNull).toList();
    }

    private static List<String> suggestions(CommandSourceStack source) {
        var result = new ArrayList<>(names(source));
        if (canUseNative(source) || canSummonMannequin(source)) result.addAll(examples());
        boolean inventory = admin(source) && canOpenInventory(source)
            && List.of("all_player", "online_player").contains(GeneralCompatConfig.playerCommandOpenPlayerInventoryOption);
        for (var player : source.getServer().getPlayerList().getPlayers()) {
            if (player instanceof ServerBot) continue;
            if (inventory && player != source.getPlayer() || CarpetAmsPlayerActions.allowed(source, player)) result.add(player.getScoreboardName());
        }
        return result.stream().distinct().toList();
    }

    private static int usage(CommandSourceStack source) {
        String name = examples().stream().findFirst().orElse("<name>");
        String example = "/player " + name + " spawn";
        source.sendSuccess(() -> Component.literal(CarpetTranslations.forSender(source.getBukkitSender()).tr("player.spawnHint"))
            .append(Component.literal(example).withStyle(ChatFormatting.GREEN)
                .withStyle(style -> style.withClickEvent(new ClickEvent.SuggestCommand(example))))
            .append("\n/player <name> attack | use | move | stop | kill    /player list"), false);
        return 1;
    }

    private static boolean canControl(CommandSourceStack source, ServerBot bot) {
        return bot != null && bot.isCarpetShadow()
            ? !bot.shadowSuspended() && !source.getServer().getBotList().removingCarpetBot(bot)
                && canUseNative(source) && CarpetAmsPlayerActions.authorized(source, false)
            : canManage(source, bot);
    }

    public static boolean canManage(CommandSourceStack source, ServerBot bot) {
        return bot != null && bot.isCarpetBot() && !bot.isCarpetShadow()
            && !source.getServer().getBotList().removingCarpetBot(bot) && !CarpetFakeShadow.pending(source.getPlayer())
            && (admin(source)
            || bot.gameMode().isSurvival() && source.getBukkitSender() instanceof org.bukkit.entity.Player player
                && player.getUniqueId().equals(bot.createPlayer));
    }

    static boolean remote(CommandSourceStack source) {
        if (admin(source)) return true;
        // The upstream default is true. Preserve Leaves' local-only policy unless the server
        // explicitly delegates remote placement and the TIS permission rule also permits it.
        return source.getBukkitSender() instanceof org.bukkit.entity.Player player
            && player.isPermissionSet("leaves.command.player.remote") && player.hasPermission("leaves.command.player.remote")
            && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.fakePlayerRemoteSpawning);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> spawnCommand() {
        var mode = literal("in").requires(CarpetPlayerCommand::admin)
            .then(argument("gamemode", GameModeArgument.gameMode()).executes(CarpetPlayerCommand::spawn));
        var dimension = literal("in").requires(CarpetPlayerCommand::remote)
            .then(argument("dimension", DimensionArgument.dimension()).executes(CarpetPlayerCommand::spawn).then(mode));
        var facing = literal("facing").then(argument("rotation", RotationArgument.rotation())
            .executes(CarpetPlayerCommand::spawn).then(dimension));
        return literal("spawn").requires(CarpetPlayerCommand::canUseNative).executes(CarpetPlayerCommand::spawn).then(mode)
            .then(literal("at").requires(CarpetPlayerCommand::remote)
                .then(argument("position", Vec3Argument.vec3()).executes(CarpetPlayerCommand::spawn).then(facing)));
    }

    private static boolean hasArgument(CommandContext<CommandSourceStack> ctx, String name) {
        return ctx.getNodes().stream().anyMatch(node -> node.getNode().getName().equals(name));
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return spawn(ctx, null);
    }

    private static int spawn(CommandContext<CommandSourceStack> ctx, @Nullable String verified) throws CommandSyntaxException {
        var source = ctx.getSource();
        var server = source.getServer();
        var sender = source.getPlayer();
        boolean at = hasArgument(ctx, "position");
        boolean dimension = hasArgument(ctx, "dimension");
        boolean explicitMode = hasArgument(ctx, "gamemode");
        boolean privileged = admin(source);
        if (!privileged && ((at || dimension) && !remote(source) || explicitMode || sender == null || sender.getBukkitEntity() != source.getBukkitSender()
                || sender.level() != source.getLevel() || !sender.position().equals(source.getPosition()))) {
            return fail(source, "player.cancelled");
        }
        String rawName = StringArgumentType.getString(ctx, "player");
        String name = availableSpawnName(rawName);
        if (name == null || !CarpetBotIdentity.allowed(source, name)
                || verified != null && !verified.equals(name)) return fail(source, "player.unavailable");
        var level = dimension ? DimensionArgument.getDimension(ctx, "dimension") : source.getLevel();
        Vec3 pos = at ? Vec3Argument.getVec3(ctx, "position") : source.getPosition();
        Vec2 rot = hasArgument(ctx, "rotation") ? rotation(ctx) : source.getRotation();
        var block = BlockPos.containing(pos);
        if (!pos.isFinite() || !level.isInWorldBounds(block) || !level.getWorldBorder().isWithinBounds(block)
                || !Float.isFinite(rot.x) || !Float.isFinite(rot.y)) return fail(source, "player.invalidPosition");

        if (verified == null && !GeneralCompatConfig.fakePlayerUseOfflinePlayerUUID && !GeneralCompatConfig.allowSpawningOfflinePlayers
                && io.papermc.paper.configuration.GlobalConfiguration.get().proxies.isProxyOnlineMode()) {
            var cached = server.services().nameToIdCache().getIfCached(name);
            if (cached == null || cached.id().equals(net.minecraft.core.UUIDUtil.createOfflinePlayerUUID(name))) {
                String key = name.toLowerCase(Locale.ROOT);
                if (!RESOLVING.add(key)) return fail(source, "player.unavailable");
                // Never block the server thread or read the mutable bot list from the profile worker.
                var repository = server.services().profileRepository();
                CompletableFuture.supplyAsync(() -> repository.findProfileByName(name).map(NameAndId::new),
                    net.minecraft.util.Util.nonCriticalIoPool()).whenCompleteAsync((profile, failure) -> {
                    RESOLVING.remove(key);
                    if (server.isStopped() || sender != null && (sender.hasDisconnected() || sender.isRemoved())) return;
                    if (failure != null || profile.isEmpty() || !canUseNative(source) || server.getLevel(level.dimension()) != level
                            || sender != null && !sender.permissions().equals(source.permissions())) {
                        fail(source, "player.unavailable");
                        return;
                    }
                    server.services().nameToIdCache().add(profile.get());
                    try {
                        spawn(ctx, name); // Repeat placement, identity and permission checks after the asynchronous lookup.
                    } catch (CommandSyntaxException error) {
                        fail(source, "player.cancelled");
                    }
                }, server);
                return 1;
            }
        }

        // AMS defaults non-player sources to creative. Only administrators may inherit elevated modes.
        GameType mode = GameType.SURVIVAL;
        boolean flying = false;
        if (privileged) {
            if (sender == null) {
                mode = GameType.CREATIVE;
            } else if (!FakePlayerCompatConfig.fakePlayerDefaultSurvivalMode) {
                mode = sender.gameMode();
                flying = sender.getAbilities().flying;
            }
            if (explicitMode) mode = GameModeArgument.getGameMode(ctx, "gamemode");
        }
        Location location = new Location(level.getWorld(), pos.x, pos.y, pos.z, Mth.wrapDegrees(rot.y), Mth.clamp(rot.x, -90, 90));
        var state = BotCreateState.builder(rawName, location).name(name).creator(source.getBukkitSender())
            .createReason(BotCreateEvent.CreateReason.COMMAND).build();
        var actor = BotList.INSTANCE.createCarpetBot(state, mode, flying);
        if (actor == null) return fail(source, "player.cancelled");
        CarpetBotIdentity.announce(source, actor);
        source.sendSuccess(() -> message(source, "player.spawned", name), true);
        return 1;
    }

    private static int perform(CommandContext<CommandSourceStack> ctx, String action, Consumer<ServerBot> operation) {
        return dispatch(ctx, action, bot -> { operation.accept(bot); return true; },
            player -> CarpetAmsPlayerActions.immediate(ctx, action, player));
    }

    private static int lookPlayer(CommandContext<CommandSourceStack> ctx, String action, Consumer<ServerPlayer> operation) {
        return dispatch(ctx, action, bot -> { operation.accept(bot); return true; }, player -> { operation.accept(player); return true; });
    }

    private static int control(CommandContext<CommandSourceStack> ctx, String action, Predicate<ServerBot> operation) {
        return dispatch(ctx, action, operation, null);
    }

    private static int dispatch(CommandContext<CommandSourceStack> ctx, String action, Predicate<ServerBot> botAction,
                                Predicate<ServerPlayer> playerAction) {
        var source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "player");
        ServerPlayer real = CarpetAmsPlayerActions.find(source, name);
        if (real != null) {
            if (GeneralCompatConfig.realPlayerControlDisabled) {
                source.sendFailure(AmsTranslations.message(source, "rule.realPlayerControlDisabled.blocked"));
                return 0;
            }
            if (playerAction == null || !CarpetAmsPlayerActions.allowed(source, real)) return fail(source, "player.noAccess", name);
            if (!playerAction.test(real)) return fail(source, "player.actionCancelled");
        } else {
            ServerBot bot = BotList.INSTANCE.getBotByName(name);
            if (botAction == null || !canControl(source, bot)) return fail(source, "player.noAccess", name);
            if (!botAction.test(bot)) return fail(source, "player.actionCancelled");
        }
        source.sendSuccess(() -> message(source, "player.action", name, action), false);
        return 1;
    }

    private static Component message(CommandSourceStack source, String key, Object... args) {
        return Component.literal(CarpetTranslations.forSender(source.getBukkitSender()).tr(key, args));
    }

    private static int fail(CommandSourceStack source, String key, Object... args) {
        source.sendFailure(message(source, key, args));
        return 0;
    }
}
