package org.leavesmc.leaves.bot;

import carpet.script.CarpetEventServer;
import carpet.script.external.ScarpetNativeEvents;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetOrgGameplay;
import org.leavesmc.leaves.carpet.config.modules.FakePlayerCompatConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.carpet.tis.TisMicroTiming;
import org.leavesmc.leaves.carpet.tis.TisPossession;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.bot.agent.Actions;
import org.leavesmc.leaves.bot.agent.Configs;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.bot.agent.actions.ServerMoveAction;
import org.leavesmc.leaves.bot.agent.configs.AbstractBotConfig;
import org.leavesmc.leaves.carpet.CarpetFakeActions;
import org.leavesmc.leaves.carpet.CarpetFakeMenus;
import org.leavesmc.leaves.carpet.CarpetFakeShadow;
import org.leavesmc.leaves.carpet.CarpetMobDrops;
import org.leavesmc.leaves.entity.bot.CraftBot;
import org.leavesmc.leaves.event.bot.BotActionScheduleEvent;
import org.leavesmc.leaves.event.bot.BotCreateEvent;
import org.leavesmc.leaves.event.bot.BotDeathEvent;
import org.leavesmc.leaves.event.bot.BotInventoryOpenEvent;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;
import org.leavesmc.leaves.plugin.MinecraftInternalPlugin;
import org.leavesmc.leaves.util.MathUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import static net.minecraft.server.MinecraftServer.getServer;

public class ServerBot extends ServerPlayer {

    private final List<AbstractBotAction<?>> actions;
    private final Map<String, AbstractBotConfig<?>> configs;

    private final boolean carpet;
    CarpetFakeShadow carpetShadow;
    boolean scarpetJoined;

    public boolean isCarpetShadow() {
        return this.carpetShadow != null;
    }

    private final CarpetBotSupplies carpetSupplies;
    public final CarpetFakeActions carpetActions;
    // A rule can change in an action callback, between the world and network phases.
    private int carpetEntityTick = Integer.MIN_VALUE;
    private boolean carpetNetworkTick;

    public boolean isCarpetBot() {
        return this.carpet;
    }

    @Override
    public boolean allowsListing() {
        return this.carpet ? GeneralCompatConfig.allowListingFakePlayers : super.allowsListing();
    }

    public boolean canOpenInventory() {
        return this.carpet ? !this.isCarpetShadow() && FakePlayerCompatConfig.openFakePlayerInventory : LeavesConfig.modify.fakeplayer.canOpenInventory;
    }

    // The menu grants access to the action buttons as well as the items.
    boolean canViewCarpetInventory(Player viewer) {
        return this.canOpenInventory() && viewer instanceof ServerPlayer player && !(player instanceof ServerBot)
            && !player.isSpectator() && !player.isRemoved() && !this.isRemoved() && player.level() == this.level()
            && (this.gameMode().isSurvival() || Commands.LEVEL_GAMEMASTERS.check(player.permissions()));
    }

    public boolean isResident() {
        return this.carpet ? !this.isCarpetShadow() && FakePlayerCompatConfig.fakePlayerResident : LeavesConfig.modify.fakeplayer.canResident;
    }

    public boolean scheduleCarpetAction(AbstractBotAction<?> next, CommandSender sender) {
        // A rejected replacement must not stop the current action. Stop callbacks run on the next tick.
        if (!this.carpet || !this.addBotAction(next, sender)) return false;
        for (var action : this.actions) {
            if (action == next || action.isCancelled()) continue;
            if (action instanceof ServerMoveAction oldMove && next instanceof ServerMoveAction newMove) {
                if (oldMove.isForwardAxis() == newMove.isForwardAxis()) action.setCancelled(true);
            } else if (action.getName().equals(next.getName())
                    || (next.getName().equals("attack") && action.getName().equals("break"))
                    || (next.getName().equals("break") && action.getName().equals("attack"))) {
                action.setCancelled(true);
            }
        }
        return true;
    }

    public void stopCarpetMovement() {
        if (!this.carpet) return;
        for (var action : this.actions) {
            if (action instanceof ServerMoveAction || action.getName().equals("sneak")) action.setCancelled(true);
        }
        this.zza = this.xxa = 0;
        this.setShiftKeyDown(false);
        this.setSprinting(false);
    }

    public void stopCarpetActions() {
        if (!this.carpet) return;
        this.stopCarpetMovement();
        this.actions.forEach(action -> action.setCancelled(true));
    }

    public void selectCarpetSlot(int slot) {
        if (!this.carpet || slot < 0 || slot >= 9) return;
        org.leavesmc.leaves.carpet.CarpetAmsPlayerActions.select(this, slot);
    }

    public boolean shadowSuspended() {
        return this.carpetShadow != null && this.carpetShadow.suspended();
    }

    public boolean canUseActions() {
        return this.carpet ? !this.shadowSuspended() : LeavesConfig.modify.fakeplayer.canUseAction;
    }

    public boolean resume = false;
    public BotCreateState createState;
    public UUID createPlayer;
    public boolean handsBusy = false;

    private final int tracingRange;
    private final BotStatsCounter stats;
    private final BotInventoryContainer container;

    public int notSleepTicks;

    public int removeTaskId = -1;

    public ServerBot(MinecraftServer server, ServerLevel world, GameProfile profile) {
        this(server, world, profile, false);
    }

