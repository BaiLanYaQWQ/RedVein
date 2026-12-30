package leavestest;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.block.entity.StructureBlockEntity;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.properties.StructureMode;
import net.minecraft.world.level.material.FlowingFluid;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.BotCreateState;
import org.leavesmc.leaves.bot.BotList;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;
import org.leavesmc.leaves.event.bot.BotRemoveEvent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Opt in on an isolated test server only. Restores all temporary rules and block states. */
final class PhaseOneTest {
    private final Map<String, Object> previous = new LinkedHashMap<>();

    void set(String rule, Object value) throws Exception {
        var binding = CarpetRuleRegistry.get(rule);
        check(CarpetRuleRegistry.implemented(rule), rule + " not marked active");
        previous.putIfAbsent(rule, binding.value());
        binding.field().set(null, binding.parse(value.toString()));
    }

    enum Part { BASIC, WORLD, FAKE, INVENTORY, SCRIPTS, GAMEPLAY }

    static String run(Part part) {
        if (!Boolean.getBoolean("carpet.phase1.test")) return "";
        var test = new PhaseOneTest();
        try {
            if (part == Part.BASIC) {
                var level = MinecraftServer.getServer().overworld();
                if (GeneralCompatConfig.viewDistance >= 2) check(io.papermc.paper.FeatureHooks.getViewDistance(level) == GeneralCompatConfig.viewDistance, "view distance");
                if (GeneralCompatConfig.simulationDistance >= 2) check(io.papermc.paper.FeatureHooks.getSimulationDistance(level) == GeneralCompatConfig.simulationDistance, "simulation distance");
                if (Boolean.getBoolean("carpet.test.resume")) {
                    var bot = BotList.INSTANCE.getBotByName("PhaseBot");
                    check(bot != null && bot.isCarpetBot() && !bot.canOpenInventory() && bot.isResident(), "resume origin");
                    check(bot.getBotActions().stream().anyMatch(a -> a.getName().equals("attack")), "resume attack");
                    if (Boolean.getBoolean("carpet.phase2.test")) PhaseTwoTest.checkResume(bot);
                    Bukkit.getLogger().info("[PHASE1] PASS Carpet-only resume and attack after reboot");
                }
                test.rules();
                test.bots();
                if (Boolean.getBoolean("carpet.test.errors")) test.commandErrors();
                test.collisions();
                new PhaseOneBatchTwoTest(test).run();
            }
            if (part == Part.WORLD && Boolean.getBoolean("carpet.phase2.test")) {
                new PhaseTwoTest(test).run();
                new PhaseTwoInteractionTest(test).run();
                new PhaseTwoSpawnTest(test).run();
                new PhaseTwoWorldTest(test).run();
                // These fixtures have independent cleanup. Report every failure from one startup.
                AssertionError failures = new AssertionError("Phase 2 regression");
                for (Fixture fixture : List.<Fixture>of(new PhaseTwoUpdateTest(test)::run, new PhaseTwoRotationTest(test)::run,
                    new PhaseTwoTntTest(test)::run, new PhaseTwoLagSpawnTest(test)::run,
                    new PhaseTwoPistonTest(test)::run, new PhaseTwoPistonReloadTest(test)::run,
                    new PhaseTwoChestTest(test)::run, new PhaseTwoExplosionTest(test)::run, PhaseTwoPlayerSpawnTest::run)) {
                    try { fixture.run(); }
                    catch (Exception | AssertionError failure) { failures.addSuppressed(failure); }
                }
                if (failures.getSuppressed().length != 0) throw failures;
            }
            if (part == Part.FAKE && Boolean.getBoolean("carpet.phase2.test")) {
                new CompatFakeTest(test).run();
            }
            if (part == Part.INVENTORY && Boolean.getBoolean("carpet.phase2.test")) {
                new CompatGcaTest(test).run();
                new CompatLogTest(test).run();
                new CompatCounterTest(test).run();
            }
            AssertionError failures = new AssertionError(part + " regression");
            if (part == Part.SCRIPTS && Boolean.getBoolean("carpet.phase3.test") && org.leavesmc.leaves.carpet.CarpetScriptCommand.fullEnabled()) {
                try { CompatScarpetTest.run(); }
                catch (Exception | AssertionError failure) { failures.addSuppressed(failure); }
            } else if (part == Part.SCRIPTS && Boolean.getBoolean("carpet.phase3.test")) {
                for (Fixture fixture : List.<Fixture>of(new PhaseThreeScriptTest(test)::run,
                    new PhaseThreeEntityTest(test)::run, new PhaseThreeInventoryTest(test)::run,
                    new PhaseThreeScoreboardTest(test)::run, new PhaseThreeEnvironmentTest(test)::run)) {
                    try { fixture.run(); }
                    catch (Exception | AssertionError failure) { failures.addSuppressed(failure); }
                }
            }
            if (part == Part.GAMEPLAY && Boolean.getBoolean("carpet.phase4.test")) {
                for (Fixture fixture : List.<Fixture>of(new PhaseFourEnvironmentTest(test)::run, new PhaseFourPlantTest(test)::run,
                    new PhaseFourEndermanTest(test)::run, new PhaseFourResourceTest(test)::run,
                    new PhaseFourRedstoneTest(test)::run, new PhaseFourTntControlTest(test)::run, new PhaseFourVoidTest(test)::run,
                    new PhaseFourFoodTest(test)::run, new PhaseFourCooldownTest(test)::run, new PhaseFourMobTimingTest(test)::run,
                    new PhaseFourDimensionTest(test)::run, new PhaseFourExperienceTest(test)::run, new PhaseFourProjectileTest(test)::run,
                    new PhaseFourContainerTest(test)::run,
                    new PhaseFourTradeTest(test)::run,
                    new PhaseFourMobRulesTest(test)::run,
                    new PhaseFourBlockBehaviorTest(test)::run,
                    new PhaseFourExplosionEffectsTest(test)::run)) {
                    try { fixture.run(); }
                    catch (Exception | AssertionError failure) { failures.addSuppressed(failure); }
                }
            }
            if (failures.getSuppressed().length != 0) throw failures;
            if (part != Part.GAMEPLAY) return "";
            return "[PHASE1] PASS entity collision cap, piston, quasi, rail, TNT, sensor, tools, fluids, structure packets/filter, perf permission, placement, flight speed/drag, bot isolation, replenishment, replacement\n";
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            test.previous.forEach((name,value) -> {
                try { CarpetRuleRegistry.get(name).field().set(null, value); }
                catch (IllegalAccessException e) { throw new AssertionError(e); }
            });
        }
    }

