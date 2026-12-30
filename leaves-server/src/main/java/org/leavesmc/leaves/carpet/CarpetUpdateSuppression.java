// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;
import org.leavesmc.leaves.util.UpdateSuppressionException;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** AMS custom suppressor and the shared Leaves, AMS and TIS crash guard. */
public final class CarpetUpdateSuppression {
    private static final String FORCE = "amsUpdateSuppressionCrashFixForceMode";
    private static MinecraftServer loadedServer;
    private static boolean forceMode;
    private static boolean unreadableFile;

    private CarpetUpdateSuppression() {}

    public static boolean guarded() {
        return LeavesConfig.modify.updateSuppressionCrashFix || GeneralCompatConfig.yeetUpdateSuppressionCrash
            || !"false".equals(GeneralCompatConfig.amsUpdateSuppressionCrashFix);
    }

    public static boolean ignoreUpwards() {
        // The TIS trapdoor rule only changes dust survival and wire connections.
        return ignoreDiodeSupportUpdate() || GeneralCompatConfig.dustTrapdoorReintroduced;
    }

    public static boolean ignoreDiodeSupportUpdate() {
        return LeavesConfig.modify.oldMC.updater.redstoneIgnoreUpwardsUpdate || GeneralCompatConfig.simpleUpdateSkipper;
    }

    public static Component lockedMessage(ServerPlayer player) {
        return Component.literal(CarpetTranslations.forSender(player.getBukkitEntity()).tr("suppression.locked"));
    }

    public static Component warning(ServerPlayer recipient, String type, @Nullable Block source, @Nullable BlockPos pos,
                                    @Nullable Level level, @Nullable ServerPlayer player) {
        var language = CarpetTranslations.forSender(recipient.getBukkitEntity());
        String cause = switch (type) {
            case "SOE", "CCE", "IAE", "IllegalStateException", "OutOfMemoryError", "Suppression" -> language.tr("suppression.cause." + type);
            default -> type;
        };
        var text = Component.literal(language.tr("suppression.triggered", cause)).withStyle(ChatFormatting.YELLOW);
        if (source != null) {
            // The common redstone sources also follow a forced server language. Other blocks
            // use their native client translations, with the diagnostic ID available on hover.
            MutableComponent name = source == Blocks.POWERED_RAIL ? Component.literal(language.tr("suppression.rail"))
                : source == Blocks.REDSTONE_WIRE ? Component.literal(language.tr("suppression.wire")) : source.getName();
            text.append(" · ").append(detail(name, source.defaultBlockState().getBukkitMaterial().name()));
        }
        if (pos != null) text.append(" · [x:" + pos.getX() + ", y:" + pos.getY() + ", z:" + pos.getZ() + "]");
        if (level != null) {
            var dimension = level.dimension();
            String id = dimension.identifier().toString();
            String name = dimension == Level.OVERWORLD ? language.tr("suppression.overworld")
                : dimension == Level.NETHER ? language.tr("suppression.nether")
                : dimension == Level.END ? language.tr("suppression.end") : id;
            text.append(" · ").append(detail(Component.literal(name), id));
        }
        if (player != null) {
            String key = player instanceof ServerBot ? "suppression.bot" : "suppression.player";
            text.append(" · ").append(language.tr(key, player.displayName));
        }
        return text;
    }

    private static Component detail(MutableComponent label, String id) {
        return label.withStyle(style -> style.withHoverEvent(new HoverEvent.ShowText(Component.literal(id))));
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(FORCE)
            .requires(source -> Commands.LEVEL_GAMEMASTERS.check(source.permissions()))
            .then(Commands.argument("mode", BoolArgumentType.bool()).executes(context -> {
                var source = context.getSource();
                var server = source.getServer();
                boolean enabled = BoolArgumentType.getBool(context, "mode");
                var language = CarpetTranslations.forSender(source.getBukkitSender());
                load(server);
                if (unreadableFile) {
                    source.sendFailure(Component.literal(language.tr("suppression.readFailure")));
                    return 0;
                }
                try {
                    save(server, enabled);
                } catch (IOException failure) {
                    com.mojang.logging.LogUtils.getLogger().error("Cannot save AMS suppression force mode", failure);
                    source.sendFailure(Component.literal(language.tr("suppression.writeFailure")));
                    return 0;
                }
                forceMode = enabled;
                applyForceMode();
                source.sendSuccess(() -> Component.literal(language.tr(enabled ? "suppression.force" : "suppression.lazy")), false);
                return 1;
            })));
    }

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("carpetamsaddition").resolve(FORCE + ".json");
    }

    private static void save(MinecraftServer server, boolean enabled) throws IOException {
        Path target = file(server);
        Files.createDirectories(target.getParent());
        Path pending = Files.createTempFile(target.getParent(), FORCE, ".tmp");
        try {
            Files.writeString(pending, "{\"" + FORCE + "\":" + enabled + "}\n");
            try {
                Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static void load(MinecraftServer server) {
        if (loadedServer == server) return;
        reset();
        loadedServer = server;
        Path file = file(server);
        if (Files.notExists(file)) return;
        try {
            var value = JsonParser.parseString(Files.readString(file)).getAsJsonObject().get(FORCE);
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("Missing AMS force mode flag");
            }
            forceMode = value.getAsBoolean();
        } catch (IOException | RuntimeException failure) {
            unreadableFile = true;
            com.mojang.logging.LogUtils.getLogger().error("Cannot load AMS suppression force mode", failure);
        }
    }

    public static void tick(MinecraftServer server) {
        load(server);
        applyForceMode();
    }

    public static void reset() {
        loadedServer = null;
        forceMode = false;
        unreadableFile = false;
    }

    private static void applyForceMode() {
        if (forceMode && !"none".equals(GeneralCompatConfig.customBlockUpdateSuppressor)
                && !"true".equals(GeneralCompatConfig.amsUpdateSuppressionCrashFix)) {
            // Keep the runtime rule, observers and connected Carpet clients in sync.
            CarpetRuleChanges.change("amsUpdateSuppressionCrashFix", "true", Cause.CONFIGURATION,
                CarpetTranslations.forSender(null), false);
        }
    }

    public static void neighborChanged(BlockState state, Level level, BlockPos pos, Block source) {
        String selected = GeneralCompatConfig.customBlockUpdateSuppressor;
        if ("none".equals(selected) || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals(selected)) return;
        applyForceMode();
        var failure = new Suppression();
        if (guarded()) throw new UpdateSuppressionException(pos.immutable(), level, source, null, failure);
        throw failure;
    }

    private static final class Suppression extends RuntimeException {
        private Suppression() {
            super("AMS Throwable Suppression", null, false, false);
        }
    }
}