    ServerBot(MinecraftServer server, ServerLevel world, GameProfile profile, boolean carpet) {
        super(server, world, profile, ClientInformation.createDefault());
        this.carpet = carpet;
        this.carpetSupplies = carpet ? new CarpetBotSupplies() : null;
        this.carpetActions = carpet ? new CarpetFakeActions(this) : null;
        this.entityData.set(Player.DATA_PLAYER_MODE_CUSTOMISATION, (byte) -2);

        this.gameMode = carpet ? new CarpetGameMode(this, GameType.SURVIVAL) : new ServerBotGameMode(this);

        this.actions = new ArrayList<>();

        ImmutableMap.Builder<String, AbstractBotConfig<?>> configBuilder = ImmutableMap.builder();
        for (Configs<?> config : Configs.getConfigs()) {
            configBuilder.put(config.getName(), config.create(this));
        }
        this.configs = configBuilder.build();

        this.stats = new BotStatsCounter(server);
        // Carpet bots keep ServerPlayer's native book in their own bot or shadow snapshot.
        if (!carpet) this.recipeBook = new BotRecipeBook();
        this.container = new BotInventoryContainer(this.getInventory());
        this.tracingRange = world.spigotConfig.playerTrackingRange * world.spigotConfig.playerTrackingRange;

        this.notSleepTicks = 0;
        this.fauxSleeping = LeavesConfig.modify.fakeplayer.inGame.canSkipSleep;
        this.getBukkitEntity().setSimulationDistance(LeavesConfig.modify.fakeplayer.inGame.getSimulationDistance(this));
    }

    // /player uses Paper's mode changes, including Bukkit vetoes and player-info updates.
    // Direct bot actions bypass the connection's spawn protection check.
    private static final class CarpetGameMode extends ServerPlayerGameMode {
        CarpetGameMode(ServerBot bot, GameType mode) {
            super(bot);
            super.setGameModeForPlayer(mode, null);
        }

        @Override
        protected void setGameModeForPlayer(GameType mode, @Nullable GameType previous) {
            super.setGameModeForPlayer(mode, previous);
            if (mode == GameType.SPECTATOR && previous != GameType.SPECTATOR) {
                // A grounded player still has negative Y velocity after travel. Without a client
                // position correction a flying bot drifts into the floor, then falls on returning.
                this.player.setDeltaMovement(this.player.getDeltaMovement().multiply(1.0, 0.0, 1.0));
                this.player.resetFallDistance();
            }
        }

        @Override
        public boolean destroyBlock(BlockPos pos) {
            return this.level.mayInteract(this.player, pos) && super.destroyBlock(pos);
        }

        @Override
        public InteractionResult useItemOn(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit) {
            return this.level.mayInteract(player, hit.getBlockPos())
                ? super.useItemOn(player, level, stack, hand, hit) : InteractionResult.FAIL;
        }
    }

    public ServerPlayerGameMode carpetControlledGameMode() {
        if (!this.carpet) throw new IllegalStateException("Only Carpet bots support independent interactions");
        return new CarpetGameMode(this, this.gameMode());
    }

    void initCarpetMode(GameType mode, boolean flying) {
        if (!this.carpet) return;
        this.gameMode = new CarpetGameMode(this, mode);
        this.getAbilities().flying = mode == GameType.SPECTATOR || mode == GameType.CREATIVE && flying;
        if (mode == GameType.SPECTATOR) {
            this.noPhysics = true;
            this.updateInvisibilityStatus();
        }
    }

    @Override
    public void tick() {
        if (this.shadowSuspended()) return;
        if (this.carpet && TisPossession.controlled(this)) {
            super.tick();
            return;
        }
        if (!this.isAlive()) {
            return;
        }

        if (this.carpet) {
            if (this.isRemoved() || this.hasDisconnected()) return;
            this.carpetEntityTick = getServer().getTickCount();
            this.carpetNetworkTick = FakePlayerCompatConfig.fakePlayerTicksLikeRealPlayer;
            if (GeneralCompatConfig.fakePlayerHeal && this.level().getGameTime() % 40L == 0L) {
                this.heal(1.0F);
                this.getFoodData().eat(1, 0.0F);
            }
        }
        if (this.carpet ? !this.carpetNetworkTick : this.getConfigValue(Configs.TICK_TYPE) == TickType.ENTITY_LIST) {
            this.runAction();
            if (this.carpet && (this.isRemoved() || this.hasDisconnected())) return;
        }

        // Possession runs ServerPlayer.tick directly. Other Carpet bots use this copy in both tick modes.
        if (this.carpet) {
            CarpetOrgGameplay.tick(this);
            this.gameMode.tick();
        }
        // copy ServerPlayer start
        if (this.joining) {
            this.joining = false;
        }

        this.resetOperationCountPerTick(); // Leaves - player operation limiter
        this.wardenSpawnTracker.tick();
        if (this.spawnInvulnerableTime > 0) {
            --this.spawnInvulnerableTime; // Leaves - spawn invulnerable time
        }
        if (this.damageCooldownTime > 0) {
            this.damageCooldownTime--;
        }
        // copy ServerPlayer end

        if (this.getConfigValue(Configs.SPAWN_PHANTOM)) {
            this.notSleepTicks++;
        }

        if (!this.carpet && LeavesConfig.modify.fakeplayer.regenAmount > 0.0 && getServer().getTickCount() % 20 == 0) {
            float regenAmount = (float) (LeavesConfig.modify.fakeplayer.regenAmount * 20);
            this.setHealth(Math.min(this.getHealth() + regenAmount, this.getMaxHealth()));
        }

        if (this.carpet ? !this.carpetNetworkTick : this.getConfigValue(Configs.TICK_TYPE) == TickType.ENTITY_LIST) {
            this.doTick();
        }

        if (!this.carpet || !this.carpetNetworkTick) this.updateBotInput();
    }

