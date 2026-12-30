package org.leavesmc.leaves.carpet;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerAttackAction;
import org.leavesmc.leaves.bot.agent.actions.ServerBreakBlockAction;
import org.leavesmc.leaves.bot.agent.actions.ServerJumpAction;
import org.leavesmc.leaves.bot.agent.actions.ServerUseItemAutoAction;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisPossession;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

/** Per-viewer GCA buttons. The bot's live actions are the sole source of on/off state. */
final class CarpetGcaControls {
    private final ServerPlayer viewer;
    private final ServerBot target;
    private final boolean ender;
    private final ItemStack[] icons;
    private int activeMask;
    private String language;
    private long lastClick = Long.MIN_VALUE;
    private boolean doubleClick;

    CarpetGcaControls(ServerPlayer viewer, ServerBot target, boolean ender) {
        this.viewer = viewer;
        this.target = target;
        this.ender = ender;
        this.icons = new ItemStack[ender ? 27 : 18];
        this.language = CarpetTranslations.languageFor(viewer.getBukkitEntity());
    }

    boolean refreshLanguage() {
        String current = CarpetTranslations.languageFor(viewer.getBukkitEntity());
        if (current.equals(language)) return false;
        language = current;
        java.util.Arrays.fill(icons, null);
        return true;
    }

    ItemStack icon(int slot) {
        boolean active = active(slot);
        int mask = 1 << slot;
        if (icons[slot] == null || ((activeMask & mask) != 0) != active) {
            icons[slot] = ender ? CarpetGcaView.extraButton(viewer, slot, active) : CarpetGcaView.actionButton(viewer, slot, active);
            activeMask = active ? activeMask | mask : activeMask & ~mask;
        }
        return icons[slot].copy();
    }

    private boolean active(int slot) {
        if (ender) {
            if (slot == 0) return target.isShiftKeyDown();
            if (slot != 1) return false;
        } else {
            if (slot >= 9) return target.getInventory().getSelectedSlot() == slot - 9;
            if (slot == 0) return false;
        }
        for (var action : target.getBotActions()) {
            if (action.isCancelled() || action.getDoNumberRemaining() != -1) continue;
            if (slot == 5 && action instanceof ServerAttackAction && action.getDoIntervalTick() == 11) return true;
            if (!action.isCarpetContinuous()) continue;
            if (slot == 1 && action instanceof ServerJumpAction
                    || slot == 6 && (action instanceof ServerAttackAction || action instanceof ServerBreakBlockAction)
                    || slot == 8 && action instanceof ServerUseItemAutoAction) return true;
        }
        return false;
    }

    void click(int slot, boolean right) {
        if (ender && slot == 26) {
            quit();
            return;
        }
        if (TisPossession.paused(target)) {
            cancelled();
            return;
        }
        if (ender) {
            if (slot == 0) sneak();
            if (slot == 1) toggleJump();
            return;
        }
        long tick = CarpetServerClock.gameTime();
        if (lastClick == tick) {
            if (!doubleClick) target.stopCarpetActions();
            doubleClick = true;
            return;
        }
        lastClick = tick;
        doubleClick = false;
        if (slot == 0) {
            if (right) CarpetGcaSort.sort(target.getInventory());
            else target.stopCarpetActions();
        } else if (slot >= 9) {
            if (right && slot == 9) sneak();
            else if (right && slot == 10) target.closeContainer();
            else if (!CarpetAmsPlayerActions.select(target, slot - 9)) cancelled();
        } else {
            AbstractBotAction<?> action = slot == 8 ? new ServerUseItemAutoAction() : new ServerAttackAction();
            if (right && slot != 5) {
                // A single click must not replace a scheduled attack/use. Use the normal execution
                // path so Paper plugins can still veto scheduling and individual attempts.
                if (!target.addBotAction(action, viewer.getBukkitEntity())) cancelled();
            } else if (active(slot)) {
                // As in Carpet, releasing a latched control performs one final input.
                if (!target.scheduleCarpetAction(action, viewer.getBukkitEntity())) cancelled();
            } else {
                start(action, slot == 5 ? 12 : 1);
            }
        }
    }

    private void start(AbstractBotAction<?> action, int period) {
        action.setDoNumber(-1);
        action.setStartDelayTick(period - 1);
        action.setDoIntervalTick(period - 1);
        action.setCarpetContinuous(period == 1);
        if (!target.scheduleCarpetAction(action, viewer.getBukkitEntity())) cancelled();
    }

    private void sneak() {
        boolean next = !target.isShiftKeyDown();
        if (!new PlayerToggleSneakEvent(target.getBukkitEntity(), next).callEvent() || target.isRemoved()) {
            cancelled();
            return;
        }
        if (next) target.setSprinting(false);
        target.setShiftKeyDown(next);
    }

    private void toggleJump() {
        if (!active(1)) {
            start(new ServerJumpAction(), 1);
            return;
        }
        for (var action : target.getBotActions()) {
            if (action instanceof ServerJumpAction) action.setCancelled(true);
        }
        target.setJumping(false);
    }

    private boolean mayQuit() {
        var source = viewer.createCommandSourceStack();
        return CarpetCommandPermissions.canUse(source, FakePlayerCompatConfig.commandPlayer)
            && CarpetPlayerCommand.canManage(source, target);
    }

    private void quit() {
        if (!mayQuit()) {
            viewer.sendSystemMessage(Component.literal(CarpetTranslations.forSender(viewer.getBukkitEntity())
                .tr("player.noAccess", target.getScoreboardName())));
            return;
        }
        var menu = viewer.containerMenu;
        viewer.closeContainer();
        // A close handler can revoke access, teleport either player or open a replacement menu.
        if (viewer.containerMenu != viewer.inventoryMenu || !menu.stillValid(viewer) || !mayQuit()) return;
        if (!target.level().getServer().getBotList().removeBot(target, BotRemoveEvent.RemoveReason.COMMAND,
                viewer.getBukkitEntity(), true, false)) cancelled();
    }

    private void cancelled() {
        viewer.sendSystemMessage(Component.literal(CarpetTranslations.forSender(viewer.getBukkitEntity()).tr("player.actionCancelled")));
    }
}
