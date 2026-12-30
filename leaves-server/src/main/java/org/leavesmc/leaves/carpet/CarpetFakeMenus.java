package org.leavesmc.leaves.carpet;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ArmorSlot;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotInventoryOpenEvent;

import java.util.List;
import java.util.stream.IntStream;

/** Org inventory commands and direct interactions. All transfers run on the Leaves server thread. */
public final class CarpetFakeMenus {
    private CarpetFakeMenus() {}

    // Keep the permission used to open each menu. Toggling a different rule must not
    // keep an existing menu usable after the original access was revoked.
    private enum Access { COMMAND, INTERACTION, EMPTY_HAND }
    private enum Layout { INVENTORY, GCA, ENDER, ENDER_PANEL, VILLAGER }

    public static InteractionResult openFakeInventory(ServerPlayer viewer, ServerBot target) {
        if (!viewer.getMainHandItem().isEmpty()) return InteractionResult.PASS;
        return open(viewer, target, false, Access.EMPTY_HAND) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    public static InteractionResult interact(ServerPlayer viewer, ServerPlayer target, InteractionHand hand) {
        if (target instanceof ServerBot shadow && shadow.isCarpetShadow()) return InteractionResult.PASS;
        if (CarpetFakeRecipeMenus.interact(viewer, target, hand)) return InteractionResult.SUCCESS;
        String rule = GeneralCompatConfig.openPlayerInventory;
        if ("false".equals(rule) || viewer instanceof ServerBot || viewer.isSpectator()
                || target instanceof ServerBot bot && !bot.isCarpetBot()
                || !(target instanceof ServerBot) && !"any_player".equals(rule)) return InteractionResult.PASS;
        return open(viewer, target, viewer.isShiftKeyDown(), Access.INTERACTION) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    static boolean command(CommandSourceStack source, String requested, boolean ender) {
        var viewer = source.getPlayer();
        if (viewer == null || viewer instanceof ServerBot || viewer.getBukkitEntity() != source.getBukkitSender()) return false;
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(requested);
        return target == null ? CarpetFakeOfflineInventory.open(viewer, requested, ender) : open(viewer, target, ender, Access.COMMAND);
    }

    private static boolean allowed(ServerPlayer viewer, ServerPlayer target, Access access) {
        if (viewer instanceof ServerBot || viewer == target || viewer.isRemoved() || viewer.isDeadOrDying() || target.isRemoved() || target.isDeadOrDying()
                || viewer.hasDisconnected() || target.hasDisconnected()) return false;
        boolean admin = Commands.LEVEL_GAMEMASTERS.check(viewer.permissions());
        if (target instanceof ServerBot bot && (!bot.isCarpetBot() || bot.isCarpetShadow() || !admin && !bot.gameMode().isSurvival())) return false;
        if (access == Access.COMMAND) {
            if (!CarpetCommandPermissions.canUse(viewer.createCommandSourceStack(), GeneralCompatConfig.playerCommandOpenPlayerInventory))
                return false;
            if (target instanceof ServerBot bot) return admin || viewer.getUUID().equals(bot.createPlayer);
            String option = GeneralCompatConfig.playerCommandOpenPlayerInventoryOption;
            return admin && ("online_player".equals(option) || "all_player".equals(option));
        }
        if (viewer.isSpectator() || viewer.level() != target.level() || viewer.distanceToSqr(target) > 64.0) return false;
        if (access == Access.EMPTY_HAND) return target instanceof ServerBot bot && bot.canOpenInventory();
        String rule = GeneralCompatConfig.openPlayerInventory;
        return target instanceof ServerBot ? "fake_player".equals(rule) || "any_player".equals(rule) : admin && "any_player".equals(rule);
    }

    private static boolean open(ServerPlayer viewer, ServerPlayer target, boolean ender, Access access) {
        if (!allowed(viewer, target, access)) return false;
        if (target instanceof ServerBot bot) {
            var previous = viewer.containerMenu;
            var event = new BotInventoryOpenEvent(bot.getBukkitEntity(), viewer.getBukkitEntity());
            if (!event.callEvent() || viewer.containerMenu != previous || !allowed(viewer, target, access)) return false;
        }
        Layout layout;
        if (ender) {
            // Never hide expanded storage under virtual controls or expose them through /player ... enderChest.
            boolean panel = target instanceof ServerBot && access == Access.INTERACTION
                && FakePlayerCompatConfig.openFakePlayerInventory && target.getEnderChestInventory().getContainerSize() == 27;
            layout = panel ? Layout.ENDER_PANEL : Layout.ENDER;
        } else {
            layout = target instanceof ServerBot && GeneralCompatConfig.playerCommandOpenPlayerInventoryGcaStyle
                ? Layout.GCA : Layout.INVENTORY;
        }
        var title = layout == Layout.ENDER_PANEL ? CarpetGcaView.enderTitle(viewer, target) : CarpetGcaView.playerTitle(target);
        return viewer.openMenu(new SimpleMenuProvider((id, inv, ignored) ->
            new PlayerMenu(id, inv, target, access, new Contents(viewer, target,
                ender ? target.getEnderChestInventory() : target.getInventory(), layout)), title)).isPresent();
    }

    public static InteractionResult villager(Player viewer, Villager target) {
        if (!GeneralCompatConfig.openVillagerInventory || !viewer.isShiftKeyDown() || viewer.isSpectator()
                || !target.isAlive() || viewer.level() != target.level() || viewer.distanceToSqr(target) >= 64.0)
            return InteractionResult.PASS;
        return viewer.openMenu(new SimpleMenuProvider((id, inv, ignored) ->
            new VillagerMenu(id, inv, target), target.getName())).isPresent() ? InteractionResult.SUCCESS : InteractionResult.FAIL;
    }

    /** Each native slot is exposed once. No virtual item is a source or destination for a transfer. */
    private static final class Contents extends SimpleContainer {
        final Container backing;
        final Layout layout;
        final CarpetGcaControls controls;

        Contents(Player viewer, LivingEntity target, Container backing, Layout layout) {
            super(switch (layout) {
                case VILLAGER -> 9;
                case ENDER -> backing.getContainerSize();
                default -> 54;
            });
            this.backing = backing;
            this.layout = layout;
            this.controls = layout == Layout.GCA || layout == Layout.ENDER_PANEL
                ? new CarpetGcaControls((ServerPlayer) viewer, (ServerBot) target, layout == Layout.ENDER_PANEL) : null;
            if (target instanceof ServerPlayer player) this.bukkitOwner = player.getBukkitEntity();
        }

        int nativeSlot(int slot) {
            if (slot < 0 || slot >= getContainerSize()) return -1;
            if (layout == Layout.ENDER_PANEL) return slot < 27 ? -1 : slot - 27;
            if (layout == Layout.ENDER || layout == Layout.VILLAGER) return slot < backing.getContainerSize() ? slot : -1;
            if (layout == Layout.INVENTORY) return slot < 36 ? slot : slot < 40 ? 75 - slot : slot < 43 ? slot : -1;
            if (slot >= 1 && slot <= 4) return 40 - slot;
            if (slot == 7) return Inventory.SLOT_OFFHAND;
            return slot >= 45 ? slot - 45 : slot >= 18 ? slot - 9 : -1;
        }

        @Override public ItemStack getItem(int index) {
            int slot = nativeSlot(index);
            if (slot >= 0) return backing.getItem(slot);
            return controls != null && index >= 0 && index < getContainerSize() ? controls.icon(index) : ItemStack.EMPTY;
        }

        @Override public void setItem(int index, ItemStack stack) {
            int slot = nativeSlot(index);
            if (slot >= 0) backing.setItem(slot, stack);
        }

        @Override public ItemStack removeItem(int index, int count) {
            int slot = nativeSlot(index);
            return slot < 0 ? ItemStack.EMPTY : backing.removeItem(slot, count);
        }

        @Override public ItemStack removeItemNoUpdate(int index) {
            int slot = nativeSlot(index);
            return slot < 0 ? ItemStack.EMPTY : backing.removeItemNoUpdate(slot);
        }

        @Override public List<ItemStack> getContents() {
            return IntStream.range(0, getContainerSize()).mapToObj(this::getItem).toList();
        }

        @Override public void setChanged() { backing.setChanged(); }
        @Override public boolean isEmpty() { return backing.isEmpty(); }
    }

    static Slot locked(Slot old) {
        Slot guard = new Slot(old.container, old.getContainerSlot(), old.x, old.y) {
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public boolean mayPickup(Player player) { return false; }
        };
        guard.index = old.index;
        return guard;
    }

    private static final class VillagerMenu extends DispenserMenu {
        private final Villager target;

        VillagerMenu(int id, Inventory viewer, Villager target) {
            super(id, viewer, new Contents(viewer.player, target, target.getInventory(), Layout.VILLAGER));
            this.target = target;
            slots.set(8, locked(getSlot(8)));
        }

        @Override public boolean stillValid(Player player) {
            return GeneralCompatConfig.openVillagerInventory && !player.isSpectator() && target.isAlive()
                && player.level() == target.level() && player.distanceToSqr(target) < 64.0;
        }

        @Override public void clicked(int slot, int button, ContainerInput type, Player player) {
            if (slot != 8 && stillValid(player)) super.clicked(slot, button, type, player);
        }

        @Override public ItemStack quickMoveStack(Player player, int index) {
            return index != 8 && stillValid(player) ? super.quickMoveStack(player, index) : ItemStack.EMPTY;
        }

        @Override public boolean canDragTo(Slot slot) { return slot.index != 8; }
        @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) { return slot.index != 8; }
    }

    private static final class PlayerMenu extends ChestMenu {
        private final ServerPlayer viewer;
        private final ServerPlayer target;
        private final Access access;
        private final Contents contents;

        PlayerMenu(int id, Inventory viewer, ServerPlayer target, Access access, Contents contents) {
            super(contents.getContainerSize() == 27 ? MenuType.GENERIC_9x3 : MenuType.GENERIC_9x6, id, viewer,
                contents, contents.getContainerSize() / 9);
            this.viewer = (ServerPlayer) viewer.player;
            this.target = target;
            this.access = access;
            this.contents = contents;
            for (int i = 0; i < contents.getContainerSize(); i++) {
                Slot old = getSlot(i);
                int mapped = contents.nativeSlot(i);
                if (mapped < 0) {
                    slots.set(i, locked(old));
                } else if (contents.backing instanceof Inventory && mapped >= 36 && mapped < 40) {
                    EquipmentSlot equipment = Inventory.EQUIPMENT_SLOT_MAPPING.get(mapped);
                    var armor = new ArmorSlot(contents, target, equipment, i, old.x, old.y, null) {
                        @Override public void setByPlayer(ItemStack stack, ItemStack previous) {
                            // Defer equipment callbacks until the slot and cursor changes are committed.
                            set(stack);
                        }
                    };
                    armor.index = i;
                    slots.set(i, armor);
                }
            }
        }

        @Override public boolean stillValid(Player player) {
            if (player != viewer || !allowed(viewer, target, access)) return false;
            return switch (contents.layout) {
                case ENDER_PANEL -> FakePlayerCompatConfig.openFakePlayerInventory
                    && target.getEnderChestInventory() == contents.backing && contents.backing.getContainerSize() == 27;
                case ENDER -> target.getEnderChestInventory() == contents.backing
                    && contents.backing.getContainerSize() == contents.getContainerSize();
                default -> true;
            };
        }

        @Override public void broadcastChanges() {
            if (contents.controls != null && contents.controls.refreshLanguage()
                    && contents.layout == Layout.ENDER_PANEL && viewer.containerMenu == this) {
                // The client can only change a screen title via OpenScreen. Keep the menu id,
                // then resend the complete contents and cursor without running another open event.
                viewer.connection.send(new ClientboundOpenScreenPacket(containerId, getType(), CarpetGcaView.enderTitle(viewer, target)));
                broadcastFullState();
                return;
            }
            super.broadcastChanges();
        }

        @Override public boolean canDragTo(Slot slot) {
            return slot.container != contents || contents.nativeSlot(slot.getContainerSlot()) >= 0;
        }

        @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
            return canDragTo(slot);
        }

        @Override public void clicked(int index, int button, ContainerInput type, Player player) {
            if (viewer.containerMenu != this || !stillValid(player)) return;
            if (index >= 0 && index < contents.getContainerSize() && contents.nativeSlot(index) < 0) {
                if (contents.controls != null && (contents.layout == Layout.GCA
                        || type == ContainerInput.PICKUP && getCarried().isEmpty())) {
                    contents.controls.click(index, button == 1);
                    if (viewer.containerMenu == this && stillValid(viewer)) broadcastChanges();
                }
                return;
            }
            if (!(contents.backing instanceof Inventory inventory)) {
                super.clicked(index, button, type, player);
                return;
            }
            ItemStack[] before = new ItemStack[4];
            for (int i = 0; i < before.length; i++) before[i] = inventory.getItem(39 - i).copy();
            super.clicked(index, button, type, player);
            if (viewer.containerMenu != this || !stillValid(viewer)) return;
            for (int i = 0; i < before.length; i++) {
                ItemStack after = inventory.getItem(39 - i);
                if (ItemStack.matches(before[i], after)) continue;
                target.onEquipItem(Inventory.EQUIPMENT_SLOT_MAPPING.get(39 - i), before[i], after);
                if (viewer.containerMenu != this || !stillValid(viewer)) return;
            }
            target.detectEquipmentUpdates();
        }

        @Override public ItemStack quickMoveStack(Player player, int index) {
            if (viewer.containerMenu != this || !stillValid(player) || index < 0 || index >= slots.size() || !canDragTo(getSlot(index))
                    || !getSlot(index).mayPickup(player)) return ItemStack.EMPTY;
            if (index < contents.getContainerSize() || contents.layout == Layout.ENDER) return super.quickMoveStack(player, index);
            Slot source = getSlot(index);
            ItemStack item = source.getItem();
            if (item.isEmpty()) return ItemStack.EMPTY;
            ItemStack before = item.copy();
            boolean moved;
            if (contents.layout == Layout.ENDER_PANEL) {
                // The vanilla merge pass does not call mayPlace on occupied slots.
                moved = moveItemStackTo(item, 27, 54, false);
            } else if (contents.layout == Layout.INVENTORY) {
                moved = moveItemStackTo(item, 0, 41, false);
            } else {
                var equip = item.get(DataComponents.EQUIPPABLE);
                int armor = equip == null ? -1 : switch (equip.slot()) {
                    case HEAD -> 1;
                    case CHEST -> 2;
                    case LEGS -> 3;
                    case FEET -> 4;
                    default -> -1;
                };
                boolean preferOffhand = item.has(DataComponents.FOOD) || item.has(DataComponents.DEATH_PROTECTION);
                moved = armor > 0 && moveItemStackTo(item, armor, armor + 1, false)
                    || preferOffhand && moveItemStackTo(item, 7, 8, false)
                    || moveItemStackTo(item, 18, 54, false) || moveItemStackTo(item, 7, 8, false);
            }
            if (!moved) return ItemStack.EMPTY;
            if (item.isEmpty()) source.setByPlayer(ItemStack.EMPTY);
            else source.setChanged();
            return before;
        }
    }
}
