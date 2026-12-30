package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.script.Context;
import org.leavesmc.leaves.carpet.script.LeavesScriptHost;
import org.leavesmc.leaves.carpet.script.value.NumericValue;
import org.leavesmc.leaves.carpet.script.value.StringValue;
import org.leavesmc.leaves.carpet.script.value.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Keep the original restricted command tree available alongside the opt-in protocol. */
public final class CarpetScriptCommand {
    // DedicatedServer loads the server config after constructing the first command tree.
    // Do not hold on to dispatchers replaced by a data pack reload.
    private static final Map<CommandDispatcher<CommandSourceStack>, CommandBuildContext> TREES = new WeakHashMap<>();
    private static volatile boolean full;
    private final Map<String, LeavesScriptHost> apps = new TreeMap<>();
    private final LeavesScriptHost global = new LeavesScriptHost(null);

    private static boolean enabled(CommandSourceStack source) {
        return CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandScript);
    }

    // Do not allow lowering ACE to delegate code execution to non-operators or command blocks.
    private static boolean trusted(CommandSourceStack source) {
        return enabled(source) && Commands.LEVEL_GAMEMASTERS.check(source.permissions())
            && CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandScriptACE)
            && (source.source instanceof MinecraftServer || source.getEntity() instanceof ServerPlayer player && source.source == player.commandSource());
    }

    public static boolean fullEnabled() {
        return full && LeavesConfig.protocol.leavesCarpetSupport;
    }

    public static boolean canExecuteFull(CommandSourceStack source) {
        if (!fullEnabled() || !enabled(source)) return false;
        if (!Commands.LEVEL_GAMEMASTERS.check(source.permissions())
                || !CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandScriptACE)) return false;
        if (source.source instanceof MinecraftServer) return true;
        if (!(source.getEntity() instanceof ServerPlayer player)) return false;
        return source.source == player.commandSource()
            || source.source instanceof CarpetClientCommandResult result && result.player() == player;
    }

    public static synchronized void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        TREES.put(dispatcher, context);
        new CarpetScriptCommand().install(dispatcher);
        if (fullEnabled()) installFull(dispatcher, context);
    }

    public static synchronized void refresh() {
        boolean next = LeavesConfig.protocol.leavesCarpetSupport && LeavesConfig.protocol.fullScarpet;
        if (next == full) return;
        full = next;
        if (!full) carpet.script.external.ScarpetRuntime.disable(MinecraftServer.getServer());
        TREES.forEach((dispatcher, context) -> {
            var replacement = new CommandDispatcher<CommandSourceStack>();
            new CarpetScriptCommand().install(replacement);
            if (full) installFull(replacement, context);
            var tree = replacement.getRoot().getChild("script");
            for (var label : List.of("script", "minecraft:script")) {
                var installed = dispatcher.getRoot().getChild(label);
                if (installed == null || installed.getRedirect() != null) continue;
                List.copyOf(installed.getChildren()).forEach(child -> installed.removeCommand(child.getName()));
                tree.getChildren().forEach(installed::addChild);
            }
        });
    }

    private static void installFull(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context) {
        CommandDispatcher<CommandSourceStack> nativeTree = new CommandDispatcher<>();
        carpet.script.ScriptCommand.register(nativeTree, context);
        var root = dispatcher.getRoot().getChild("script");
        List.copyOf(root.getChildren()).forEach(child -> root.removeCommand(child.getName()));
        for (var entry : nativeTree.getRoot().getChild("script").getChildren()) {
            var command = entry.createBuilder().requires(source -> canExecuteFull(source) && entry.canUse(source));
            entry.getChildren().forEach(command::then);
            root.addChild(command.build());
        }
        root.addChild(literal("list").executes(ctx -> {
            var modules = carpet.script.external.ScarpetRuntime.of(ctx.getSource().getServer()).loadedApps();
            return message(ctx.getSource(), "script.apps", modules.isEmpty()
                    ? translations(ctx.getSource()).tr("script.empty") : String.join(", ", modules));
        }).build());
        var load = root.getChild("load");
        var alias = literal("load_app").requires(CarpetScriptCommand::canExecuteFull);
        load.getChildren().forEach(alias::then);
        root.addChild(alias.build());
    }

    private void install(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = literal("script").requires(CarpetScriptCommand::enabled).executes(ctx -> message(ctx.getSource(), "script.usage"));
        root.then(literal("list").executes(ctx -> message(ctx.getSource(), "script.apps", apps.isEmpty()
            ? translations(ctx.getSource()).tr("script.empty") : String.join(", ", apps.keySet()))));
        for (String alias : List.of("load", "load_app")) {
            root.then(literal(alias).requires(CarpetScriptCommand::trusted).then(argument("app", StringArgumentType.word())
                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(LeavesScriptHost.availableApps(ctx.getSource()), b))
                .executes(ctx -> guarded(ctx.getSource(), () -> load(ctx.getSource(), getString(ctx, "app"))))));
        }
        root.then(literal("unload").requires(CarpetScriptCommand::trusted).then(argument("app", StringArgumentType.word())
            .suggests((ctx, b) -> SharedSuggestionProvider.suggest(apps.keySet(), b))
            .executes(ctx -> guarded(ctx.getSource(), () -> {
                String app = getString(ctx, "app");
                return apps.remove(app) == null ? fail(ctx.getSource(), "script.noApp", app) : message(ctx.getSource(), "script.unloaded", app);
            }))));
        actions(root, false);
        var app = argument("app", StringArgumentType.word()).suggests((ctx, b) -> SharedSuggestionProvider.suggest(apps.keySet(), b));
        actions(app, true);
        root.then(literal("in").requires(CarpetScriptCommand::trusted).then(app));
        dispatcher.register(root);
    }

    private void actions(ArgumentBuilder<CommandSourceStack, ?> parent, boolean named) {
        parent.then(literal("run").requires(CarpetScriptCommand::trusted).then(argument("code", StringArgumentType.greedyString())
            .executes(ctx -> evaluate(ctx, named, false, ""))));
        parent.then(literal("invoke").requires(CarpetScriptCommand::trusted).then(argument("function", StringArgumentType.word())
            .suggests((ctx, b) -> {
                var host = named ? apps.get(getString(ctx, "app")) : global;
                return host == null ? b.buildFuture() : SharedSuggestionProvider.suggest(host.globalFunctionNames(host.main, n -> !n.startsWith("_")), b);
            }).executes(ctx -> evaluate(ctx, named, true, ""))
            .then(argument("args", StringArgumentType.greedyString()).executes(ctx -> evaluate(ctx, named, true, getString(ctx, "args"))))));
    }

    private int load(CommandSourceStack source, String name) {
        if (!apps.containsKey(name) && apps.size() >= 32) return fail(source, "script.tooMany");
        var next = LeavesScriptHost.load(name);
        if (next == null) return fail(source, "script.notFound", name);
        apps.put(name, next); // replace only after all top-level code and imports succeeded
        return message(source, "script.loaded", name);
    }

    private int evaluate(CommandContext<CommandSourceStack> ctx, boolean named, boolean invoke, String arguments) {
        var source = ctx.getSource();
        return guarded(source, () -> {
            var host = named ? apps.get(getString(ctx, "app")) : global;
            if (host == null) return fail(source, "script.noApp", getString(ctx, "app"));
            Value value;
            if (invoke) {
                String name = getString(ctx, "function");
                var function = host.getFunction(name);
                if (name.startsWith("_") || function == null) return fail(source, "script.noFunction", name);
                Context frame = host.context();
                value = function.callInContext(frame, Context.NONE, parameters(arguments)).evalValue(frame);
            } else {
                value = host.run(getString(ctx, "code"));
            }
            String result = LeavesScriptHost.display(value.getPrettyString());
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        });
    }

    // Arguments are data, never interpolated into a second expression.
    private static List<Value> parameters(String input) {
        var reader = new StringReader(input);
        List<Value> result = new ArrayList<>();
        while (reader.canRead()) {
            reader.skipWhitespace();
            if (!reader.canRead()) break;
            if (StringReader.isQuotedStringStart(reader.peek())) {
                try {
                    result.add(StringValue.of(reader.readQuotedString()));
                } catch (CommandSyntaxException ex) {
                    throw new IllegalArgumentException(ex.getMessage());
                }
            } else {
                int start = reader.getCursor();
                while (reader.canRead() && !Character.isWhitespace(reader.peek())) reader.skip();
                String token = input.substring(start, reader.getCursor());
                try {
                    result.add(NumericValue.of(Double.parseDouble(token)));
                } catch (NumberFormatException ignored) {
                    result.add(StringValue.of(token));
                }
            }
        }
        return result;
    }

    private static int guarded(CommandSourceStack source, Supplier<Integer> task) {
        if (!trusted(source)) return 0;
        try {
            return LeavesScriptHost.execute(source, task);
        } catch (RuntimeException | StackOverflowError error) {
            String detail = error.getMessage();
            return fail(source, "script.error", LeavesScriptHost.display(detail == null ? error.getClass().getSimpleName() : detail));
        }
    }

    private static CarpetTranslations translations(CommandSourceStack source) {
        return CarpetTranslations.forSender(source.getBukkitSender());
    }

    private static int message(CommandSourceStack source, String key, Object... args) {
        source.sendSuccess(() -> Component.literal(translations(source).tr(key, args)), false);
        return 1;
    }

    private static int fail(CommandSourceStack source, String key, Object... args) {
        source.sendFailure(Component.literal(translations(source).tr(key, args)));
        return 0;
    }
}
