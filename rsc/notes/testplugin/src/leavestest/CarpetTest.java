package leavestest;

import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.permissions.PermissionDefault;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetCompatCommand;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetOrgFinder;
import org.leavesmc.leaves.carpet.CarpetRuleMetadata;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;
import org.leavesmc.leaves.protocol.core.LeavesProtocolManager;

import java.util.Set;

public final class CarpetTest implements Listener {
    static final Set<String> ORG_HIDDEN = Set.of(
        "applyToolEffectsImmediately", "forceRestock", "autoSyncPlayerStatus", "totemOfUndyingInvincibleTime",
        "experienceOrbMerge", "quickShulker", "disableFurnaceDropExperience", "itemPickupRangeExpand",
        "itemPickupRangeExpandPlayerControl", "truePeacefulMode", "fakePlayerAutoRestock", "noToolBreak"
    );

    private static void namespaces() {
        var root = net.minecraft.server.MinecraftServer.getServer().getCommands().getDispatcher().getRoot();
        // Lophine 26.3 roots and the 26.4.1 /possess alias are added after the vanilla command snapshot.
        var names = Set.of(
            "@", "amsUpdateSuppressionCrashFixForceMode", "amsloc", "amsp", "anvilInteractionDisabled",
            "blockChunkloader", "carpet", "carpetExtensionModWikiHyperlink", "creeper", "customAntiFireItems",
            "customBlockBlastResistance", "customBlockHardness", "customCommandPermissionLevel",
            "customMovableBlock", "distance", "draw", "finder", "getClientPlayerFps", "getHeldItemID",
            "getPlayerSkull", "getSaveSize", "getSystemInfo", "goto", "here", "info", "itemshadowing", "killMe",
            "leader", "lifetime", "locations", "log", "mail", "manipulate", "navigate", "orange", "perimeterinfo",
            "pings", "player", "playerAction", "playerChunkLoading", "playerManager",
            "playerNoNetherPortalTeleport", "playerPose", "possess", "possession", "profile", "raid", "raycast", "refresh",
            "removeentity", "ruleSearch", "sleep", "spawn", "spectator", "speedtest", "track", "where",
            "xcounter", "xpTransfer"
        );
        for (String original : names) {
            var name = org.leavesmc.leaves.carpet.CarpetOrgCommandSettings.availableName(original);
            var node = root.getChild(name);
            var alias = root.getChild("carpet:" + name);
            check(node != null && alias != null, "native namespace " + name);
            String permission = "minecraft.command." + original.toLowerCase(java.util.Locale.ROOT);
            var registered = Bukkit.getPluginManager().getPermission(permission);
            check(registered != null && registered.getDefault() == PermissionDefault.OP, "missing default " + permission);
            check(permission.equals(org.bukkit.craftbukkit.command.VanillaCommandWrapper.getPermission(alias)), "mapped permission for " + name);
            if (!original.equals("carpet")) {
                check(permission.equals(org.bukkit.craftbukkit.command.VanillaCommandWrapper.getPermission(node)), "permission for " + name);
            }
            check(alias.getRedirect() != null || alias.getChildren().size() == node.getChildren().size(), "namespace arguments " + name);
            if (!name.equals("carpet")) check(root.getChild("minecraft:" + name) != null, "Leaves namespace " + name);
        }
        for (String name : Set.of("script", "tick", "counter", "stop", "give")) {
            check(root.getChild("carpet:" + name) == null && root.getChild("minecraft:" + name) != null, "unexpected alias " + name);
        }
        Bukkit.getLogger().info("[CARPET] PASS " + names.size() + " namespaced roots, native aliases and vanilla exclusions");
    }

