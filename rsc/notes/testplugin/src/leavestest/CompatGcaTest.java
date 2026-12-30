package leavestest;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.carpet.CarpetOrgShulker;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotActionExecuteEvent;
import org.leavesmc.leaves.event.bot.BotActionScheduleEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.List;

/** Synthetic guest with a real Paper packet listener. Run only from the disposable verification suite. */
final class CompatGcaTest implements Listener {
    private final MinecraftServer server = MinecraftServer.getServer();
    private final PhaseOneTest rules;
    private ServerPlayer viewer;
    private ServerBot bot;
    private boolean denySlot, denyAction, denyQuit;
    private int blocked, attacks;

    CompatGcaTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void click(InventoryClickEvent event) {
        if (denySlot && event.getWhoClicked() == viewer.getBukkitEntity()) {
            event.setCancelled(true);
            blocked++;
        }
    }

    @EventHandler public void schedule(BotActionScheduleEvent event) {
        if (denyAction && event.getBot() == bot.getBukkitEntity()) {
            event.setCancelled(true);
            blocked++;
        }
    }

    @EventHandler public void attempt(BotActionExecuteEvent event) {
        if (event.getBot() == bot.getBukkitEntity() && event.getActionName().equals("attack")) attacks++;
    }

    @EventHandler public void quit(BotRemoveEvent event) {
        if (denyQuit && event.getBot() == bot.getBukkitEntity()) {
            event.setCancelled(true);
            blocked++;
        }
    }

