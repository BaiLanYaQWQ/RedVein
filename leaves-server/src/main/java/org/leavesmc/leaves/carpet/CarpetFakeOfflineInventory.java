package org.leavesmc.leaves.carpet;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.DynamicOps;
import net.minecraft.commands.Commands;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.Container;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ArmorSlot;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/** Operator-only offline edits. Commit each transfer before acknowledging it and invalidate on login. */
public final class CarpetFakeOfflineInventory extends ChestMenu {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, CarpetFakeOfflineInventory> OPEN = new ConcurrentHashMap<>();
    private final ServerPlayer viewer;
    private final MinecraftServer server;
    private final NameAndId target;
    private final Path file;
    private final DynamicOps<Tag> ops;
    private final String key;
    private final int capacity;
    private CompoundTag baseline;
    private boolean clicking;
    private boolean closed;
    private boolean finalized;

    private CarpetFakeOfflineInventory(int id, Inventory inventory, NameAndId target, Path file, CompoundTag data, boolean ender) {
        this(id, inventory, target, file, data, ender, ender ? enderSize(data) : 54);
    }

    private static int enderSize(CompoundTag data) {
        if (GeneralCompatConfig.largeEnderChest) return 54;
        for (var tag : data.getListOrEmpty("EnderItems")) {
            if (tag instanceof CompoundTag item && item.getIntOr("Slot", 0) >= 27) return 54;
        }
        return 27;
    }