    private void updateBotInput() {
        Input input = this.getLastClientInput();
        this.setLastClientInput(
            new Input(
                this.zza > 0,
                this.zza < 0,
                this.xxa > 0,
                this.xxa < 0,
                input.jump(),
                this.carpet ? this.isShiftKeyDown() : input.shift(),
                this.carpet ? this.isSprinting() : input.sprint()
            )
        );
    }

    @Override
    public void doTick() {
        if (this.shadowSuspended()) return;
        if (this.carpet && TisPossession.controlled(this)) {
            super.doTick();
            return;
        }
        if (!this.isAlive()) {
            this.die(this.damageSources().generic());
            return;
        }

        this.absSnapTo(this.getX(), this.getY(), this.getZ(), this.getYRot(), this.getXRot());

        // This bot tick bypasses Player.tick(), including its live spectator/creative collision update.
        if (this.carpet) this.noPhysics = this.isCreativeFlyOrSpectator();
        if (this.isPassenger() || this.carpet && this.noPhysics) {
            this.setOnGround(false);
        }

        if (this.takeXpDelay > 0) {
            --this.takeXpDelay;
        }

        if (this.isSleeping()) {
            ++this.sleepCounter;
            if (this.sleepCounter > 100) {
                this.sleepCounter = 100;
                this.notSleepTicks = 0;
            }

            if (!this.level().isClientSide() && this.level().isBrightOutside()) {
                this.stopSleepInBed(false, true);
            }
        } else if (this.sleepCounter > 0) {
            ++this.sleepCounter;
            if (this.sleepCounter >= 110) {
                this.sleepCounter = 0;
            }
        }

        this.updateIsUnderwater();

        if (!this.carpet && this.getConfigValue(Configs.TICK_TYPE) == TickType.NETWORK) {
            getServer().scheduleOnMain(this::runAction);
        }

        this.livingEntityTick();

        this.foodData.tick(this);
        if (this.carpet && this.valid && (!this.isSpectator() || !this.touchingUnloadedChunk())) {
            this.awardStat(Stats.PLAY_TIME);
            this.awardStat(Stats.TOTAL_WORLD_TIME);
            if (this.isAlive()) this.awardStat(Stats.TIME_SINCE_DEATH);
            if (this.isDiscrete()) this.awardStat(Stats.CROUCH_TIME);
            if (!this.isSleeping()) this.awardStat(Stats.TIME_SINCE_REST);
        }

        double d = Mth.clamp(this.getX(), -2.9999999E7, 2.9999999E7);
        double d1 = Mth.clamp(this.getZ(), -2.9999999E7, 2.9999999E7);
        if (d != this.getX() || d1 != this.getZ()) {
            this.setPos(d, this.getY(), d1);
        }

        ++this.attackStrengthTicker;
        ItemStack itemstack = this.getMainHandItem();
        if (!ItemStack.matches(this.lastItemInMainHand, itemstack)) {
            if (!ItemStack.isSameItem(this.lastItemInMainHand, itemstack)) {
                this.resetAttackStrengthTicker();
            }

            this.lastItemInMainHand = itemstack.copy();
        }

        this.getCooldowns().tick();
        this.updatePlayerPose();
        if (this.carpet && !this.isRemoved() && (CarpetBotSupplies.replenish() || CarpetBotSupplies.changeTools())) {
            this.updateItemInHand(InteractionHand.MAIN_HAND);
            this.updateItemInHand(InteractionHand.OFF_HAND);
        }
    }

    public void networkTick() {
        if (this.shadowSuspended()) return;
        if (this.carpet && TisPossession.controlled(this)) {
            this.connection.tick();
            return;
        }
        if (this.carpet) {
            boolean network = this.carpetEntityTick == getServer().getTickCount()
                ? this.carpetNetworkTick : FakePlayerCompatConfig.fakePlayerTicksLikeRealPlayer;
            if (!network || this.isRemoved() || this.hasDisconnected() || !this.isAlive()) return;
            // MinecraftServer.tickConnection already invokes this on the main thread.
            this.runAction();
            if (this.isRemoved() || this.hasDisconnected()) return;
            this.doTick();
            this.updateBotInput();
        } else if (this.getConfigValue(Configs.TICK_TYPE) == TickType.NETWORK) {
            this.doTick();
        }
    }

    @Override
    public void removeVehicle() {
        super.removeVehicle();
        this.handsBusy = false;
    }

    @Override
    public void rideTick() {
        if (this.shadowSuspended()) return;
        super.rideTick();
        if (this.carpet && TisPossession.controlled(this)) return;
        this.handsBusy = false;
        if (this.getControlledVehicle() instanceof AbstractBoat abstractBoat) {
            Input input = this.getLastClientInput();
            abstractBoat.setInput(input.left(), input.right(), input.forward(), input.backward());
            this.handsBusy = this.handsBusy | (input.left() || input.right() || input.forward() || input.backward());
        }
    }

