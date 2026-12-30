package leavestest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.GamePacketTypes;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.player.UpdateSuppressionEvent;
import org.leavesmc.leaves.util.UpdateSuppressionException;

/** One-shot exceptions exercise the two wrapper guards without exhausting the stack. */
public final class CompatSuppressionTest extends JavaPlugin implements Listener {
    private static final BlockPos POS = new BlockPos(8, 200, 8);
    private final List<UpdateSuppressionEvent> events = new ArrayList<>();
    private final IllegalArgumentException packetCause = new IllegalArgumentException("packet fixture");
    private final IllegalArgumentException tickCause = new IllegalArgumentException("tick fixture");
    private ServerLevel level;
    private ArmorStand stand;
    private String original;
    private int ticks;
    private int checks;

    @Override public void onEnable() {
        if (!Boolean.getBoolean("carpet.test.suppression") || !Files.isRegularFile(Path.of("suppression-test-only"))) return;
        level = MinecraftServer.getServer().overworld();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::advance, 10, 1);
    }

    @EventHandler public void onSuppression(UpdateSuppressionEvent event) {
        events.add(event);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static Packet<ServerGamePacketListener> throwing(RuntimeException ex) {
        return new Packet<>() {
            @Override public PacketType<? extends Packet<ServerGamePacketListener>> type() {
                return GamePacketTypes.SERVERBOUND_USE_ITEM;
            }

            @Override public void handle(ServerGamePacketListener listener) {
                throw ex;
            }
        };
    }

    private void checkEvent(int index, Material material, Throwable cause) {
        check(events.size() == index + 1, "one callback for each suppression " + index);
        var event = events.get(index);
        check(event.getMaterial() == material && event.getThrowable() == cause, "cause and material");
        var pos = event.getPosition();
        check(pos != null && pos.getWorld() == level.getWorld() && pos.getBlockX() == POS.getX()
            && pos.getBlockY() == POS.getY() && pos.getBlockZ() == POS.getZ(), "position and context");
    }

    private void packet() {
        var errors = new ArrayList<Exception>();
        var player = PhaseTwoPlayer.create(level, "SuppProbe", POS, errors::add);
        try (var processor = new PacketProcessor(Thread.currentThread())) {
            var before = PacketProcessor.getCurrentPacketProcessors();
            long processed = PacketProcessor.getTotalProcessedPackets();
            var suppression = new UpdateSuppressionException(POS, null, Blocks.POWERED_RAIL, null, packetCause);
            processor.scheduleIfPossible(player.connection, throwing(new RuntimeException(suppression)));
            check(processor.executeSinglePacket(), "dispatch wrapper");
            checkEvent(0, Material.POWERED_RAIL, packetCause);
            check(events.getFirst().getPlayer() == player.getBukkitEntity(), "packet supplied player");
            check(PacketProcessor.getCurrentPacketProcessors().equals(before)
                && PacketProcessor.getTotalProcessedPackets() == processed + 1, "watchdog cleanup");
            var unrelated = new IllegalArgumentException("normal error");
            processor.scheduleIfPossible(player.connection, throwing(unrelated));
            check(errors.isEmpty(), "wrapper already handled");
            check(processor.executeSinglePacket(), "dispatch unrelated error");
            check(errors.equals(List.of(unrelated)), "unrelated error follows normal error path");
            check(events.size() == 1, "no false callback");
        } finally {
            PhaseTwoPlayer.remove(player);
        }
    }

    private void advance() {
        if (ticks++ == 0) {
            original = GeneralCompatConfig.amsUpdateSuppressionCrashFix;
            GeneralCompatConfig.amsUpdateSuppressionCrashFix = "silence";
            level.getWorld().addPluginChunkTicket(0, 0, this);
            packet();
            stand = new ArmorStand(level, 8.5, 200, 8.5) {
                @Override public void checkDespawn() {
                    if (checks++ == 0) {
                        throw new RuntimeException(new UpdateSuppressionException(POS, null, Blocks.REDSTONE_WIRE, null, tickCause));
                    }
                }
            };
            check(level.addFreshEntity(stand), "add tick fixture");
            return;
        }
        check(ticks <= 160, "world tick recovery timeout");
        if (checks < 3) return;
        checkEvent(1, Material.REDSTONE_WIRE, tickCause);
        check(events.get(1).getPlayer() == null && !level.getServer().isIteratingOverLevels, "world context restored");
        stand.discard();
        level.getWorld().removePluginChunkTicket(0, 0, this);
        GeneralCompatConfig.amsUpdateSuppressionCrashFix = original;
        Bukkit.getScheduler().cancelTasks(this);
        getLogger().info("[SUPPRESSION] PASS wrapped packet and world tick, events once, watchdog, unrelated error, subsequent ticks");
    }
}