    private static void hiddenCommands(boolean enabled) {
        var sender = Bukkit.getConsoleSender();
        var cause = CarpetRuleChangeEvent.Cause.COMMAND;
        check(CarpetRuleMetadata.categories().contains("hidden") == enabled, "hidden category");
        if (enabled) {
            check(CarpetCompatCommand.run(sender, "list hidden", cause, line -> {}) == ORG_HIDDEN.size(), "hidden list");
        }
        for (String name : ORG_HIDDEN) {
            check(CarpetRuleRegistry.isAvailable(name) == enabled, "availability " + name);
            if (enabled) {
                check(CarpetCompatCommand.run(sender, name, cause, line -> {}) == 1, "visible " + name);
                continue;
            }
            var binding = CarpetRuleRegistry.get(name);
            var value = CarpetRuleRegistry.format(binding.value());
            var saved = CarpetConfigLifecycle.savedValue(name);
            for (String input : java.util.List.of(name, name + " " + value, "setDefault " + name + " " + CarpetRuleRegistry.format(saved))) {
                try {
                    CarpetCompatCommand.run(sender, input, cause, line -> {}, false);
                    throw new AssertionError("accepted hidden command " + input);
                } catch (IllegalArgumentException expected) {}
            }
            check(saved.equals(CarpetConfigLifecycle.savedValue(name)) && value.equals(CarpetRuleRegistry.format(binding.value())),
                "hidden command changed " + name);
        }
    }

    @EventHandler
    public void onCommand(org.bukkit.event.player.PlayerCommandPreprocessEvent event) {
        if (!Boolean.getBoolean("carpet.testWire")) return;
        if (event.getMessage().equals("/rsc_test_cancel")) event.setCancelled(true);
        if (event.getMessage().equals("/rsc_test_redirect")) event.setMessage("/time query gametime");
    }

    @EventHandler
    public void onChange(CarpetRuleChangeEvent event) {
        Bukkit.getLogger().info("[CARPET-EVENT] " + event.getCause() + " " + event.getRuleName()
            + " " + event.getPreviousValue() + " -> " + event.getValue() + " main=" + Bukkit.isPrimaryThread());
    }