    @Override
    public @Nullable ServerBot teleport(@NotNull TeleportTransition teleportTransition) {
        // The standard player path honors plugin cancellation, dimension events and portal fixes.
        // Uncontrolled Carpet bots acknowledge the movement in internalTeleport.
        if (this.carpet) return (ServerBot) super.teleport(teleportTransition);
        if (this.isSleeping() || this.isRemoved()) {
            return null;
        }
        if (!teleportTransition.asPassenger()) {
            this.removeVehicle();
        }

        ServerLevel fromLevel = this.level();
        ServerLevel toLevel = teleportTransition.newLevel();

        if (toLevel.dimension() == fromLevel.dimension()) {
            this.teleportSetPosition(PositionMoveRotation.of(teleportTransition), teleportTransition.relatives());
            teleportTransition.postTeleportTransition().onTransition(this);
            return this;
        } else {
            this.isChangingDimension = true;
            fromLevel.removePlayerImmediately(this, Entity.RemovalReason.CHANGED_DIMENSION);
            this.unsetRemoved();
            this.setServerLevel(toLevel);
            this.teleportSetPosition(PositionMoveRotation.of(teleportTransition), teleportTransition.relatives());
            toLevel.addDuringTeleport(this);
            this.stopUsingItem();
            teleportTransition.postTeleportTransition().onTransition(this);
            this.isChangingDimension = false;

            if (org.leavesmc.leaves.LeavesConfig.modify.netherPortalFix) {
                final ResourceKey<Level> fromDim = fromLevel.dimension();
                final ResourceKey<Level> toDim = level().dimension();
                if (!((fromDim != Level.OVERWORLD || toDim != Level.NETHER) && (fromDim != Level.NETHER || toDim != Level.OVERWORLD))) {
                    BlockPos fromPortal = org.leavesmc.leaves.util.ReturnPortalManager.findPortalAt(this, fromDim, lastPos);
                    BlockPos toPos = this.blockPosition();
                    if (fromPortal != null) {
                        org.leavesmc.leaves.util.ReturnPortalManager.storeReturnPortal(this, toDim, toPos, fromPortal);
                    }
                }
            }
            if (this.isBlocking()) {
                this.stopUsingItem();
            }
        }

        return this;
    }

    @Override
    public void setServerLevel(@NotNull ServerLevel level) {
        BotList.INSTANCE.updateBotLevel(this, level);
        super.setServerLevel(level);
    }

    @Override
    public void knockback(double strength, double x, double z, net.minecraft.world.damagesource.DamageSource source, float damage, boolean comesFromEffect, @Nullable Entity attacker, EntityKnockbackEvent.@NotNull Cause eventCause) { // Leaves - 26.2: knockback signature
        if (!this.syncVelocity) {
            return;
        }
        super.knockback(strength, x, z, source, damage, comesFromEffect, attacker, eventCause);
    }

    @Override
    public void onItemPickup(@NotNull ItemEntity item) {
        super.onItemPickup(item);
        this.updateItemInHand(InteractionHand.MAIN_HAND);
    }

    public ItemStack carpetUseSnapshot(InteractionHand hand) {
        return this.carpet && CarpetBotSupplies.replenish() ? this.getItemInHand(hand).copy() : ItemStack.EMPTY;
    }

    public void carpetAfterUse(InteractionHand hand, ItemStack before) {
        if (this.carpet && hand != null && !before.isEmpty()) CarpetBotSupplies.afterUse(this, hand, before, false);
    }

    @Override
    public void onEquippedItemBroken(@NotNull ItemStack broken, @NotNull EquipmentSlot slot) {
        super.onEquippedItemBroken(broken, slot);
        if (this.carpet && (slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND)) {
            CarpetBotSupplies.afterUse(this, slot == EquipmentSlot.MAINHAND ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, broken, true);
        }
    }

    @Override
    public void completeUsingItem() {
        if (!this.carpet || !this.isUsingItem() || !CarpetBotSupplies.replenish()) {
            super.completeUsingItem();
            return;
        }
        InteractionHand hand = this.getUsedItemHand();
        ItemStack executing = this.getUseItem();
        ItemStack before = executing.copy();
        super.completeUsingItem();
        // Keep any bowl, bottle or plugin-provided consumption result in the hand.
        if (executing.getCount() < before.getCount()) this.carpetAfterUse(hand, before);
    }

    public void updateItemInHand(InteractionHand hand) {
        ItemStack item = this.getItemInHand(hand);

        if (!item.isEmpty()) {
            if (this.carpet) {
                CarpetBotSupplies.updateHand(this, hand, item);
            } else {
                BotUtil.replenishment(item, getInventory().getNonEquipmentItems());
                if (BotUtil.isDamage(item, 10)) {
                    BotUtil.replaceTool(hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND, this);
                }
            }
        }
        this.detectEquipmentUpdates();
    }

    @Override
    public @NotNull InteractionResult interact(@NotNull Player player, @NotNull InteractionHand hand, @NotNull net.minecraft.world.phys.Vec3 location) {
        if (this.canOpenInventory()) {
            if (player instanceof ServerPlayer player1 && player.getMainHandItem().isEmpty()) {
                if (this.carpet) return CarpetFakeMenus.openFakeInventory(player1, this);
                BotInventoryOpenEvent event = new BotInventoryOpenEvent(this.getBukkitEntity(), player1.getBukkitEntity());
                getServer().server.getPluginManager().callEvent(event);
                if (!event.isCancelled()) {
                    player.openMenu(new SimpleMenuProvider((i, inventory, p) -> ChestMenu.sixRows(i, inventory, this.container), this.getDisplayName()));
                    return InteractionResult.SUCCESS;
                }
            }
        }
        return super.interact(player, hand, location);
    }