    void run() throws Exception {
        String language = GeneralCompatConfig.language;
        boolean large = GeneralCompatConfig.largeEnderChest;
        boolean quick = GeneralCompatConfig.quickShulker;
        viewer = PhaseTwoPlayer.create(server.overworld(), "GcaGuest", new BlockPos(10, 221, 10));
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            rules.set("commandPlayer", "true");
            rules.set("playerCommandOpenPlayerInventory", "true");
            rules.set("playerCommandOpenPlayerInventoryGcaStyle", true);
            rules.set("language", "en_us");
            rules.set("openPlayerInventory", "false");
            rules.set("openFakePlayerInventory", true);
            spawn(false);
            inventory();
            ender();
            spawn(true);
            expanded();
            Bukkit.getLogger().info("[GCA] PASS packet vetoes, attacks at 12/24, clicks, sorting, locale, ender controls, removal and 54-slot storage");
        } finally {
            HandlerList.unregisterAll(this);
            if (viewer.containerMenu != viewer.inventoryMenu) viewer.closeContainer();
            PhaseTwoPlayer.remove(viewer);
            if (bot != null && !bot.isRemoved()) {
                bot.getEnderChestInventory().clearContent();
                bot.getInventory().clearContent();
                server.getBotList().removeBot(bot, BotRemoveEvent.RemoveReason.INTERNAL, null, false, false);
            }
            rules.set("language", language);
            rules.set("largeEnderChest", large);
            rules.set("quickShulker", quick);
            rules.set("commandPlayer", "ops");
            rules.set("playerCommandOpenPlayerInventory", "false");
            rules.set("openPlayerInventory", "false");
            rules.set("openFakePlayerInventory", false);
        }
    }

    private void spawn(boolean large) throws Exception {
        rules.set("largeEnderChest", large);
        String name = large ? "GcaLarge" : "GcaLocal";
        Location at = new Location(server.overworld().getWorld(), 10.5, 221, 10.5, 90, -90);
        bot = server.getBotList().createNewBot(BotCreateState.builder(name, at).name(name).build(), true);
        check(bot != null && bot.isCarpetBot(), "spawn " + name);
        bot.createPlayer = viewer.getUUID();
    }

    private ChestMenu open(boolean shift) {
        if (viewer.containerMenu != viewer.inventoryMenu) viewer.closeContainer();
        viewer.setShiftKeyDown(shift);
        check(viewer.interactOn(bot, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.SUCCESS
            && viewer.containerMenu instanceof ChestMenu, "menu open");
        return (ChestMenu) viewer.containerMenu;
    }

    private void press(int slot, int button) {
        var menu = viewer.containerMenu;
        viewer.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
            (short) slot, (byte) button, ContainerInput.PICKUP, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY));
    }

    private AbstractBotAction<?> active(String name) {
        return bot.getBotActions().stream().filter(a -> !a.isCancelled() && a.getName().equals(name)
            && a.getDoNumberRemaining() == -1).findFirst().orElse(null);
    }

    private void inventory() throws Exception {
        var inventory = bot.getInventory();
        var menu = open(false);
        check(menu.getRowCount() == 6 && menu.getContainer().getOwner() == bot.getBukkitEntity(), "empty hand opens shared menu");
        for (int i : new int[]{0, 5, 6, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17}) {
            var slot = menu.getSlot(i);
            var icon = slot.getItem();
            check(icon.is(Items.APPLE) && icon.getCount() == Math.max(1, i - 8)
                && icon.get(DataComponents.CUSTOM_DATA).contains("GcaClear")
                && icon.get(DataComponents.CUSTOM_DATA).contains("carpet-org-addition:button_item")
                && !slot.mayPickup(viewer) && !slot.mayPlace(new ItemStack(Items.STONE))
                && !menu.canDragTo(slot) && !menu.canTakeItemForPickAll(icon, slot), "guarded icon " + i);
        }
        var before = menu.getSlot(6).getItem().getHoverName().getString();
        rules.set("language", "zh_cn");
        menu.broadcastChanges();
        check(!before.equals(menu.getSlot(6).getItem().getHoverName().getString())
            && menu.getSlot(6).getItem().getHoverName().getString().contains("左键"), "refresh without reopening");
        denySlot = true;
        press(5, 0);
        denySlot = false;
        check(blocked == 1 && active("attack") == null, "Bukkit click veto");
        press(5, 0);
        var attack = active("attack");
        check(attack != null && menu.getSlot(5).getItem().get(DataComponents.ITEM_MODEL)
            .equals(BuiltInRegistries.ITEM.getKey(Items.BARRIER)), "interval on");
        for (int tick = 1; tick <= 24; tick++) {
            attack.tryTick(bot);
            check(attacks == tick / 12, "attack at tick " + tick);
        }
        open(false);
        denyAction = true;
        press(6, 0);
        denyAction = false;
        check(blocked == 2 && active("attack") == attack, "schedule veto retains interval");
        open(false);
        press(6, 1);
        check(active("attack") == attack && bot.getBotActions().stream().anyMatch(a ->
            !a.isCancelled() && a.getName().equals("attack") && a.getDoNumberRemaining() == 1), "independent single attack");
        open(false);
        press(6, 0);
        check(active("attack") != null && active("attack") != attack && active("attack").getDoIntervalTick() == 0, "continuous attack");
        press(8, 0);
        press(6, 0);
        check(active("attack") == null && active("use_auto") == null, "second click in tick stops actions, third ignored");
        open(false);
        press(8, 0);
        var use = active("use_auto");
        check(use != null, "continuous use");
        open(false);
        press(8, 1);
        check(active("use_auto") == use, "single use preserves continuous use");
        open(false);
        press(0, 0);
        check(active("use_auto") == null, "stop");
        for (String mode : List.of("continuous", "interval 1", "interval 12")) {
            var command = "player GcaLocal attack " + mode;
            check(server.getCommands().getDispatcher().execute(command, viewer.createCommandSourceStack()) == 1, command);
            var saved = active("attack").save(new CompoundTag());
            var restored = new ServerAttackAction();
            restored.load(saved);
            check(restored.isCarpetContinuous() == mode.equals("continuous"), "restore action mode " + mode);
            check(bot.scheduleCarpetAction(restored, viewer.getBukkitEntity()), "reschedule " + mode);
            menu = open(false);
            for (int button : new int[]{5, 6}) {
                var model = menu.getSlot(button).getItem().get(DataComponents.ITEM_MODEL);
                boolean enabled = button == 5 ? mode.equals("interval 12") : mode.equals("continuous");
                check(model.equals(BuiltInRegistries.ITEM.getKey(enabled ? Items.BARRIER : Items.STRUCTURE_VOID)),
                    "restored command indicator " + mode);
            }
            press(0, 0);
        }
        open(false);
        press(12, 0);
        check(inventory.getSelectedSlot() == 3, "hotbar selection");
        open(false);
        press(9, 1);
        check(bot.isShiftKeyDown() && inventory.getSelectedSlot() == 3, "right click hotbar one");
        bot.openMenu(new SimpleMenuProvider((id, inv, ignored) -> ChestMenu.oneRow(id, inv), Component.literal("test")));
        open(false);
        press(10, 1);
        check(bot.containerMenu == bot.inventoryMenu, "right click hotbar two");
        inventory.setItem(3, new ItemStack(Items.BREAD, 4));
        inventory.setItem(10, new ItemStack(Items.APPLE, 19));
        inventory.setItem(8, new ItemStack(Items.APPLE, 50));
        inventory.setItem(15, new ItemStack(Items.SHULKER_BOX));
        var box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.STONE))));
        inventory.setItem(21, box);
        menu = open(false);
        press(0, 1);
        check(inventory.getItem(3).is(Items.BREAD) && inventory.getItem(9).getCount() == 64 && inventory.getItem(10).getCount() == 5
            && inventory.getItem(11) == box && inventory.getItem(12).is(Items.SHULKER_BOX), "sort, selected slot, full box before empty");
        check(menu.getContainer().getContents().get(18).getCount() == 64, "Bukkit contents");
        viewer.getInventory().setItem(9, new ItemStack(Items.IRON_HELMET));
        viewer.getInventory().setItem(10, new ItemStack(Items.APPLE, 5));
        menu.clicked(54, 0, ContainerInput.QUICK_MOVE, viewer);
        menu.clicked(55, 0, ContainerInput.QUICK_MOVE, viewer);
        check(inventory.getItem(39).is(Items.IRON_HELMET) && menu.getSlot(1).getItem().is(Items.IRON_HELMET)
            && inventory.getItem(40).getCount() == 5 && menu.getSlot(7).getItem().is(Items.APPLE)
            && viewer.getInventory().getItem(9).isEmpty() && viewer.getInventory().getItem(10).isEmpty(), "armor and food targets");
        press(1, 0);
        press(54, 0);
        check(inventory.getItem(39).isEmpty() && viewer.getInventory().getItem(9).is(Items.IRON_HELMET)
            && menu.getCarried().isEmpty(), "armor returns via cursor");
        viewer.getInventory().setItem(9, ItemStack.EMPTY);
        rules.set("quickShulker", true);
        press(20, 1);
        var nested = viewer.containerMenu;
        check(nested != menu && CarpetOrgShulker.isOpenedShulker(viewer, box)
            && nested.getSlot(0).getItem().is(Items.STONE), "open box in bot inventory");
        menu.clicked(9, 0, ContainerInput.PICKUP, viewer);
        check(inventory.getSelectedSlot() == 3, "closed parent menu cannot activate buttons");
        rules.set("openFakePlayerInventory", false);
        check(!menu.stillValid(viewer) && !nested.stillValid(viewer), "empty-hand access revoked");
        viewer.closeContainer();
        inventory.clearContent();
        bot.setShiftKeyDown(false);
    }

    private void ender() throws Exception {
        var storage = bot.getEnderChestInventory();
        storage.setItem(0, new ItemStack(Items.DIAMOND, 7));
        storage.setItem(26, new ItemStack(Items.GOLD_INGOT));
        rules.set("openPlayerInventory", "fake_player");
        check(open(true).getRowCount() == 3, "plain ender when fake panel disabled");
        rules.set("openFakePlayerInventory", true);
        viewer.closeContainer();
        check(server.getCommands().getDispatcher().execute("player GcaLocal enderChest", viewer.createCommandSourceStack()) == 1
            && ((ChestMenu) viewer.containerMenu).getRowCount() == 3, "command does not add controls");
        var menu = open(true);
        check(menu.getRowCount() == 6 && menu.getSlot(27).getItem().getCount() == 7
            && menu.getSlot(53).getItem().is(Items.GOLD_INGOT), "panel maps storage");
        for (int i = 0; i < 27; i++) {
            var slot = menu.getSlot(i);
            check(!slot.mayPickup(viewer) && !slot.mayPlace(new ItemStack(Items.STONE)) && !menu.canDragTo(slot)
                && !menu.canTakeItemForPickAll(slot.getItem(), slot) && menu.quickMoveStack(viewer, i).isEmpty(), "panel guard " + i);
        }
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, viewer);
        check(!bot.isShiftKeyDown(), "no shift-click on ender control");
        press(27, 0);
        press(0, 0);
        check(!bot.isShiftKeyDown() && menu.getCarried().getCount() == 7 && storage.getItem(0).isEmpty(), "cursor protected");
        press(28, 0);
        check(storage.getItem(1).getCount() == 7 && menu.getCarried().isEmpty(), "storage item transfer");
        viewer.getInventory().setItem(9, menu.getSlot(3).getItem().copy());
        menu.quickMoveStack(viewer, 54);
        check(viewer.getInventory().getItem(9).isEmpty() && storage.getItem(0).is(Items.STAINED_GLASS_PANE.red())
            && menu.getSlot(3).getItem().getCount() == 1, "shift move excludes virtual slots, even for equal stacks");
        press(0, 0);
        press(1, 0);
        check(bot.isShiftKeyDown() && active("jump") != null && menu.getSlot(1).getItem().is(Items.BARRIER), "sneak and jump on");
        press(1, 0);
        check(active("jump") == null && bot.isShiftKeyDown(), "jump off only");
        rules.set("openFakePlayerInventory", false);
        check(!menu.stillValid(viewer), "panel access revoked");
        rules.set("openFakePlayerInventory", true);
        rules.set("commandPlayer", "false");
        open(true);
        press(26, 0);
        check(!bot.isRemoved() && viewer.containerMenu != viewer.inventoryMenu, "quit permission");
        rules.set("commandPlayer", "true");
        bot.createPlayer = null;
        press(26, 0);
        check(!bot.isRemoved(), "quit ownership");
        bot.createPlayer = viewer.getUUID();
        denyQuit = true;
        press(26, 0);
        denyQuit = false;
        check(blocked == 3 && !bot.isRemoved(), "removal veto");
        storage.clearContent();
        open(true);
        press(26, 0);
        check(viewer.containerMenu == viewer.inventoryMenu && server.getBotList().getBot(bot.getUUID()) == null, "authorized quit");
    }

    private void expanded() {
        var storage = bot.getEnderChestInventory();
        storage.setItem(0, new ItemStack(Items.GOLD_INGOT));
        storage.setItem(53, new ItemStack(Items.DIAMOND));
        var menu = open(true);
        check(menu.getRowCount() == 6 && menu.getSlot(0).getItem().is(Items.GOLD_INGOT)
            && menu.getSlot(53).getItem().is(Items.DIAMOND), "no controls on enlarged chest");
        press(53, 0);
        press(36, 0);
        check(storage.getItem(36).is(Items.DIAMOND) && menu.getCarried().isEmpty(), "storage is not an armor slot");
    }

    private static void check(boolean ok, String stage) {
        if (!ok) throw new AssertionError("GCA " + stage);
    }
}
