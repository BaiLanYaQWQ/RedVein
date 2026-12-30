package leavestest;

import org.bukkit.Bukkit;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public class TestPlugin extends JavaPlugin {
    private CompatApiTest apiTest;

    @Override
    public void onDisable() {
        if (apiTest != null) apiTest.disabled();
    }

    @Override
    public void onEnable() {
        if (Boolean.getBoolean("carpet.testWire")) {
            apiTest = new CompatApiTest(this);
            apiTest.start();
            Bukkit.getPluginManager().registerEvents(new CompatScarpetEventsTest(), this);
        }
        Bukkit.getPluginManager().registerEvents(new CarpetTest(), this);
        // LivingEntity.isPushable() requires an entity-ticking chunk even on an empty server.
        var spawn = Boolean.getBoolean("carpet.phase1.test") ? Bukkit.getWorlds().getFirst().getSpawnLocation().getChunk() : null;
        boolean force = spawn != null && !spawn.isForceLoaded();
        if (force) spawn.setForceLoaded(true);
        // The in-world fixtures can each load chunks or synchronously persist a player.
        // Yield between groups, with all temporary rules restored, so the watchdog checks real stalls.
        new org.bukkit.scheduler.BukkitRunnable() {
            private final java.util.Iterator<PhaseOneTest.Part> parts = List.of(PhaseOneTest.Part.values()).iterator();
            private StringBuilder summary;

            @Override public void run() {
                boolean next = false;
                try {
                    if (summary == null) {
                        summary = report();
                        next = Boolean.getBoolean("carpet.phase1.test");
                    } else {
                        summary.append(PhaseOneTest.run(parts.next()));
                        next = parts.hasNext();
                    }
                    if (!next) finish(summary);
                } finally {
                    if (!next) {
                        cancel();
                        if (force) spawn.setForceLoaded(false);
                    }
                }
            }
        }.runTaskTimer(this, 40L, 1L);
    }

    private StringBuilder report() {
        StringBuilder sb = new StringBuilder("\n========== LEAVES SELFTEST ==========\n");
        sb.append("[1] /bot 权限节点注册情况:\n");
        List<String> botPerms = new ArrayList<>();
        for (Permission p : Bukkit.getPluginManager().getPermissions()) {
            if (p.getName().toLowerCase().contains("bot")) {
                botPerms.add("    " + p.getName() + " -> default=" + p.getDefault());
            }
        }
        if (botPerms.isEmpty()) {
            sb.append("    (无 bot 相关权限节点，说明 /bot 未注册)\n");
        } else {
            botPerms.stream().sorted().forEach(s -> sb.append(s).append("\n"));
        }

        sb.append("[2] 默认值检查 (应为 FALSE 或 OP):\n");
        String[] keys = {"bukkit.command.bot", "bukkit.command.bot.create", "bukkit.command.bot.list",
                         "leaves.command.bot", "leaves.command.bot.create"};
        for (String k : keys) {
            Permission p = Bukkit.getPluginManager().getPermission(k);
            sb.append("    ").append(k).append(" -> ")
              .append(p == null ? "未注册" : p.getDefault().toString()).append("\n");
        }

        sb.append("[3] 假人状态:\n");
        sb.append("    fakeplayer.enable=" + org.leavesmc.leaves.LeavesConfig.modify.fakeplayer.enable
                + "  canUseAction=" + org.leavesmc.leaves.LeavesConfig.modify.fakeplayer.canUseAction
                + "  canOpenInventory=" + org.leavesmc.leaves.LeavesConfig.modify.fakeplayer.canOpenInventory + "\n");

        sb.append(CarpetTest.run());
        return sb;
    }

    private void finish(StringBuilder sb) {
        sb.append(leavestest.PermTest.run());
        sb.append(leavestest.ButtonTest.run());
        leavestest.UseTest.run(this, sb);
        sb.append("=====================================");
        Bukkit.getLogger().info(sb.toString());
        java.io.File out = new java.io.File("selftest-result.txt");
        try { java.nio.file.Files.writeString(out.toPath(), sb.toString()); } catch (Exception ignored) {}
    }
}