    @Override
    public void attack(@NotNull Entity target) {
        super.attack(target);
        if (this.carpet && TisPossession.controlled(this)) return;
        this.swing(InteractionHand.MAIN_HAND, this.getItemInHand(InteractionHand.MAIN_HAND).getAttackAnimation(), false);
    }

    @Override
    public void addAdditionalSaveData(@NotNull ValueOutput nbt) {
        super.addAdditionalSaveData(nbt);
        if (this.isCarpetShadow()) return;
        if (!this.carpet || FakePlayerCompatConfig.fakePlayerReloadAction) {
            nbt.putBoolean("isShiftKeyDown", this.isShiftKeyDown());
            if (this.carpet) {
                nbt.putBoolean("carpetSprint", this.isSprinting());
                nbt.putString("carpetOrgAction", this.carpetActions.save());
            }
        }

        CompoundTag createNbt = new CompoundTag();
        createNbt.putString("rawName", this.createState.rawName());
        createNbt.putString("name", this.createState.fullName());

        createNbt.putString("skinName", this.createState.skinName());
        if (this.createState.skin() != null) {
            ListTag skin = new ListTag();
            for (String s : this.createState.skin()) {
                skin.add(StringTag.valueOf(s));
            }
            createNbt.put("skin", skin);
        }

        if (this.carpet && this.createPlayer != null) createNbt.putString("owner", this.createPlayer.toString());
        nbt.store("createStatus", CompoundTag.CODEC, createNbt);

        if (!this.actions.isEmpty() && (!this.carpet || FakePlayerCompatConfig.fakePlayerReloadAction)) {
            ValueOutput.TypedOutputList<CompoundTag> actionNbt = nbt.list("actions", CompoundTag.CODEC);
            for (AbstractBotAction<?> action : this.actions) {
                if (!this.carpet || (!action.isCancelled() && !this.carpetActions.owns(action))) actionNbt.add(action.save(new CompoundTag()));
            }
        }

        if (!this.configs.isEmpty()) {
            ValueOutput.TypedOutputList<CompoundTag> configNbt = nbt.list("configs", CompoundTag.CODEC);
            for (AbstractBotConfig<?> config : this.configs.values()) {
                configNbt.add(config.save(new CompoundTag()));
            }
        }
    }

    void restoreCarpetSpawn(ValueInput input) {
        // Keep the command's new GameProfile and owner. Saved actions belong only to automatic resumption.
        super.readAdditionalSaveData(input);
        this.setHealth(20.0F);
        this.deathTime = 0;
    }

    @Override
    public void readAdditionalSaveData(@NotNull ValueInput nbt) {
        super.readAdditionalSaveData(nbt);
        if (this.isCarpetShadow()) return;
        if (this.carpet) {
            // Automatic resumption keeps the snapshot mode even if the server default changed.
            GameType saved = GameType.byId(nbt.getIntOr("playerGameType", GameType.SURVIVAL.getId()));
            this.initCarpetMode(saved, this.getAbilities().flying);
        }
        boolean reloadActions = !this.carpet || FakePlayerCompatConfig.fakePlayerReloadAction;
        this.setShiftKeyDown(reloadActions && nbt.getBooleanOr("isShiftKeyDown", false));
        if (this.carpet) {
            this.setSprinting(reloadActions && nbt.getBooleanOr("carpetSprint", false));
            if (reloadActions) this.carpetActions.load(nbt.getStringOr("carpetOrgAction", ""));
        }

        CompoundTag createNbt = nbt.read("createStatus", CompoundTag.CODEC).orElseThrow();
        BotCreateState.Builder createBuilder = BotCreateState
            .builder(createNbt.getString("rawName")
                .orElseGet(() -> createNbt.getString("realName")
                    .orElseThrow()), null) // Convert from legacy version, consider to use ca.spottedleaf.dataconverter.minecraft.MCDataConverter instead for release version
            .name(createNbt.getString("name").orElseThrow());

        String[] skin = null;
        if (createNbt.contains("skin")) {
            ListTag skinTag = createNbt.getList("skin").orElseThrow();
            skin = new String[skinTag.size()];
            for (int i = 0; i < skinTag.size(); i++) {
                skin[i] = skinTag.getString(i).orElseThrow();
            }
        }

        createBuilder.skinName(createNbt.getString("skinName").orElseThrow()).skin(skin);
        createBuilder.createReason(BotCreateEvent.CreateReason.INTERNAL).creator(null);

        this.createState = createBuilder.build();
        this.gameProfile = BotList.createBotProfile(this.getUUID(), this.createState.fullName(), this.createState.skin());


        if (this.carpet) this.createPlayer = createNbt.getString("owner").map(UUID::fromString).orElse(null);
        if (reloadActions && nbt.list("actions", CompoundTag.CODEC).isPresent()) {
            ValueInput.TypedInputList<CompoundTag> actionNbt = nbt.list("actions", CompoundTag.CODEC).orElseThrow();
            actionNbt.forEach(actionTag -> {
                Actions<?> holder = Actions.getByName(actionTag.getString("actionName").orElseThrow());
                if (holder != null) {
                    AbstractBotAction<?> newAction = holder.create();
                    newAction.load(actionTag);
                    this.actions.add(newAction);
                }
            });
        }

        if (nbt.list("configs", CompoundTag.CODEC).isPresent()) {
            ValueInput.TypedInputList<CompoundTag> configNbt = nbt.list("configs", CompoundTag.CODEC).orElseThrow();
            for (CompoundTag configTag : configNbt) {
                String key = configTag.getString("configName").orElseThrow();
                if (!this.configs.containsKey(key)) {
                    LeavesLogger.LOGGER.warn("Trying to load a unknown config \"{}\", discard.", key);
                    continue;
                }
                this.configs.get(key).load(configTag);
            }
        }
    }

