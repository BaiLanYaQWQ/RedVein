package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.command.CommandUtils;
import org.leavesmc.leaves.command.RootNode;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.get;

public final class CarpetCompatCommand extends RootNode {
    private static final String PERMISSION = "leaves.command.carpet";
    private static final List<String> SECTIONS = List.of("carpet", "ams", "org", "tis");
    private static final List<String> SUBCOMMANDS = List.of("list", "setDefault", "removeDefault");

    CarpetCompatCommand() {
        super("carpet", PERMISSION);
    }

    @Override
    protected LiteralArgumentBuilder<CommandSourceStack> compile() {
        CommandUtils.registerPermissions(List.of(PERMISSION));
        return command("carpet", true);
    }

    /** Both player command roots edit live values. Menu buttons use an explicit setDefault. */
    public static void registerNamespaced(CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        dispatcher.register(command("carpet:carpet", false));
    }

    private static <S extends CommandSourceStack> LiteralArgumentBuilder<S> command(String name, boolean persist) {
        return LiteralArgumentBuilder.<S>literal(name).requires(source -> canUse(source.getSender()))
            .executes(ctx -> execute(ctx.getSource(), "", persist))
            .then(RequiredArgumentBuilder.<S, String>argument("arguments", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> suggest(builder))
                .executes(ctx -> execute(ctx.getSource(), StringArgumentType.getString(ctx, "arguments"), persist)));
    }

    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder) {
        String input = builder.getRemaining();
        String[] words = input.split(" +", -1);
        var options = new ArrayList<String>();
        if (words.length == 1) {
            options.addAll(SUBCOMMANDS);
            options.addAll(CarpetRuleRegistry.availableNames());
        } else if (words.length == 2 && words[0].equals("list")) {
            options.addAll(List.of("defaults", "modified", "implemented"));
            options.addAll(CarpetRuleMetadata.categories());
            options.addAll(SECTIONS);
        } else if (words.length == 2 && SUBCOMMANDS.contains(words[0])) {
            options.addAll(CarpetRuleRegistry.availableNames());
        } else {
            int index = words[0].equals("setDefault") ? 1 : 0;
            if (words.length == index + 2 && CarpetRuleRegistry.isAvailable(words[index])) {
                options.addAll(CarpetRuleMetadata.options(words[index]));
            }
        }
        var offset = builder.createOffset(builder.getStart() + input.lastIndexOf(' ') + 1);
        return net.minecraft.commands.SharedSuggestionProvider.suggest(options, offset);
    }

    private static boolean canUse(CommandSender sender) {
        if (!sender.hasPermission(PERMISSION)) return false;
        String level = GeneralCompatConfig.carpetCommandPermissionLevel;
        if (!(sender instanceof CraftPlayer player) || level.equals("ops")) return true;
        var handle = player.getHandle();
        return handle.level().getServer().getProfilePermissions(handle.nameAndId()).level().id() >= Integer.parseInt(level);
    }

    private static int execute(CommandSourceStack source, String input, boolean persist) {
        CommandSender sender = source.getSender();
        try {
            // Retain the existing /carpet console behavior and the independent clientCommand policy.
            return run(sender, input, Cause.COMMAND, sender::sendMessage, persist && !(sender instanceof Player), source);
        } catch (IllegalArgumentException e) {
            sender.sendMessage("Carpet: " + e.getMessage());
            return 0;
        }
    }

    public static int run(CommandSender sender, String input, Cause cause, Consumer<String> output) {
        return run(sender, input, cause, output, true);
    }

    /** Leaves menu and carpet:rule edits are persistent. A Carpet client may also set a temporary value. */
    public static int run(CommandSender sender, String input, Cause cause, Consumer<String> output, boolean persist) {
        return run(sender, input, cause, output, persist, null);
    }

    static int runClient(net.minecraft.server.level.ServerPlayer player, String input, Consumer<String> output, boolean persist) {
        return run(player.getBukkitEntity(), input, Cause.PROTOCOL, output, persist, player.createCommandSourceStack());
    }

    private static int run(CommandSender sender, String input, Cause cause, Consumer<String> output, boolean persist,
                           @Nullable CommandSourceStack source) {
        if (!canUse(sender)) throw new IllegalArgumentException("Missing permission: " + PERMISSION);
        if (input.length() > 1152 || input.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid Carpet command");
        }
        var lang = CarpetTranslations.forSender(sender);
        try {
            return dispatch(sender, input, cause, output, lang, persist, source);
        } catch (CarpetTranslations.RuleError error) {
            throw new IllegalArgumentException(error.message(lang), error);
        }
    }

    private static int dispatch(CommandSender sender, String input, Cause cause, Consumer<String> output, CarpetTranslations lang,
                                boolean persist, @Nullable CommandSourceStack source) {
        String[] args = input.strip().split(" +", 2);
        String name = args[0];
        Player viewer = cause == Cause.COMMAND && sender instanceof Player player ? player : null;
        if (name.isEmpty() || name.equals("list")) {
            String filter = args.length == 2 ? args[1] : "";
            int page = 1;
            int split = filter.lastIndexOf(' ');
            String last = filter.substring(split + 1);
            if (last.matches("[0-9]{1,6}")) {
                page = Math.max(1, Integer.parseInt(last));
                filter = split < 0 ? "" : filter.substring(0, split).strip();
            }
            boolean home = name.isEmpty() || filter.equals("modified");
            boolean defaults = filter.equals("defaults");
            String section = filter.toLowerCase(Locale.ROOT);
            boolean category = CarpetRuleMetadata.categories().contains(filter);
            var matches = new ArrayList<String>();
            for (String key : CarpetRuleRegistry.availableNames()) {
                var binding = get(key);
                Object value = defaults ? CarpetConfigLifecycle.savedValue(key) : binding.value();
                if (home || defaults) {
                    if (value.equals(binding.defaultValue())) continue;
                } else if (section.equals("implemented")) {
                    if (!CarpetRuleRegistry.implemented(key)) continue;
                } else if (!filter.isEmpty()) {
                    var metadata = CarpetRuleMetadata.get(key);
                    boolean match = SECTIONS.contains(section) ? binding.section().equals(section)
                        : category ? metadata.categories().contains(filter) : metadata.matches(filter, lang);
                    if (!match) continue;
                }
                matches.add(key);
                if (viewer == null) output.accept(key + " = " + format(value) + (CarpetRuleChanges.readOnly(key, source) ? " [" + lang.tr("menu.readOnly") + "]" : ""));
            }
            if (viewer != null) new CarpetMenu(viewer, lang, source).list(matches, filter, page, home);
            else output.accept("RedVein Carpet: " + lang.tr("menu.summary", matches.size()));
            return matches.size();
        }
        if (name.equals("setDefault")) {
            persist = true;
            if (args.length == 1 || !args[1].contains(" ")) throw new IllegalArgumentException("setDefault <rule> <value>");
            args = args[1].split(" +", 2);
            name = args[0];
        } else if (name.equals("removeDefault")) {
            if (args.length == 1) throw new IllegalArgumentException("removeDefault <rule>");
            return change(viewer, args[1], null, cause, output, lang, true, source);
        }
        if (args.length == 2) {
            return change(viewer, name, args[1], cause, output, lang, persist, source);
        }
        CarpetRuleRegistry.requireAvailable(name);
        if (viewer != null) {
            new CarpetMenu(viewer, lang, source).details(name);
        } else {
            var binding = get(name);
            output.accept(name + " = " + format(binding.value()) + " (" + lang.tr("menu.default") + ": " + format(binding.defaultValue())
                + ", " + lang.tr("menu.saved") + ": " + format(CarpetConfigLifecycle.savedValue(name)) + ")");
            if (!lang.description(name).isBlank()) output.accept(lang.description(name));
            lang.extra(name, output);
            var options = CarpetRuleMetadata.options(name);
            if (!options.isEmpty()) output.accept(lang.tr("menu.options") + ": " + String.join(", ", options));
            output.accept(CarpetConfigHooks.SHARED.containsKey(name) ? LeavesConfig.configFileName() + ": settings." + CarpetConfigHooks.SHARED.get(name)
                : CarpetRuleChanges.readOnly(name, source) ? lang.tr("menu.readOnly") : "carpet/general.yml: " + binding.path()
                + (binding.restart() ? " (" + lang.tr("menu.restart") + ")" : "")
                + " [" + lang.tr(CarpetRuleRegistry.support(name).message) + "]");
        }
        return 1;
    }

    private static int change(Player viewer, String name, String value, Cause cause, Consumer<String> output, CarpetTranslations lang,
                              boolean persist, @Nullable CommandSourceStack source) {
        if (name.equals("ultraSecretSetting") && "mixin_audit".equalsIgnoreCase(value)) {
            return org.leavesmc.leaves.carpet.tis.TisDebugSettings.audit(viewer == null ? output : viewer::sendMessage) ? 1 : 0;
        }
        // AMS tests the flag after applying a normal edit, including a change to the flag itself.
        // Decide up front so ACE checks still see the final persistence mode before any mutation.
        if (!persist) {
            persist = name.equals("carpetAlwaysSetDefault") ? Boolean.parseBoolean(value)
                : GeneralCompatConfig.carpetAlwaysSetDefault;
        }
        if (viewer != null && !persist && CarpetRuleRegistry.isAvailable(name) && get(name).restart()) {
            // Restart-only switches cannot be previewed. Validate the input and offer the same
            // explicit save command without writing a pending value behind the player's back.
            new CarpetMenu(viewer, lang, source).confirm(name, get(name).parse(value), false);
            return 1;
        }
        String message = CarpetRuleChanges.change(name, value, cause, lang, persist, source);
        if (viewer == null || name.equals("microTimingDyeMarker") && "clear".equals(value)) output.accept(message);
        // Resolve again after the mutation so changing language also translates the confirmation.
        else new CarpetMenu(viewer, source).confirm(name, persist ? CarpetConfigLifecycle.savedValue(name) : get(name).value(), persist);
        return 1;
    }
}
