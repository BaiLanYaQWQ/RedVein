package org.leavesmc.leaves.protocol.servux.litematics;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.bukkit.scheduler.BukkitRunnable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetTranslations;
import org.leavesmc.leaves.plugin.MinecraftInternalPlugin;
import org.leavesmc.leaves.protocol.servux.ServuxProtocol;
import org.leavesmc.leaves.protocol.servux.litematics.placement.SchematicPlacement;
import org.leavesmc.leaves.protocol.servux.litematics.utils.ReplaceBehavior;
import org.leavesmc.leaves.protocol.servux.litematics.utils.SchematicPlacingUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Run on the main thread, one affected chunk at a time. Never carry a paste into a new world or login. */
final class ServuxPasteTask extends BukkitRunnable {
    private static final Map<UUID, ServuxPasteTask> active = new HashMap<>();
    private final ServerPlayer player;
    private final ServerLevel world;
    private final SchematicPlacement placement;
    private final ReplaceBehavior replace;
    private final List<ChunkPos> chunks;
    private final long start = System.nanoTime();
    private int next;

    private ServuxPasteTask(ServerPlayer player, CompoundTag tags) {
        this.player = player;
        this.world = player.level();
        this.placement = SchematicPlacement.createFromNbt(tags);
        this.replace = ReplaceBehavior.fromStringStatic(tags.getStringOr("ReplaceMode", ReplaceBehavior.NONE.name()));
        this.chunks = placement.chunks(world);
    }

    static void start(ServerPlayer player, CompoundTag tags) {
        if (active.containsKey(player.getUUID())) {
            message(player, "busy", NamedTextColor.RED);
            return;
        }
        ServuxPasteTask task = new ServuxPasteTask(player, tags);
        if (task.chunks.isEmpty()) {
            ServuxLitematicsProtocol.sendPasteStatus(player, task.placement.getName(), 0, null);
            message(player, "empty", NamedTextColor.YELLOW);
            return;
        }
        int interval = Math.clamp(tags.getIntOr("Interval", 1), 1, 20);
        task.runTaskTimer(MinecraftInternalPlugin.INSTANCE, 1, interval);
        active.put(player.getUUID(), task);
        task.progress();
    }

    static void stop(ServerPlayer player) {
        ServuxPasteTask task = active.get(player.getUUID());
        if (task != null && task.player == player) task.finish("cancelled");
    }

    static void message(ServerPlayer player, String key, NamedTextColor color, Object... args) {
        var recipient = player.getBukkitEntity();
        recipient.sendActionBar(Component.text(CarpetTranslations.servux(recipient, key, args), color));
    }

    private void progress() {
        ServuxLitematicsProtocol.sendPasteStatus(player, placement.getName(), chunks.size() - next, chunks.get(next));
    }

    private void finish(String key) {
        if (!active.remove(player.getUUID(), this)) return;
        cancel();
        if (player.hasDisconnected() || player.connection.player != player) return;
        ServuxLitematicsProtocol.sendPasteStatus(player, placement.getName(), 0, null);
        if ("done".equals(key)) {
            message(player, key, NamedTextColor.GREEN, placement.getName(), (System.nanoTime() - start) / 1_000_000);
        } else {
            message(player, key, NamedTextColor.RED);
        }
    }

    @Override
    public void run() {
        if (player.hasDisconnected() || player.connection.player != player || player.isRemoved() || player.level() != world
            || !LeavesConfig.protocol.servux.litematics.enable || !player.isCreative() || !ServuxLitematicsProtocol.hasPermission(player)) {
            finish("cancelled");
            return;
        }
        try {
            SchematicPlacingUtils.placeToWorldWithinChunk(world, chunks.get(next), placement, replace, false);
        } catch (RuntimeException ex) {
            finish("failed");
            ServuxProtocol.LOGGER.warn("Servux paste stopped at chunk {} for {}", chunks.get(next), player.getScoreboardName(), ex);
            return;
        }
        if (++next == chunks.size()) finish("done");
        else if (next % 10 == 0) progress();
    }
}
