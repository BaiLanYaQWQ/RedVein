// SPDX-License-Identifier: LGPL-3.0-or-later
package org.leavesmc.leaves.carpet;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.bukkit.craftbukkit.CraftEquipmentSlot;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftVector;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerDropAction;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.carpet.tis.TisPossession;

import java.lang.ref.WeakReference;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** A real player's actions are never represented by a fake connection or a synthetic command packet. */
public final class CarpetAmsPlayerActions {
    private static final Map<ServerPlayer, CarpetAmsPlayerActions> ACTIVE = new WeakHashMap<>();
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private BlockPos mining;
    private Direction direction;
    private int started;
    private int useDelay;
    private boolean using;
    private boolean jumping;

    private CarpetAmsPlayerActions() {}

    private static boolean connected(ServerPlayer player) {
        return player != null && !(player instanceof ServerBot) && !player.hasDisconnected()
            && player.connection != null && player.connection.player == player && !player.isRemoved();
    }

    public static boolean allowed(CommandSourceStack source, ServerPlayer target) {
        if (!connected(target) || GeneralCompatConfig.realPlayerControlDisabled || TisPossession.busy(target)
                || CarpetFakeShadow.pending(target)
                || !CarpetCommandPermissions.canUse(source, FakePlayerCompatConfig.commandPlayer)) return false;
        return authorized(source, source.getPlayer() == target);
    }

    static boolean authorized(CommandSourceStack source, boolean self) {
        var server = source.getServer();
        var sender = source.getPlayer();
        if (sender == null) {
            return source.getEntity() == null && source.source == server.createCommandSourceStack().source
                && source.getBukkitSender() == server.server.getConsoleSender()
                && Commands.LEVEL_GAMEMASTERS.check(source.permissions());
        }
        if (!connected(sender) || source.getBukkitSender() != sender.getBukkitEntity()
                || source.source != sender.commandSource() && !(source.source instanceof CarpetClientCommandResult reply && reply.player() == sender)
                || TisPossession.busy(sender) || CarpetFakeShadow.pending(sender)
                || !CarpetCommandPermissions.canUse(sender.createCommandSourceStack(), FakePlayerCompatConfig.commandPlayer)) return false;
        return self || server.getPlayerList().isOp(sender.nameAndId());
    }

    static ServerPlayer find(CommandSourceStack source, String name) {
        var self = source.getPlayer();
        if (self != null && !(self instanceof ServerBot) && self.getScoreboardName().equalsIgnoreCase(name)) return self;
        var player = source.getServer().getPlayerList().getPlayerByName(name);
        return player instanceof ServerBot ? null : player;
    }

    static boolean immediate(CommandContext<CommandSourceStack> context, String name, ServerPlayer player) {
        return switch (name) {
            case "stop" -> {
                stop(player);
                yield true;
            }
            case "move" -> {
                var active = ACTIVE.get(player);
                if (active != null) active.stopMovement(player);
                yield true;
            }
            case "hotbar" -> select(player, IntegerArgumentType.getInteger(context, "slot") - 1);
            case "sneak" -> sprint(player, false) && sneak(player, true);
            case "unsneak" -> sneak(player, false);
            case "sprint" -> sneak(player, false) && sprint(player, true);
            case "unsprint" -> sprint(player, false);
            case "dismount" -> {
                player.stopRiding();
                yield !player.isPassenger();
            }
            case "wakeUp" -> {
                if (!player.connection.hasClientLoaded() || !player.isSleeping()) yield false;
                player.stopSleepInBed(false, true);
                yield true;
            }
            case "respawn" -> {
                if (player != context.getSource().getPlayer() || player.getHealth() > 0 || !player.getBukkitEntity().isOnline()) yield false;
                stop(player);
                player.getBukkitEntity().spigot().respawn();
                yield true;
            }
            default -> false;
        };
    }