    private CarpetFakeOfflineInventory(int id, Inventory inventory, NameAndId target, Path file, CompoundTag data, boolean ender, int size) {
        super(size == 27 ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x6, id, inventory, new SimpleContainer(size), size / 9);
        this.viewer = (ServerPlayer) inventory.player;
        this.server = viewer.level().getServer();
        this.target = target;
        this.file = file;
        this.baseline = data;
        this.ops = viewer.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        this.key = ender ? "EnderItems" : "Inventory";
        this.capacity = ender ? size : Inventory.INVENTORY_SIZE;
        try {
            readItems(CarpetOrgOfflineShadows.effective(server, baseline));
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        if (ender) return;
        for (int index = 36; index < 54; index++) {
            Slot old = getSlot(index);
            if (index < 40) {
                var armor = new ArmorSlot(getContainer(), viewer, Inventory.EQUIPMENT_SLOT_MAPPING.get(75 - index),
                        index, old.x, old.y, null) {
                    @Override public void setByPlayer(ItemStack stack, ItemStack previous) { set(stack); }
                };
                armor.index = index;
                slots.set(index, armor);
            } else if (index > 40) {
                slots.set(index, CarpetFakeMenus.locked(old));
            }
        }
    }

    static boolean allowed(ServerPlayer viewer, NameAndId target) {
        if (viewer instanceof org.leavesmc.leaves.bot.ServerBot || !Commands.LEVEL_GAMEMASTERS.check(viewer.permissions()) || viewer.hasDisconnected() || viewer.isRemoved()
                || viewer.isDeadOrDying() || !CarpetCommandPermissions.canUse(viewer.createCommandSourceStack(),
                    GeneralCompatConfig.playerCommandOpenPlayerInventory)) return false;
        String option = GeneralCompatConfig.playerCommandOpenPlayerInventoryOption;
        MinecraftServer server = viewer.level().getServer();
        var players = server.getPlayerList();
        if (!"all_player".equals(option) && !("non_whitelist".equals(option)
                && !players.getWhiteList().isWhiteListed(target) && !players.isOp(target))) return false;
        if (CarpetFakeShadow.busy(target) || target.id().equals(viewer.getUUID()) || players.getPlayer(target.id()) != null) return false;
        // The configuration phase reads saved data before a connection enters PlayerList.
        for (var connection : List.copyOf(server.getConnection().getConnections())) {
            if (connection.isConnected() && connection.getPacketListener() instanceof ServerCommonPacketListenerImpl listener
                    && listener.getOwner() != null && target.id().equals(listener.getOwner().id())) return false;
        }
        return true;
    }

    static boolean open(ServerPlayer viewer, String requested, boolean ender) {
        if (!Commands.LEVEL_GAMEMASTERS.check(viewer.permissions())) return false;
        var server = viewer.level().getServer();
        NameAndId identity;
        try {
            UUID uuid = UUID.fromString(requested);
            if (!uuid.toString().equalsIgnoreCase(requested)) return false;
            identity = new NameAndId(uuid, requested);
        } catch (IllegalArgumentException byName) {
            if (!requested.matches("[a-zA-Z0-9_]{1,16}")) return false;
            identity = server.services().nameToIdCache().getIfCached(requested);
            if (identity == null) {
                if (io.papermc.paper.configuration.GlobalConfiguration.get().proxies.isProxyOnlineMode()) return false;
                identity = NameAndId.createOffline(requested);
            }
        }
        final NameAndId target = identity;
        if (!allowed(viewer, target) || OPEN.containsKey(target.id())) return false;
        var storage = server.getPlayerList().playerIo;
        Path file = storage.getPlayerDir().toPath().resolve(target.id() + ".dat");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            if (!CarpetOrgInventoryData.recover(viewer)) return false;
            synchronized (storage) {
                CarpetOrgInventoryJournal.checkpoint(viewer);
                CarpetOrgInventoryJournal.recover(server, target.id());
            }
            var data = read(file);
            if (!target.id().equals(data.read("UUID", UUIDUtil.CODEC).orElse(null))
                    || NbtUtils.getDataVersion(data) != ca.spottedleaf.dataconverter.minecraft.util.Version.getCurrentVersion()) return false;
            var title = CarpetGcaView.offlineTitle(viewer, target.id(), target.name());
            var opened = viewer.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
                new CarpetFakeOfflineInventory(id, inventory, target, file, data, ender), title));
            if (opened.isEmpty() || !(viewer.containerMenu instanceof CarpetFakeOfflineInventory menu) || !target.equals(menu.target)) return false;
            if (allowed(viewer, target) && OPEN.putIfAbsent(target.id(), menu) == null) return true;
            viewer.closeContainer();
        } catch (Exception failure) {
            LOGGER.warn("Cannot open offline inventory for {}", target.id(), failure);
        }
        return false;
    }

    // PrepareSpawnTask loads both spawn data and the final player. Neither may race a menu commit.
    public static void beforeLogin(MinecraftServer server, NameAndId profile) {
        CarpetFakeShadow.beforeLogin(server, profile);
        synchronized (server.getPlayerList().playerIo) {
            CarpetOrgOfflineExperience.beforeLogin(profile);
            UUID offline = UUIDUtil.createOfflinePlayerUUID(profile.name());
            try {
                releaseForLogin(server, profile.id());
                if (!offline.equals(profile.id())) releaseForLogin(server, offline);
            } catch (IOException | RuntimeException failure) {
                throw new IllegalStateException("Cannot read unresolved offline inventory " + profile.id(), failure);
            }
        }
    }

    private static void releaseForLogin(MinecraftServer server, UUID id) throws IOException {
        CarpetOrgInventoryJournal.recover(server, id);
        var menu = OPEN.get(id);
        if (menu == null) return;
        if (menu.clicking) throw new IOException("Offline click in progress");
        OPEN.remove(id, menu);
        menu.finalizeCustody();
    }

    static boolean editing(UUID player) {
        return OPEN.containsKey(player);
    }

    static CompoundTag read(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.create(64L << 20));
    }

    private void readItems(CompoundTag baseline) {
        var contents = getContainer();
        var occupied = new HashSet<Integer>();
        if (baseline.contains(key) && !(baseline.get(key) instanceof ListTag)) throw new IllegalArgumentException(key);
        for (var tag : baseline.getListOrEmpty(key)) {
            var item = ItemStackWithSlot.CODEC.parse(ops, tag).getOrThrow();
            if (!item.isValidInContainer(capacity) || !occupied.add(item.slot())) throw new IllegalArgumentException(key);
            contents.setItem(item.slot(), item.stack());
        }
        if (capacity != 36 || !baseline.contains("equipment")) return;
        var gear = baseline.getCompound("equipment").orElseThrow();
        for (int index = 36; index <= 40; index++) {
            String slot = equipmentKey(index);
            if (gear.contains(slot)) contents.setItem(index, ItemStack.CODEC.parse(ops, gear.get(slot)).getOrThrow());
        }
    }

    private static String equipmentKey(int index) {
        return Inventory.EQUIPMENT_SLOT_MAPPING.get(index == 40 ? 40 : 75 - index).getSerializedName();
    }

    private static List<ItemStack> snapshot(Container inventory) {
        return IntStream.range(0, inventory.getContainerSize()).mapToObj(i -> inventory.getItem(i).copy()).toList();
    }

    /** Preserve every unrelated tag, including unknown metadata on slots the viewer did not touch. */
    private void commit(List<ItemStack> before, CarpetOrgMenuTransaction click) throws IOException {
        var contents = getContainer();
        Set<Integer> changed = new HashSet<>();
        for (int i = 0; i < before.size(); i++) if (!ItemStack.matches(before.get(i), contents.getItem(i))) changed.add(i);
        var next = CarpetOrgOfflineShadows.effective(server, baseline).copy();
        if (changed.stream().anyMatch(i -> i < capacity)) {
            ListTag items = next.getList(key).orElseGet(ListTag::new);
            items.removeIf(tag -> changed.contains(ItemStackWithSlot.CODEC.parse(ops, tag).getOrThrow().slot()));
            for (int i = 0; i < capacity; i++) {
                if (!changed.contains(i) || contents.getItem(i).isEmpty()) continue;
                items.add(ItemStackWithSlot.CODEC.encodeStart(ops, new ItemStackWithSlot(i, contents.getItem(i))).getOrThrow());
            }
            next.put(key, items);
        }
        if (capacity == 36 && changed.stream().anyMatch(i -> i >= capacity)) {
            var equipment = next.getCompoundOrEmpty("equipment");
            for (int i : changed) {
                if (i < capacity) continue;
                if (i > 40) throw new IOException("Invalid equipment slot");
                var item = contents.getItem(i);
                if (item.isEmpty()) equipment.remove(equipmentKey(i));
                else equipment.put(equipmentKey(i), ItemStack.CODEC.encodeStart(ops, item).getOrThrow());
            }
            next.put("equipment", equipment);
        }
        CarpetOrgOfflineShadows.describe(next, contents, capacity != Inventory.INVENTORY_SIZE, ops);
        // Validate permissions and connection state outside the storage lock. A login that starts
        // after this check must invalidate OPEN under that same lock before it can read the file.
        if (!stillValid(viewer)) throw new IOException("Offline access ended");
        var storage = server.getPlayerList().playerIo;
        synchronized (storage) {
            if (OPEN.get(target.id()) != this || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !baseline.equals(read(file))) {
                throw new IOException("The player logged in or the saved data changed");
            }
            CarpetOrgInventoryJournal.commit(viewer, target.id(), file, baseline, next, click);
            baseline = next;
        }
    }

    static void replace(Path file, CompoundTag baseline, CompoundTag next) throws IOException {
        Path update = Files.createTempFile(file.getParent(), "carpet-inventory-", ".tmp");
        try {
            NbtIo.writeCompressed(next, update);
            try (var channel = java.nio.channels.FileChannel.open(update, java.nio.file.StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Path backup = Files.createTempFile(file.getParent(), "carpet-backup-", ".tmp");
            try {
                Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                if (!baseline.equals(read(backup))) throw new IOException("The player data changed before backup");
                Files.move(backup, file.resolveSibling(file.getFileName() + "_old"),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                Files.move(update, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                cleanup(backup);
            }
        } finally {
            cleanup(update);
        }
    }

    private static void cleanup(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            // Cleanup failure after a successful atomic move must never roll back the in-game transfer.
            LOGGER.warn("Could not clean up temporary offline inventory file {}", path, failure);
        }
    }

    @Override public boolean stillValid(Player player) {
        return player == viewer && OPEN.get(target.id()) == this && allowed(viewer, target);
    }

    @Override public void removed(Player player) {
        if (player != viewer || closed) return;
        OPEN.remove(target.id(), this);
        closed = true;
        if (!clicking) closeInventory();
    }

    private void closeInventory() {
        boolean carried = !getCarried().isEmpty();
        try {
            super.removed(viewer);
            if (carried) viewer.getBukkitEntity().saveData();
        } finally {
            try {
                synchronized (server.getPlayerList().playerIo) {
                    finalizeCustody();
                }
            } catch (IOException | RuntimeException failure) {
                LOGGER.error("Retained offline shadow custody for {} until login recovery", target.id(), failure);
            }
        }
    }

    private void finalizeCustody() throws IOException {
        if (finalized) return;
        finalized = true;
        try {
            if (!baseline.contains(CarpetOrgItemShadows.NATIVE)) return;
            CarpetOrgInventoryJournal.recover(server, target.id());
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !baseline.equals(read(file)))
                throw new IOException("Target changed before releasing the offline inventory");
            if (CarpetOrgItemShadows.flush(viewer, this)) viewer.getBukkitEntity().saveData();
            var detached = CarpetOrgOfflineShadows.effective(server, baseline);
            replace(file, baseline, detached);
            baseline = detached;
        } finally {
            CarpetOrgItemShadows.release(this);
        }
    }

    @Override public boolean canDragTo(Slot slot) {
        return slot.container != getContainer() || capacity != 36 || slot.getContainerSlot() <= 40;
    }

    @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) { return canDragTo(slot); }

    @Override public ItemStack quickMoveStack(Player player, int slot) {
        return clicking && stillValid(player) && slot >= 0 && slot < slots.size() && getSlot(slot).mayPickup(player)
            ? super.quickMoveStack(player, slot) : ItemStack.EMPTY;
    }

    @Override public void clicked(int index, int button, ContainerInput type, Player player) {
        if (clicking || closed || viewer.containerMenu != this || !stillValid(player)
            || index != -999 && (index < 0 || index >= slots.size())) return;
        var transaction = new CarpetOrgMenuTransaction(viewer, this);
        var contents = snapshot(getContainer());
        clicking = true;
        boolean committed = false;
        try {
            transaction.preview(() -> super.clicked(index, button, type, player));
            if (closed || viewer.containerMenu != this) throw new IOException("Menu closed during the click");
            if (!transaction.changed()) return;
            commit(contents, transaction);
            committed = true;
            CarpetOrgItemShadows.pin(this);
            transaction.finish();
        } catch (IOException | RuntimeException failure) {
            if (!committed) transaction.rollback();
            OPEN.remove(target.id(), this);
            if (committed) LOGGER.error("Cannot finish committed offline inventory change for {}", target.id(), failure);
            else LOGGER.warn("Cancelled offline inventory change for {}: {}", target.id(), failure.getMessage());
            if (viewer.containerMenu == this) viewer.closeContainer();
        } finally {
            clicking = false;
            if (closed) closeInventory();
        }
    }
}