    public void sendPlayerInfo(ServerPlayer player) {
        var actions = EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER, ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME);
        if (this.carpet) actions.add(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE);
        player.connection.send(new ClientboundPlayerInfoUpdatePacket(actions, List.of(this)));
    }

    public boolean needSendFakeData(ServerPlayer player) {
        return this.getConfigValue(Configs.ALWAYS_SEND_DATA) && (player.level() == this.level() && player.position().distanceToSqr(this.position()) > this.tracingRange);
    }

    public void sendFakeDataIfNeed(ServerPlayer player, boolean login) {
        if (needSendFakeData(player)) {
            this.sendFakeData(player.connection, login);
        }
    }

    public void sendFakeData(ServerPlayerConnection playerConnection, boolean login) {
        ChunkMap.TrackedEntity entityTracker = this.level().getChunkSource().chunkMap.entityMap.get(this.getId());

        if (entityTracker == null) {
            LeavesLogger.LOGGER.warn("Fakeplayer cant get entity tracker for {}", this.getId());
            return;
        }

        playerConnection.send(this.getAddEntityPacket(entityTracker.serverEntity));
        if (login) {
            Bukkit.getScheduler().runTaskLater(MinecraftInternalPlugin.INSTANCE, () -> playerConnection.send(new ClientboundRotateHeadPacket(this, (byte) ((getYRot() * 256f) / 360f))), 10);
        } else {
            playerConnection.send(new ClientboundRotateHeadPacket(this, (byte) ((getYRot() * 256f) / 360f)));
        }
    }

    public void renderInfo() {
        getServer().getPlayerList().getPlayers().forEach(this::sendPlayerInfo);
    }

    public void renderData() {
        getServer().getPlayerList().getPlayers().forEach(
            player -> this.sendFakeDataIfNeed(player, false)
        );
    }

    private void sendPacket(Packet<?> packet) {
        getServer().getPlayerList().getPlayers().forEach(player -> player.connection.send(packet));
    }

    @Override
    public boolean hurtServer(@NotNull ServerLevel level, @NotNull DamageSource source, float damage) {
        if (this.shadowSuspended()) return false;
        if (!this.carpet || level.getServer().getBotList().carpetManager.threshold(this) <= 0) {
            return super.hurtServer(level, source, damage);
        }
        boolean protectedByTotem = !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && this.hasCarpetTotem();
        boolean hurt = super.hurtServer(level, source, damage);
        if (hurt && !protectedByTotem && !this.isRemoved()) level.getServer().getBotList().carpetManager.afterDamage(this);
        return hurt;
    }

    private boolean hasCarpetTotem() {
        for (var hand : InteractionHand.values()) if (getItemInHand(hand).has(DataComponents.DEATH_PROTECTION)) return true;
        String mode = GeneralCompatConfig.betterTotemOfUndying;
        if (!"vanilla".equals(mode)) {
            for (var item : getInventory().getNonEquipmentItems()) {
                if (item.has(DataComponents.DEATH_PROTECTION)) return true;
                if ("inventory_with_shulker_box".equals(mode) && item.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY)
                    .nonEmptyItemCopyStream().anyMatch(stack -> stack.has(DataComponents.DEATH_PROTECTION))) return true;
            }
        }
        return false;
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        if (this.shadowSuspended()) return;
        boolean flag = this.level().getGameRules().get(GameRules.SHOW_DEATH_MESSAGES);
        Component defaultMessage = this.getCombatTracker().getDeathMessage();

        BotDeathEvent event = new BotDeathEvent(this.getBukkitEntity(), PaperAdventure.asAdventure(defaultMessage), flag);
        getServer().server.getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            if (this.getHealth() <= 0) {
                this.setHealth(0.1f);
            }
            return;
        }

        this.gameEvent(GameEvent.ENTITY_DIE);

        net.kyori.adventure.text.Component deathMessage = event.deathMessage();
        if (event.isSendDeathMessage() && deathMessage != null && !deathMessage.equals(net.kyori.adventure.text.Component.empty())) {
            getServer().getPlayerList().broadcastSystemMessage(PaperAdventure.asVanilla(deathMessage), false);
        }

        // TODO: separate die and remove logic, call super.die here
        this.removeEntitiesOnShoulder();
        if (this.level().getGameRules().get(GameRules.FORGIVE_DEAD_PLAYERS)) {
            this.tellNeutralMobsThatIDied();
        }
        var killer = this.carpet ? this.getKillCredit() : null;
        boolean keep = CarpetBotInventoryStore.keepOnDeath(this, damageSource);
        BotList bots = getServer().getBotList();
        boolean removed = this.carpet ? bots.removeForCarpetDeath(this, damageSource, keep)
            : bots.removeBot(this, BotRemoveEvent.RemoveReason.DEATH, null, keep, false);
        if (removed) {
            if (this.carpet) {
                // Both bot events and the inventory checkpoint can veto death. Score it only once accepted.
                this.level().getCraftServer().getScoreboardManager().forAllObjectives(ObjectiveCriteria.DEATH_COUNT, this, ScoreAccess::increment);
                if (killer != null) {
                    this.awardStat(Stats.ENTITY_KILLED_BY.get(killer.getType()));
                    killer.awardKillScore(this, damageSource);
                }
                this.awardStat(Stats.DEATHS);
                this.resetStat(Stats.CUSTOM.get(Stats.TIME_SINCE_DEATH));
                this.resetStat(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
                org.leavesmc.leaves.carpet.CarpetAmsPlayer.deathLocation(this);
            }
        } else if (this.carpet && this.getHealth() <= 0.0F) {
            this.setHealth(0.1F);
        }
    }

    @Override
    protected int getBaseExperienceReward(@NotNull ServerLevel level) {
        return this.isSpectator() ? 0 : Math.min(this.experienceLevel * 7, 100);
    }

    protected void dropExperience() {
        final ServerLevel serverLevel = this.level();
        final DamageSource lastDamageSource = this.getLastDamageSource();
        final Entity killer = lastDamageSource == null ? null : lastDamageSource.getEntity();

        final int exp = this.getExpReward(serverLevel, killer);
        this.expToDrop = exp;
        this.expToReward = exp;

        if (exp > 0) {
            super.dropExperience(serverLevel, killer);
        }
    }

    @Override
    public boolean startRiding(@NotNull Entity vehicle, boolean force, boolean sendGameEvent) {
        if (super.startRiding(vehicle, force, sendGameEvent)) {
            if (vehicle.getControllingPassenger() == this) { // see net.minecraft.server.networkServerGamePacketListenerImpl#handleMoveVehicle
                this.setDeltaMovement(Vec3.ZERO);
                this.setYRot(vehicle.yRotO);
            }
            return true;
        } else {
            return false;
        }
    }

    @Override
    public int awardRecipes(@NotNull Collection<RecipeHolder<?>> recipes) {
        return this.carpet ? super.awardRecipes(recipes) : 0;
    }

    @Override
    public int resetRecipes(@NotNull Collection<RecipeHolder<?>> recipes) {
        return this.carpet ? super.resetRecipes(recipes) : 0;
    }

    @Override
    public void triggerRecipeCrafted(@NotNull RecipeHolder<?> recipe, @NotNull List<ItemStack> items) {
        if (this.carpet) super.triggerRecipeCrafted(recipe, items);
    }

    @Override
    public void awardKillScore(@NotNull Entity entity, @NotNull DamageSource damageSource) {
        if (this.carpet) super.awardKillScore(entity, damageSource);
    }

    @Override
    public void awardStat(@NotNull Stat<?> stat) {
        if (this.carpet && !GeneralCompatConfig.fakePlayerNoScoreboardCounter) this.awardStat(stat, 1);
    }

    @Override
    public void awardStat(@NotNull Stat<?> stat, int count) {
        if (!this.carpet) {
            super.awardStat(stat, count);
            return;
        }
        if (ScarpetNativeEvents.enabled()) CarpetEventServer.Event.STATISTICS.onPlayerStatistic(this, stat, count);
        if (!GeneralCompatConfig.fakePlayerNoScoreboardCounter) {
            // Keep Carpet objectives live without recording statistics against anyone's profile.
            this.level().getCraftServer().getScoreboardManager().forAllObjectives(stat, this, score -> score.add(count));
        }
    }

    public boolean allowsCarpetPickup() {
        return !this.carpet || switch (GeneralCompatConfig.fakePlayerPickUpController) {
            case "NoPickUp" -> false;
            case "MainHandOnly" -> this.getMainHandItem().isEmpty();
            default -> true;
        };
    }

    @Override
    public void resetStat(@NotNull Stat<?> stat) {
        if (this.carpet && !GeneralCompatConfig.fakePlayerNoScoreboardCounter) {
            this.level().getCraftServer().getScoreboardManager().forAllObjectives(stat, this, ScoreAccess::reset);
        }
    }

    public void removeTab() {
        this.sendPacket(new ClientboundPlayerInfoRemovePacket(List.of(this.getUUID())));
    }

    public void faceLocation(@NotNull Location loc) {
        this.look(loc.toVector().subtract(getLocation().toVector()), false);
    }

    public void look(Vector dir, boolean keepYaw) {
        float yaw, pitch;

        if (keepYaw) {
            yaw = this.getYHeadRot();
            pitch = MathUtils.fetchPitch(dir);
        } else {
            float[] vals = MathUtils.fetchYawPitch(dir);
            yaw = vals[0];
            pitch = vals[1];

            this.sendPacket(new ClientboundRotateHeadPacket(this, (byte) (yaw * 256 / 360f)));
        }

        this.setRot(yaw, pitch);
    }

    public Location getLocation() {
        return this.getBukkitEntity().getLocation();
    }

    public EntityHitResult getEntityHitResult() {
        return this.getEntityHitResult(null);
    }

    public EntityHitResult getEntityHitResult(Predicate<? super Entity> predicate) {
        EntityHitResult result = this.pick(this, this.entityInteractionRange());
        if (result != null && (predicate == null || predicate.test(result.getEntity()))) {
            return result;
        }
        return null;
    }

    public BlockHitResult getBlockHitResult() {
        return (BlockHitResult) this.pick(this.blockInteractionRange(), 1.0f, false);
    }

    private EntityHitResult pick(Entity entity, double maxDistance) {
        double d = maxDistance;
        double d1 = Mth.square(maxDistance);
        Vec3 vec3 = entity.getEyePosition(1.0f);
        HitResult hitResult = entity.pick(maxDistance, 1.0f, false);
        double d2 = hitResult.getLocation().distanceToSqr(vec3);
        if (hitResult.getType() != HitResult.Type.MISS) {
            d1 = d2;
            d = Math.sqrt(d2);
        }

        Vec3 viewStart = entity.getViewVector(1.0f);
        Vec3 viewEnd = vec3.add(viewStart.x * d, viewStart.y * d, viewStart.z * d);
        AABB aABB = entity.getBoundingBox().expandTowards(viewStart.scale(d)).inflate(1.0, 1.0, 1.0);
        return ProjectileUtil.getEntityHitResult(entity, vec3, viewEnd, aABB, EntitySelector.CAN_BE_PICKED, d1);
    }

    void dropCarpetDeathLoot(@Nullable DamageSource source) {
        // BotList has committed the inventory save. Detach all slots before firing drop callbacks.
        var loot = this.getInventory().getContents();
        this.getInventory().clearContent();
        var killer = CarpetMobDrops.headKiller(this.level(), source);
        if (killer != null || GeneralCompatConfig.headHunter) {
            if (killer != null) killer.droppedSkulls = true;
            ItemEntity head = this.spawnAtLocation(this.level(), CarpetMobDrops.playerHead(this));
            if (head != null && GeneralCompatConfig.playerDropsNotDespawning) head.setUnlimitedLifetime();
        }
        for (ItemStack item : loot) {
            if (item.isEmpty() || EnchantmentHelper.has(item, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) continue;
            // Like ServerPlayer death loot, this is not a player throw. Cancellation would return it to a retired inventory.
            ItemEntity drop = this.drop(item, false, net.minecraft.util.Prediction.SERVER_ONLY, true, false, null);
            if (drop != null && GeneralCompatConfig.playerDropsNotDespawning) drop.setUnlimitedLifetime();
        }
        this.detectEquipmentUpdates();
    }

    public void dropAll(boolean death) {
        NonNullList<ItemStack> items = this.getInventory().getNonEquipmentItems();
        for (int i = 0; i < items.size(); i++) {
            ItemStack itemStack = items.get(i);
            if (!itemStack.isEmpty()) {
                this.drop(itemStack, false, net.minecraft.util.Prediction.SERVER_ONLY, death, true, null);
                items.set(i, ItemStack.EMPTY);
            }
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack itemStack;
            if (!(itemStack = this.equipment.get(slot)).isEmpty()) {
                this.drop(itemStack, false, net.minecraft.util.Prediction.SERVER_ONLY, death, true, null);
                this.equipment.set(slot, ItemStack.EMPTY);
            }
        }
        this.detectEquipmentUpdates();
    }

    private void runAction() {
        if (this.carpet && TisPossession.paused(this)) return;
        if (this.canUseActions()) {
            if (this.carpet) {
                try (var phase = TisMicroTiming.active()
                        ? TisMicroTiming.phase(this.level(), "async_task", "action_pack/" + this.getScoreboardName()) : TisMicroTiming.noop()) {
                    if (this.isRemoved()) return;
                    // Uncontrolled bots bypass ServerPlayer.tick's menu validity check.
                    if (this.containerMenu != this.inventoryMenu && !this.containerMenu.stillValid(this)) {
                        this.closeContainer(org.bukkit.event.inventory.InventoryCloseEvent.Reason.CANT_USE);
                        if (this.isRemoved()) return;
                    }
                    this.carpetActions.tick();
                    if (this.isRemoved()) return;
                    if (!this.isSpectator() && !this.carpetActions.fishing()) this.carpetSupplies.tickFishing(this);
                    // Plugin callbacks may issue a replacement command. New actions start next tick.
                    if (this.actions.isEmpty()) return;
                    for (var action : List.copyOf(this.actions)) {
                        if (this.isRemoved()) return;
                        action.tryTick(this);
                    }
                }
            } else {
                this.actions.forEach(action -> action.tryTick(this));
            }
            this.actions.removeIf(AbstractBotAction::isCancelled);
        }
    }

    public boolean addBotAction(AbstractBotAction<?> action, CommandSender sender) {
        if (!this.canUseActions()) {
            return false;
        }

        if (!new BotActionScheduleEvent(this.getBukkitEntity(), action.getName(), action.getUUID(), sender).callEvent()) {
            return false;
        }

        action.init();
        this.actions.add(action);
        return true;
    }

    public List<AbstractBotAction<?>> getBotActions() {
        return actions;
    }

    @Override
    @NotNull
    public ServerStatsCounter getStats() {
        return stats;
    }

    @SuppressWarnings("unchecked")
    public <T> AbstractBotConfig<T> getConfig(@NotNull Configs<? extends AbstractBotConfig<T>> config) {
        return (AbstractBotConfig<T>) Objects.requireNonNull(this.configs.get(config.getName()));
    }

    public Collection<AbstractBotConfig<?>> getAllConfigs() {
        return configs.values();
    }

    public <T> T getConfigValue(@NotNull Configs<? extends AbstractBotConfig<T>> config) {
        return this.getConfig(config).getValue();
    }

    @Override
    @NotNull
    public CraftBot getBukkitEntity() {
        return (CraftBot) super.getBukkitEntity();
    }

    public enum TickType {
        NETWORK,
        ENTITY_LIST
    }
}