    public static String run() {
        if (Boolean.getBoolean("carpet.testPaperStartup")) {
            var build = io.papermc.paper.ServerBuildInfo.buildInfo();
            check("RedVein".equals(Bukkit.getName()) && "RedVein".equals(build.brandName())
                && "redvein:redvein".equals(build.brandId().asString()), "RedVein server brand");
            check(build.isBrandCompatible(net.kyori.adventure.key.Key.key("leavesmc:leaves"))
                && build.isBrandCompatible(io.papermc.paper.ServerBuildInfo.BRAND_PAPER_ID)
                && !build.isBrandCompatible(net.kyori.adventure.key.Key.key("other:server")), "compatible parent brands");
            check("RedVein".equals(net.minecraft.server.MinecraftServer.getServer().getServerModName()),
                "Minecraft client brand");
            check(CarpetServerProtocol.VERSION.startsWith("carpet-redvein-"), "Carpet server version");
            Bukkit.getLogger().info("[REDVEIN] PASS Minecraft, Bukkit, Paper, Leaves and Carpet brands");
            check(System.getProperty("paper.disableStartupVersionCheck") == null, "unexpected JVM override");
            check(!io.papermc.paper.configuration.GlobalConfiguration.get().updateChecker.enabled, "startup update checker enabled");
            Bukkit.getLogger().info("[PAPER] PASS startup version check disabled by configuration without a JVM override");
        }
        String conflict = System.getProperty("carpet.test.aliasConflict");
        if (conflict != null) {
            var root = net.minecraft.server.MinecraftServer.getServer().getCommands().getDispatcher().getRoot();
            var settings = org.leavesmc.leaves.carpet.CarpetOrgCommandSettings.availableName("playerAction");
            check(root.getChild("playerAction") != null && settings.equals("playerAction"), "alias fallback");
            check(root.getChild(conflict) != null && root.getChild("rsc_unique_alias") == null, "reject entire alias group");
            Bukkit.getLogger().info("[ORG] PASS collision with " + conflict + " preserved original command roots");
        }
        var names = CarpetRuleRegistry.names();
        check(names.size() == 495 && names.containsAll(Set.of("removed", "pushLimit", "creativeNoClip",
            "commandPlayer", "hopperCountersUnlimitedSpeed", "largeShulkerBox", "commandFinder")), "registry");
        check(Bukkit.getPluginManager().getPermission("leaves.command.carpet").getDefault() == PermissionDefault.OP, "permission");
        boolean hiddenEnabled = CarpetOrgFinder.hidden();
        var available = CarpetRuleRegistry.availableNames();
        var expectedNames = new java.util.TreeSet<>(names);
        if (!hiddenEnabled) expectedNames.removeAll(ORG_HIDDEN);
        check(available.equals(expectedNames), "visible rule inventory");
        hiddenCommands(hiddenEnabled);
        namespaces();
        var data = new CompoundTag();
        CarpetServerProtocol.CarpetRules.write(data);
        var rules = data.getCompound("Rules").orElseThrow();
        int restart = 0;
        for (String name : names) {
            var binding = CarpetRuleRegistry.get(name);
            if (binding.restart()) restart++;
            check(binding.parse(CarpetRuleRegistry.format(binding.defaultValue())).equals(binding.defaultValue()), "default: " + name);
            check(CarpetConfigLifecycle.savedValue(name) != null, "saved: " + name);
            if (name.equals("removed") || !available.contains(name)) continue;
            var nbt = rules.getCompound(name).orElseThrow();
            String expected = CarpetRuleRegistry.format(binding.value());
            if (name.equals("tickCommandPermission")) {
                expected = Integer.toString(org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig.normalizedTickCommandPermission());
            }
            if (name.equals("language") && expected.equals("auto")) {
                String server = LeavesConfig.mics.serverLang;
                expected = Set.of("en_us", "zh_cn", "zh_tw", "fr_fr", "pt_br", "es_ar").contains(server) ? server : "en_us";
                check(CarpetConfigLifecycle.savedValue(name).equals("auto"), "wire must not change saved language");
            }
            check(nbt.getString("Rule").orElseThrow().equals(name) && nbt.getString("Value").orElseThrow()
                .equals(expected), "sync: " + name);
        }
        check(restart == 2 && !rules.contains("removed") && rules.size() == (hiddenEnabled ? 903 : 879)
            && rules.contains("avoidAnvilTooExpensive") && rules.contains("pcaSyncPlayerEntity")
            && rules.contains("pcaSyncProtocol"), "wire inventory " + rules.size());
        var identities = new java.util.HashSet<String>();
        for (String wireKey : rules.keySet()) {
            var entry = rules.getCompound(wireKey).orElseThrow();
            var name = entry.getString("Rule").orElseThrow();
            check(hiddenEnabled || !ORG_HIDDEN.contains(name), "hidden wire entry " + name);
            String identity = entry.getString("Manager").orElseThrow() + "/" + name;
            check(identities.add(identity), "duplicate manager/rule " + identity);
        }
        check(CarpetCompatCommand.run(Bukkit.getConsoleSender(), "list", CarpetRuleChangeEvent.Cause.COMMAND,
            line -> {}) == available.size(), "list");
        check(names.stream().filter(name -> !CarpetRuleRegistry.implemented(name)).toList().equals(java.util.List.of("removed")),
            "only the removed placeholder should be omitted");
        check(!CarpetRuleRegistry.implemented("notAnUpstreamRule"), "unknown rule incorrectly listed");
        check(CarpetCompatCommand.run(Bukkit.getConsoleSender(), "list implemented", CarpetRuleChangeEvent.Cause.COMMAND,
            line -> {}) == available.stream().filter(CarpetRuleRegistry::implemented).count(), "implemented filter");
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            LeavesProtocolManager.encode(buffer, new CarpetServerProtocol.CarpetPayload(data));
            int bytes = buffer.readableBytes();
            var packet = LeavesProtocolManager.decode(buffer.readIdentifier(), buffer);
            check(packet instanceof CarpetServerProtocol.CarpetPayload full && full.nbt().equals(data), "hello roundtrip");
            buffer.clear();
            var edit = new CompoundTag();
            edit.putString("Rule", "pushLimit");
            edit.putString("Value", "13");
            LeavesProtocolManager.encode(buffer, new CarpetServerProtocol.RulePayload(edit));
            check(LeavesProtocolManager.decode(buffer.readIdentifier(), buffer) instanceof CarpetServerProtocol.RulePayload rule
                && rule.nbt().equals(edit), "rule roundtrip");
            return "[CARPET] PASS 495 entries, 494 logical rules, " + identities.size() + " wire identities incl. PCA, restart=2, NBT=" + bytes + " bytes\n";
        } finally {
            buffer.release();
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
