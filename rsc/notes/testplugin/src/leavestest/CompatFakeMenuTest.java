package leavestest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.event.bot.BotInventoryOpenEvent;

final class CompatFakeMenuTest implements Listener {
    private final PhaseOneTest rules;
    private final MinecraftServer server = MinecraftServer.getServer();
    private boolean veto;
    private ServerPlayer viewer;

    CompatFakeMenuTest(PhaseOneTest rules) { this.rules = rules; }

    @EventHandler public void intercept(BotInventoryOpenEvent event) {
        if (veto) event.setCancelled(true);
    }

    void run(ServerBot bot, ServerBot leaves) throws Exception {
        var level = bot.level();
        var original = bot.createPlayer;
        var villager = new Villager(EntityTypes.VILLAGER, level);
        var stand = new ArmorStand(level, bot.getX(), bot.getY(), bot.getZ() + 0.3);
        viewer = PhaseTwoPlayer.create(level, "CFViewer", new BlockPos(7, 224, 7));
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getProvidingPlugin(getClass()));
        try {
            rules.set("commandPlayer", "false");
            rules.set("openFakePlayerInventory", false);
            rules.set("openPlayerInventory", "false");
            rules.set("playerCommandOpenPlayerInventory", "true");
            rules.set("playerCommandOpenPlayerInventoryOption", "fake_player");
            rules.set("playerCommandOpenPlayerInventoryGcaStyle", true);
            check(command("CFInput inventory") == 0, "non-owner");
            bot.createPlayer = viewer.getUUID();
            check(command("CFLeaves inventory") == 0 && !leaves.isCarpetBot(), "Leaves isolation");
            check(command("CFInput use") == 0 && command("CFInput kill") == 0 && command("CFTest spawn") == 0, "extensions leaked native commands");
            veto = true;
            check(command("CFInput inventory") == 0 && viewer.containerMenu == viewer.inventoryMenu, "event veto");
            veto = false;
            bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
            check(command("CFInput inventory") == 1 && viewer.containerMenu instanceof ChestMenu, "GCA");
            var menu = viewer.containerMenu;
            check(menu.getSlot(45).getItem().getCount() == 7 && !menu.getSlot(6).mayPickup(viewer), "real hotbar, locked controls");
            menu.clicked(6, 0, ContainerInput.QUICK_MOVE, viewer);
            check(menu.getCarried().isEmpty() && bot.getInventory().getItem(0).getCount() == 7
                && menu.quickMoveStack(viewer, 6).isEmpty() && !menu.canDragTo(menu.getSlot(6)), "button extraction");
            // GCA turns a second control press in the same game tick into Stop.
            menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
            viewer.closeContainer();
            check(command("CFInput inventory") == 1, "reopen controls");
            menu = viewer.containerMenu;
            menu.clicked(11, 0, ContainerInput.PICKUP, viewer);
            check(bot.getInventory().getSelectedSlot() == 2, "hotbar button");
            rules.set("playerCommandOpenPlayerInventory", "false");
            menu.clicked(45, 0, ContainerInput.PICKUP, viewer);
            check(!menu.stillValid(viewer) && menu.getCarried().isEmpty() && bot.getInventory().getItem(0).getCount() == 7,
                "revoked command");
            viewer.closeContainer();
            rules.set("openPlayerInventory", "fake_player");
            rules.set("playerCommandOpenPlayerInventoryGcaStyle", false);
            check(viewer.interactOn(bot, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.SUCCESS, "right click");
            menu = viewer.containerMenu;
            check(menu.getSlot(0).getItem().getCount() == 7 && menu.getSlot(45).getItem().isEmpty(), "plain inventory");
            menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
            menu.clicked(1, 0, ContainerInput.PICKUP, viewer);
            check(bot.getInventory().getItem(0).isEmpty() && bot.getInventory().getItem(1).getCount() == 7 && menu.getCarried().isEmpty(),
                "transfer");
            viewer.closeContainer();
            viewer.setShiftKeyDown(true);
            bot.getEnderChestInventory().setItem(1, new ItemStack(Items.GOLD_INGOT));
            check(viewer.interactOn(bot, InteractionHand.MAIN_HAND, Vec3.ZERO) == InteractionResult.SUCCESS
                && viewer.containerMenu.getSlot(1).getItem().is(Items.GOLD_INGOT), "ender chest");
            viewer.closeContainer();
            rules.set("openVillagerInventory", true);
            villager.snapTo(bot.position());
            villager.getInventory().setItem(0, new ItemStack(Items.BREAD));
            check(level.addFreshEntity(villager), "villager fixture");
            check(villager.mobInteract(viewer, InteractionHand.MAIN_HAND) == InteractionResult.SUCCESS
                && viewer.containerMenu instanceof DispenserMenu, "villager menu");
            menu = viewer.containerMenu;
            menu.clicked(0, 0, ContainerInput.PICKUP, viewer);
            menu.clicked(8, 0, ContainerInput.PICKUP, viewer);
            check(menu.getCarried().is(Items.BREAD) && !menu.canDragTo(menu.getSlot(8)), "locked ninth slot");
            menu.clicked(7, 0, ContainerInput.PICKUP, viewer);
            check(villager.getInventory().getItem(7).is(Items.BREAD) && menu.getCarried().isEmpty(), "villager write");
            rules.set("openVillagerInventory", false);
            check(!menu.stillValid(viewer), "villager access revoked");
            viewer.closeContainer();
            viewer.setShiftKeyDown(false);
            villager.discard();
            bot.openMenu(new SimpleMenuProvider((id, inv, ignored) -> ChestMenu.oneRow(id, inv), Component.literal("test")));
            rules.set("playerCommandCloseScreen", true);
            check(bot.containerMenu != bot.inventoryMenu && command("CFInput esc") == 1 && bot.containerMenu == bot.inventoryMenu, "escape");
            rules.set("playerCommandTeleportFakePlayer", "true");
            check(command("CFInput teleport") == 1 && bot.position().distanceToSqr(viewer.position()) < 0.01, "teleport");
            rules.set("commandPlayer", "true");
            stand.snapTo(bot.position()); // The test stand must be nearer than any unrelated dropped item.
            check(level.addFreshEntity(stand) && command("CFInput mount anything") == 1, "mount command");
            bot.tick();
            check(bot.getVehicle() == stand && command("CFInput dismount") == 1 && !bot.isPassenger(), "mount anything");
            Bukkit.getLogger().info("[FAKE] PASS inventory permissions, menu transfers, villager inventory, teleport, escape and mount");
        } finally {
            HandlerList.unregisterAll(this);
            viewer.closeContainer();
            bot.closeContainer();
            bot.createPlayer = original;
            bot.getInventory().clearContent();
            bot.getEnderChestInventory().clearContent();
            bot.selectCarpetSlot(0);
            stand.discard();
            if (!villager.isRemoved()) villager.discard();
            PhaseTwoPlayer.remove(viewer);
            rules.set("commandPlayer", "ops");
            rules.set("openPlayerInventory", "false");
        }
    }

    private int command(String text) throws Exception {
        try {
            return server.getCommands().getDispatcher().execute("player " + text, viewer.createCommandSourceStack().withSuppressedOutput());
        } catch (CommandSyntaxException rejected) {
            return 0;
        }
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError("Carpet fake menu " + detail);
    }
}