    public static boolean select(ServerPlayer player, int slot) {
        if (slot < 0 || slot >= 9) return false;
        int previous = player.getInventory().getSelectedSlot();
        if (previous == slot) return true;
        if (!new PlayerItemHeldEvent(player.getBukkitEntity(), previous, slot).callEvent() || player.isRemoved()
                || player.isDeadOrDying() || player.getInventory().getSelectedSlot() != previous
                || (player instanceof ServerBot bot ? !bot.isCarpetBot() || bot.hasDisconnected() : !connected(player))) return false;
        if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND) player.stopUsingItem();
        player.getInventory().setSelectedSlot(slot);
        player.connection.send(new ClientboundSetHeldSlotPacket(slot));
        player.resetLastActionTime();
        if (player instanceof ServerBot) player.detectEquipmentUpdates();
        return true;
    }

    private static boolean sprint(ServerPlayer player, boolean value) {
        if (player.isSprinting() == value) return true;
        if (!new PlayerToggleSprintEvent(player.getBukkitEntity(), value).callEvent()) return false;
        player.setSprinting(value);
        return true;
    }

    private static boolean sneak(ServerPlayer player, boolean value) {
        if (player.isShiftKeyDown() == value) return true;
        if (!new PlayerToggleSneakEvent(player.getBukkitEntity(), value).callEvent()) return false;
        player.setShiftKeyDown(value);
        return true;
    }

    private static final class Task {
        final WeakReference<ServerPlayer> initiator;
        final boolean console;
        final String name;
        final int interval, perTick, slot;
        final boolean continuous;
        int delay, remaining;

        Task(CommandSourceStack source, String name, int count, int delay, int interval, int perTick, int slot, boolean continuous) {
            this.initiator = new WeakReference<>(source.getPlayer());
            this.console = source.getPlayer() == null;
            this.name = name;
            this.remaining = count;
            this.delay = delay;
            this.interval = interval;
            this.perTick = perTick;
            this.slot = slot;
            this.continuous = continuous;
        }

        boolean authorized(ServerPlayer target) {
            var player = initiator.get();
            if (!console && !connected(player)) return false;
            var source = console ? target.level().getServer().createCommandSourceStack() : player.createCommandSourceStack();
            return allowed(source, target) && (perTick == 1 || CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerActionPerTick));
        }
    }

    public static boolean isContinuousUseActive(ServerPlayer player) {
        var actions = ACTIVE.get(player);
        var use = actions == null ? null : actions.tasks.get("use");
        return use != null && use.continuous;
    }

    static boolean schedule(CommandSourceStack source, ServerPlayer player, String name, int count, int delay, int interval, int perTick, int slot, boolean continuous) {
        if (player.isDeadOrDying() || player.isSpectator()) return false;
        var actions = ACTIVE.computeIfAbsent(player, ignored -> new CarpetAmsPlayerActions());
        String key = switch (name) {
            case "move forward", "move backward" -> "forward";
            case "move left", "move right" -> "strafe";
            case "mount anything" -> "mount";
            case "mine" -> "attack";
            default -> name;
        };
        Task previous = actions.tasks.put(key, new Task(source, name, count, delay, interval, perTick, slot, continuous));
        if (previous != null) actions.end(player, key);
        return true;
    }

    static List<AbstractBotAction<?>> transfer(ServerPlayer player) {
        var actions = ACTIVE.get(player);
        if (actions == null) return List.of();
        var result = new java.util.ArrayList<AbstractBotAction<?>>();
        for (var task : List.copyOf(actions.tasks.values())) {
            if (task.authorized(player)) {
                var next = CarpetPlayerCommand.copyAction(task.name, task.slot);
                next.setStartDelayTick(Math.max(0, task.delay));
                next.setDoNumber(task.remaining);
                next.setDoIntervalTick(task.interval - 1);
                next.setCarpetPerTick(task.perTick);
                next.setCarpetContinuous(task.continuous);
                result.add(next);
            }
        }
        return result;
    }

    public static void stop(ServerPlayer player) {
        var actions = ACTIVE.remove(player);
        if (actions != null) {
            var keys = List.copyOf(actions.tasks.keySet());
            actions.tasks.clear();
            for (var key : keys) actions.end(player, key);
        }
        sprint(player, false);
        sneak(player, false);
    }

    private void stopMovement(ServerPlayer player) {
        for (String key : List.of("forward", "strafe")) {
            if (tasks.remove(key) != null) end(player, key);
        }
        sprint(player, false);
        sneak(player, false);
    }

    private void end(ServerPlayer player, String key) {
        switch (key) {
            case "forward" -> player.zza = 0;
            case "strafe" -> player.xxa = 0;
            case "jump" -> {
                if (jumping) player.setJumping(false);
                jumping = false;
            }
            case "attack" -> cancelDig(player);
            case "use" -> {
                if (using && player.isUsingItem()) player.stopUsingItem();
                using = false;
                useDelay = 0;
            }
        }
    }

    public static void tick(ServerPlayer player) {
        var actions = ACTIVE.get(player);
        if (actions == null) return;
        if (!connected(player) || player.isDeadOrDying() || player.isSpectator() || GeneralCompatConfig.realPlayerControlDisabled) {
            stop(player);
            return;
        }
        if (TisPossession.paused(player)) return;
        try (var phase = TisMicroTiming.active()
                ? TisMicroTiming.phase(player.level(), "async_task", "action_pack/" + player.getScoreboardName()) : TisMicroTiming.noop()) {
            // Bukkit events can run another /player action, replacing or clearing this task mid-tick.
            for (var entry : List.copyOf(actions.tasks.entrySet())) {
                String key = entry.getKey();
                Task task = entry.getValue();
                if (actions.tasks.get(key) != task) continue;
                try {
                    if (!task.authorized(player)) {
                        if (actions.tasks.remove(key, task)) actions.end(player, key);
                        continue;
                    }
                    if (task.delay-- > 0) continue;
                    task.delay = task.interval - 1;
                    for (int i = 0; i < task.perTick && actions.tasks.get(key) == task; i++) {
                        if (!connected(player) || player.isDeadOrDying() || player.isSpectator()) break;
                        actions.execute(player, task);
                    }
                    if (task.remaining > 0 && --task.remaining == 0 && actions.tasks.remove(key, task)) actions.end(player, key);
                } catch (RuntimeException failure) {
                    if (actions.tasks.remove(key, task)) actions.end(player, key);
                    com.mojang.logging.LogUtils.getLogger().warn("Cancelled Carpet {} action for {}", task.name, player.getScoreboardName(), failure);
                }
            }
            if (actions.tasks.isEmpty()) ACTIVE.remove(player, actions);
        }
    }

    private void execute(ServerPlayer player, Task task) {
        player.resetLastActionTime();
        float velocity = player.isShiftKeyDown() ? 0.3F : 1.0F;
        switch (task.name) {
            case "move forward" -> player.zza = velocity;
            case "move backward" -> player.zza = -velocity;
            case "move left" -> player.xxa = velocity;
            case "move right" -> player.xxa = -velocity;
            case "mount", "mount anything" -> mount(player, task.name.equals("mount anything"));
            case "jump" -> {
                if (task.interval == 1 && task.remaining < 0) {
                    player.setJumping(true);
                    jumping = true;
                } else if (player.onGround()) player.jumpFromGround();
            }
            case "swapHands" -> swap(player);
            case "drop", "dropStack" -> drop(player, task.slot, task.name.equals("dropStack"));
            case "attack", "mine" -> attack(player, task.name.equals("mine"));
            case "use" -> use(player, task.initiator.get() == player);
        }
    }

    private static void mount(ServerPlayer player, boolean anything) {
        var candidates = player.level().getEntities(player, player.getBoundingBox().inflate(3.0, 1.0, 3.0), entity ->
            entity != player.getVehicle() && !(entity instanceof Player) && entity.isAlive()
                && (anything || entity instanceof Boat || entity instanceof Minecart || entity instanceof AbstractHorse));
        var nearest = candidates.stream().min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
        if (nearest == null) return;
        if (!anything && nearest instanceof AbstractHorse horse) horse.mobInteract(player, InteractionHand.MAIN_HAND);
        else player.startRiding(nearest, true, true);
    }

    public static boolean swap(ServerPlayer player) {
        if (player.isSpectator()) return false;
        var beforeMain = player.getMainHandItem();
        var beforeOff = player.getOffhandItem();
        int selected = player.getInventory().getSelectedSlot();
        var main = CraftItemStack.asBukkitCopy(beforeOff);
        var off = CraftItemStack.asBukkitCopy(beforeMain);
        var event = new PlayerSwapHandItemsEvent(player.getBukkitEntity(), main.clone(), off.clone());
        if (!event.callEvent() || player.isSpectator() || player.isDeadOrDying() || player.isRemoved()
                || (player instanceof ServerBot bot ? !bot.isCarpetBot() || bot.hasDisconnected() : !connected(player))
                || player.getInventory().getSelectedSlot() != selected
                || player.getMainHandItem() != beforeMain || player.getOffhandItem() != beforeOff) return false;
        player.setItemInHand(InteractionHand.MAIN_HAND, main.equals(event.getMainHandItem()) ? beforeOff : CraftItemStack.asNMSCopy(event.getMainHandItem()));
        player.setItemInHand(InteractionHand.OFF_HAND, off.equals(event.getOffHandItem()) ? beforeMain : CraftItemStack.asNMSCopy(event.getOffHandItem()));
        player.stopUsingItem();
        player.detectEquipmentUpdates();
        return true;
    }

    private static void drop(ServerPlayer player, int selected, boolean stack) {
        if (selected == ServerDropAction.MAIN_HAND) {
            player.drop(stack);
            return;
        }
        var inventory = player.getInventory();
        int first = selected == ServerDropAction.ALL ? 0 : selected;
        int last = selected == ServerDropAction.ALL ? inventory.getContainerSize() - 1 : selected;
        if (first < 0 || last >= inventory.getContainerSize()) return;
        for (int i = last; i >= first; i--) {
            var current = inventory.getItem(i);
            if (!current.isEmpty()) player.drop(inventory.removeItem(i, stack ? current.getCount() : 1), false, Prediction.SERVER_ONLY);
        }
        inventory.setChanged();
        player.detectEquipmentUpdates();
    }

    private static HitResult target(ServerPlayer player) {
        double reach = player.gameMode.isCreative() ? 5.0D : 4.5D;
        var block = player.pick(Math.min(reach, player.blockInteractionRange()), 1.0F, false);
        var eye = player.getEyePosition();
        var vector = player.getViewVector(1.0F).scale(Math.min(reach, player.entityInteractionRange()));
        double maxDistance = block.getType() == HitResult.Type.MISS ? vector.lengthSqr() : Math.min(vector.lengthSqr(), eye.distanceToSqr(block.getLocation()));
        var entity = ProjectileUtil.getEntityHitResult(player, eye, eye.add(vector), player.getBoundingBox().expandTowards(vector).inflate(1.0D),
            EntitySelector.CAN_BE_PICKED, maxDistance);
        return entity != null ? entity : block;
    }

    private void cancelDig(ServerPlayer player) {
        if (mining != null) {
            var pos = mining;
            mining = null;
            player.gameMode.handleBlockBreakAction(pos, Action.ABORT_DESTROY_BLOCK, direction, player.level().getMaxY(), -1);
        }
    }

    private void attack(ServerPlayer player, boolean blocksOnly) {
        var hit = target(player);
        var level = player.level();
        if (hit instanceof EntityHitResult entityHit) {
            cancelDig(player);
            var entity = entityHit.getEntity();
            if (blocksOnly || !entity.isAttackable() || entity instanceof Player other && !player.canHarmPlayer(other)
                    || !level.getWorldBorder().isWithinBounds(entity.blockPosition())) return;
            player.attack(entity);
        } else if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
            var pos = block.getBlockPos();
            if (!level.mayInteract(player, pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                cancelDig(player);
                return;
            }
            if (!pos.equals(mining)) {
                cancelDig(player);
                mining = pos.immutable();
                direction = block.getDirection();
                started = level.getServer().getTickCount();
                player.gameMode.handleBlockBreakAction(mining, Action.START_DESTROY_BLOCK, direction, level.getMaxY(), -1);
                if (level.getBlockState(pos).isAir()) mining = null;
            } else if (level.getBlockState(pos).getDestroyProgress(player, level, pos) * (level.getServer().getTickCount() - started + 1) >= 1.0F) {
                mining = null;
                player.gameMode.handleBlockBreakAction(pos, Action.STOP_DESTROY_BLOCK, direction, level.getMaxY(), -1);
            }
        } else cancelDig(player);
        player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
    }

    private void use(ServerPlayer player, boolean self) {
        if (player.isUsingItem()) return;
        if (useDelay > 0) {
            useDelay--;
            return;
        }
        var hit = target(player);
        var level = player.level();
        for (var hand : InteractionHand.values()) {
            ItemStack tool = player.getItemInHand(hand);
            if (!tool.isItemEnabled(level.enabledFeatures())) continue;
            InteractionResult result = InteractionResult.PASS;
            if (hit instanceof EntityHitResult entityHit) {
                var target = entityHit.getEntity();
                if (!level.getWorldBorder().isWithinBounds(target.blockPosition())) return;
                var relative = entityHit.getLocation().subtract(target.position());
                var event = new PlayerInteractAtEntityEvent(player.getBukkitEntity(), target.getBukkitEntity(),
                    CraftVector.toBukkit(relative), CraftEquipmentSlot.getHand(hand));
                if (!event.callEvent() || !connected(player) || target.isRemoved() || player.getItemInHand(hand) != tool) return;
                var before = tool.copy();
                result = player.interactOn(target, hand, relative);
                if (result instanceof InteractionResult.Success success) {
                    CriteriaTriggers.PLAYER_INTERACTED_WITH_ENTITY.trigger(player, success.wasItemInteraction() ? before : ItemStack.EMPTY, target);
                }
            } else if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
                var pos = block.getBlockPos();
                if (!level.mayInteract(player, pos) || !level.getWorldBorder().isWithinBounds(pos)) return;
                if (!self && level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.SignBlock) return;
                player.gameMode.firedInteract = false;
                try {
                    result = player.gameMode.useItemOn(player, level, tool, hand, block);
                    if (result instanceof InteractionResult.Fail || player.gameMode.firedInteract && player.gameMode.interactResult) return;
                } finally {
                    // No matching client use-item packet follows this server action.
                    player.gameMode.firedInteract = false;
                }
            }
            if (!result.consumesAction() && !tool.isEmpty()) {
                if (hit.getType() == HitResult.Type.MISS && CraftEventFactory.callPlayerInteractEvent(player,
                        org.bukkit.event.block.Action.RIGHT_CLICK_AIR, tool, hand).useItemInHand() == Event.Result.DENY) return;
                if (!connected(player) || player.getItemInHand(hand) != tool) return;
                result = player.gameMode.useItem(player, level, tool, hand);
            }
            if (result instanceof InteractionResult.Success success) {
                if (success.shouldSwing()) player.swingAndResetAttackStrength(hand, tool.getInteractAnimation(), false);
                using = player.isUsingItem();
                useDelay = 3;
                return;
            }
        }
    }
}