    @FunctionalInterface private interface Fixture { void run() throws Exception; }

    private void rules() throws Exception {
        var level = MinecraftServer.getServer().overworld();
        var spawn = Bukkit.getWorlds().getFirst().getSpawnLocation();
        var pos = new BlockPos(spawn.getBlockX(), level.getMaxY() - 12, spawn.getBlockZ());
        for (int i = 0; i <= 14; i++) check(level.getBlockState(pos.east(i)).isAir(), "test space occupied");
        var power = pos.above(2).north();
        for (var block : List.of(power,pos.north(),pos.north().below())) check(level.getBlockState(block).isAir(), "power space occupied");
        try {
            for (int i = 1; i <= 13; i++) level.setBlock(pos.east(i), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (int limit : new int[]{12,13,1}) {
                set("pushLimit",limit);
                var resolver = new PistonStructureResolver(level,pos,Direction.EAST,true);
                check(resolver.resolve() == (limit == 13), "pushLimit " + limit);
            }
            level.setBlock(power,Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (int range : new int[]{0,1,2}) {
                set("quasiConnectivity",range);
                for (boolean piston : List.of(true,false)) check(GeneralCompatConfig.hasQuasiSignal(level,pos,piston) == (range == 2), "quasi " + range);
            }
            var rail = (PoweredRailBlock) Blocks.POWERED_RAIL;
            var signal = PoweredRailBlock.class.getDeclaredMethod("findPoweredRailSignal", net.minecraft.world.level.Level.class,
                BlockPos.class, net.minecraft.world.level.block.state.BlockState.class, boolean.class, int.class);
            signal.setAccessible(true);
            var railState = rail.defaultBlockState().setValue(PoweredRailBlock.POWERED,true);
            level.setBlock(pos.north().below(),Blocks.REDSTONE_BLOCK.defaultBlockState(),Block.UPDATE_CLIENTS);
            level.setBlock(pos.north(),railState,Block.UPDATE_CLIENTS);
            check(level.getBlockState(pos.north()).getValue(PoweredRailBlock.POWERED), "powered rail fixture");
            for (int range : new int[]{1,2}) {
                set("railPowerLimit",range);
                check((boolean) signal.invoke(rail,level,pos,railState,false,0) == (range == 2),"rail " + range);
            }
            var listener = new org.bukkit.event.Listener() {};
            var primes = new java.util.concurrent.atomic.AtomicInteger();
            Bukkit.getPluginManager().registerEvent(org.bukkit.event.block.TNTPrimeEvent.class,listener,
                org.bukkit.event.EventPriority.HIGHEST,(ignored,event) -> {
                    ((org.bukkit.event.block.TNTPrimeEvent) event).setCancelled(true);
                    primes.incrementAndGet();
                },org.bukkit.plugin.java.JavaPlugin.getPlugin(TestPlugin.class));
            try {
                level.setBlock(pos.north(),Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
                for (boolean disabled : List.of(true,false)) {
                    set("tntDoNotUpdate", disabled);
                    level.setBlock(pos.north(),Blocks.TNT.defaultBlockState(),Block.UPDATE_CLIENTS);
                    check(primes.get()==(disabled ? 0 : 1),"TNT placement " + disabled);
                    level.setBlock(pos.north(),Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
                }
            } finally { org.bukkit.event.HandlerList.unregisterAll(listener); }
        } finally {
            for (int i = 1; i <= 13; i++) level.setBlock(pos.east(i), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (BlockPos block : List.of(power,pos.north(),pos.north().below())) level.setBlock(block,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
        }
        var sensor = new SculkSensorBlockEntity(pos,Blocks.SCULK_SENSOR.defaultBlockState());
        sensor.rangeOverride = 7;
        set("sculkSensorRange",22);
        check(sensor.getVibrationUser().getListenerRadius()==22,"sensor");
        set("sculkSensorRange",8);
        check(sensor.getVibrationUser().getListenerRadius()==7,"Paper range");
        var pick = new ItemStack(Items.DIAMOND_PICKAXE);
        set("missingTools",false);
        float normal = pick.getDestroySpeed(Blocks.GLASS.defaultBlockState());
        set("missingTools",true);
        check(pick.getDestroySpeed(Blocks.GLASS.defaultBlockState()) > normal,"glass");
        var fluid = FlowingFluid.class.getDeclaredMethod("canHoldAnyFluid",net.minecraft.world.level.block.state.BlockState.class);
        fluid.setAccessible(true);
        for (boolean enabled : List.of(false,true)) {
            set("liquidDamageDisabled",enabled);
            check((boolean) fluid.invoke(null,Blocks.TORCH.defaultBlockState()) != enabled,"fluid");
        }
        set("structureBlockIgnored","minecraft:stone");
        check(GeneralCompatConfig.structureIgnoredBlocks(List.of(Blocks.GLASS)).containsAll(List.of(Blocks.STONE,Blocks.GLASS,Blocks.STRUCTURE_VOID)),"structure ignored");
        var packet = new ServerboundSetStructureBlockPacket(pos, StructureBlockEntity.UpdateType.UPDATE_DATA, StructureMode.SAVE,
            "test", new BlockPos(-90,0,0), new Vec3i(90,2,3), Mirror.NONE, Rotation.NONE, "",false,false,false,false,1,0);
        for (int limit : new int[]{48,64,200}) {
            set("structureBlockLimit",limit);
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ServerboundSetStructureBlockPacket.STREAM_CODEC.encode(buf, packet);
                if (limit==200) for (int v : new int[]{-220,0,0,220,2,3}) buf.writeInt(v);
                var read = ServerboundSetStructureBlockPacket.STREAM_CODEC.decode(buf);
                check(read.getOffset().getX()==-limit && read.getSize().getX()==limit && !buf.isReadable(),"structure packet " + limit);
            } finally { buf.release(); }
        }
    }

    // Exercise the actual command error renderer without registering a command on the server.
    private void commandErrors() throws Exception {
        var server = MinecraftServer.getServer();
        var dispatcher = new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();
        dispatcher.register(net.minecraft.commands.Commands.literal("selftest_expected_error")
            .executes(ctx -> { throw new IllegalStateException("Expected test exception"); }));
        var output = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        var source = server.createCommandSourceStack().withSource(new net.minecraft.commands.CommandSource() {
            public void sendSystemMessage(net.minecraft.network.chat.Component message) { output.add(message); }
            public boolean acceptsSuccess() { return false; }
            public boolean acceptsFailure() { return true; }
            public boolean shouldInformAdmins() { return false; }
            public org.bukkit.command.CommandSender getBukkitSender(net.minecraft.commands.CommandSourceStack stack) {
                return Bukkit.getConsoleSender();
            }
        });
        for (boolean enabled : List.of(false,true)) {
            set("superSecretSetting",enabled);
            output.clear();
            server.getCommands().performCommand(dispatcher.parse("selftest_expected_error",source),"selftest_expected_error");
            var hover = (net.minecraft.network.chat.HoverEvent.ShowText) output.getFirst().getSiblings().getFirst().getStyle().getHoverEvent();
            check(hover.value().getString().contains("PhaseOneTest.java") == enabled,"error hover " + enabled);
        }
        Bukkit.getLogger().info("[PHASE1] PASS superSecretSetting toggles stack frames in failure hover");
    }

    private void collisions() throws Exception {
        var world = Bukkit.getWorlds().getFirst();
        var pos = world.getSpawnLocation().clone().add(0,8,0);
        var pigs = new java.util.ArrayList<org.bukkit.entity.Pig>();
        try {
            for (int i = 0; i < 3; i++) pigs.add(world.spawn(pos,org.bukkit.entity.Pig.class));
            var subject = ((org.bukkit.craftbukkit.entity.CraftPig) pigs.getFirst()).getHandle();
            check(subject.isPushable(),"collision fixture must be in a ticking chunk");
            var count = net.minecraft.world.entity.Entity.class.getDeclaredField("numCollisions");
            var push = net.minecraft.world.entity.LivingEntity.class.getDeclaredMethod("pushEntities");
            count.setAccessible(true);
            push.setAccessible(true);
            for (int limit : new int[]{1,2}) {
                set("maxEntityCollisions",limit);
                count.setInt(subject,0);
                push.invoke(subject);
                check(count.getInt(subject)==limit,"entity collision limit " + limit);
            }
        } finally { pigs.forEach(org.bukkit.entity.Entity::remove); }
    }

    private void bots() throws Exception {
        var list = BotList.INSTANCE;
        var spawn = Bukkit.getWorlds().getFirst().getSpawnLocation();
        var leaves = BotCreateState.builder("TestLeaf",spawn).build().createNow();
        var carpet = list.createNewBot(BotCreateState.builder("TestCarp",spawn).build(),true);
        try {
            check(!leaves.isCarpetBot() && carpet.isCarpetBot(),"origin");
            var dispatcher = MinecraftServer.getServer().getCommands().getDispatcher();
            var levelTwo = leaves.createCommandSourceStack().withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER);
            for (int permission : new int[]{4,2}) {
                set("perfPermissionLevel",permission);
                check(dispatcher.getRoot().getChild("perf").canUse(levelTwo) == (permission==2),"perf " + permission);
            }
            carpet.setYRot(0);
            carpet.setYHeadRot(90);
            carpet.setXRot(0);
            for (boolean fix : List.of(false,true)) {
                set("placementRotationFix",fix);
                check(Direction.orderedByNearest(carpet)[0]==(fix ? Direction.SOUTH : Direction.WEST),"placement " + fix);
            }
            var friction = net.minecraft.world.entity.LivingEntity.class.getDeclaredMethod("getFrictionInfluencedSpeed",float.class);
            friction.setAccessible(true);
            carpet.setOnGround(false);
            carpet.getAbilities().flying=true;
            set("creativeFlySpeed",1.0);
            float normal = (float) friction.invoke(carpet,1.0f);
            set("creativeFlySpeed",2.0);
            check(normal>0 && (float) friction.invoke(carpet,1.0f)==normal*2,"flight speed");
            set("creativeFlyDrag",0.5);
            carpet.setDeltaMovement(0.2,0,0);
            carpet.travel(net.minecraft.world.phys.Vec3.ZERO);
            check(Math.abs(carpet.getDeltaMovement().x - 0.1)<0.0001,"air drag");
            carpet.getAbilities().flying=false;
            boolean original = LeavesConfig.modify.fakeplayer.canOpenInventory;
            set("openFakePlayerInventory",!original);
            check(leaves.canOpenInventory()==original && carpet.canOpenInventory()!=original,"inventory");
            set("fakePlayerResident",!LeavesConfig.modify.fakeplayer.canResident);
            check(leaves.isResident()!=carpet.isResident(),"resident");
            for (boolean enabled : List.of(false,true)) {
                set("fakePlayerAutoReplenishment",enabled);
                set("fakePlayerAutoReplaceTool",enabled);
                for (var bot : List.of(leaves,carpet)) {
                    bot.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.STONE,2));
                    bot.getInventory().setItem(9,new ItemStack(Items.STONE,40));
                    bot.updateItemInHand(InteractionHand.MAIN_HAND);
                    check((bot.getMainHandItem().getCount()>2)==(enabled || bot==leaves),"replenish");
                    var tool = new ItemStack(Items.IRON_PICKAXE);
                    tool.setDamageValue(tool.getMaxDamage()-4);
                    bot.setItemInHand(InteractionHand.MAIN_HAND,tool);
                    bot.getInventory().setItem(9,new ItemStack(Items.IRON_PICKAXE));
                    bot.updateItemInHand(InteractionHand.MAIN_HAND);
                    check((bot.getMainHandItem().getDamageValue()==0)==(enabled || bot==leaves),"replace");
                    bot.getInventory().clearContent();
                }
            }
        } finally {
            for (var bot : new org.leavesmc.leaves.bot.ServerBot[]{leaves,carpet}) if (bot!=null) {
                bot.getInventory().clearContent();
                list.removeBot(bot,BotRemoveEvent.RemoveReason.INTERNAL,null,false,false);
            }
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
