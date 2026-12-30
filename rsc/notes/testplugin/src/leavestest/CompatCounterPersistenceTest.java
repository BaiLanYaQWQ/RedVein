package leavestest;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.CarpetCompatCommand;
import org.leavesmc.leaves.carpet.CarpetConfigLifecycle;
import org.leavesmc.leaves.carpet.CarpetRuleRegistry;
import org.leavesmc.leaves.config.AtomicConfigFile;
import org.leavesmc.leaves.config.GlobalConfigManager;
import org.leavesmc.leaves.config.LeavesConfigComments;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;

import static leavestest.CompatCounterTest.check;

/** Opt-in empty flat server. Redirect configuration writes to private temporary files during this tick. */
final class CompatCounterPersistenceTest {
    private CompatCounterPersistenceTest() {}

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static void run() throws Exception {
        if (!Boolean.getBoolean("carpet.test.config.writes")) return;
        check(Bukkit.isPrimaryThread() && Bukkit.getOnlinePlayers().isEmpty(), "configuration test fixture");
        var leavesFile = field(LeavesConfig.class, "configFile");
        var carpetFile = field(CarpetConfigLifecycle.class, "file");
        var carpetYaml = field(CarpetConfigLifecycle.class, "yaml");
        var oldLeaves = LeavesConfig.config;
        var oldGeneral = (YamlConfiguration) carpetYaml.get(null);
        var oldLeavesFile = leavesFile.get(null);
        var oldCarpetFile = carpetFile.get(null);
        Path dir = Files.createTempDirectory("leaves-config-test-");
        Path target = dir.resolve("data.yml");
        Path leaves = dir.resolve("leaves.yml");
        Path general = dir.resolve("general.yml");
        Path migration = dir.resolve("migration.yml");
        try {
            boolean posix = Files.getFileStore(dir).supportsFileAttributeView("posix");
            if (posix) {
                Files.createSymbolicLink(leaves, target.getFileName());
                Files.createSymbolicLink(general, leaves);
            }
            leavesFile.set(null, leaves.toFile());
            carpetFile.set(null, general);
            LeavesConfig.saveChecked();
            String first = Files.readString(leaves);
            check(first.startsWith("# " + LeavesConfig.CONFIG_HEADER)
                && first.contains("# 是否允许生存模式下的玩家在物品栏中无箭矢")
                && first.contains("# 是否开启 Carpet 客户端握手")
                && first.contains("# 仅在启用 Carpet 协议后加载完整 Scarpet。"), "Leaves comments");
            LeavesConfigComments.inject(leaves.toFile());
            check(first.equals(Files.readString(leaves)), "comment formatting is idempotent");
            var loaded = new YamlConfiguration();
            loaded.load(leaves.toFile());
            check(loaded.get("settings.modify.bow-infinity-fix").equals(LeavesConfig.modify.bowInfinityFix),
                "non-carpet value");
            if (posix) {
                Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-r-----"));
                var before = Files.readAttributes(target, PosixFileAttributes.class);
                AtomicConfigFile.write(general, "probe: 1\n");
                var after = Files.readAttributes(target, PosixFileAttributes.class);
                check(Files.readSymbolicLink(leaves).equals(target.getFileName()) && Files.readSymbolicLink(general).equals(leaves)
                    && Files.readString(target).equals("probe: 1\n"), "relative and absolute link chain");
                check(before.permissions().equals(after.permissions()) && before.owner().equals(after.owner())
                    && before.group().equals(after.group()), "access attributes");
                LeavesConfig.saveChecked();
                check(first.equals(Files.readString(target)), "repeat save through link");
                Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("r--r-----"));
                try {
                    if (!Files.isWritable(target)) {
                        try {
                            AtomicConfigFile.write(general, "readonly");
                            throw new AssertionError("read-only target replaced");
                        } catch (java.nio.file.AccessDeniedException expected) {}
                    }
                } finally {
                    Files.setPosixFilePermissions(target, before.permissions());
                }
            }
            try {
                AtomicConfigFile.write(leaves, "broken" + (char) 0xD800);
                throw new AssertionError("malformed data accepted");
            } catch (CharacterCodingException expected) {}
            check(first.equals(Files.readString(leaves)), "failed encoding changed original");
            carpetFile.set(null, migration);
            legacyRules(migration, oldGeneral);
            String oldTitle = "Leaves Carpet Phase 2。未移植的行为仅保存和同步规则。";
            String rscTitle = "RSC-Leaves Carpet。默认隐藏的 Org 规则也会保存在此文件。";
            for (String title : List.of(oldTitle, rscTitle, oldTitle + " (custom)", rscTitle + " (custom)")) {
                var config = new YamlConfiguration();
                config.loadFromString(oldGeneral.saveToString());
                config.options().setHeader(List.of(title, "user note"));
                config.save(migration.toFile());
                CarpetConfigLifecycle.prepareReload();
                String expected = title.equals(oldTitle) || title.equals(rscTitle) ? "RedVein Carpet。默认隐藏的 Org 规则也会保存在此文件。" : title;
                check(Files.readString(migration).startsWith("# " + expected + "\n# user note\n"), "exact header migration");
            }
            var stale = new YamlConfiguration();
            stale.loadFromString(oldGeneral.saveToString());
            stale.options().setHeader(List.of(oldTitle, "preserve this"));
            stale.save(migration.toFile());
            String untouched = Files.readString(migration);
            for (Path corrupt : List.of(leaves, migration)) {
                byte[] previous = Files.readAllBytes(corrupt);
                byte[] invalid = { '#', ' ', (byte) 0xff, '\n' }; // A comment must fail before YAML can ignore it.
                try {
                    Files.write(corrupt, invalid);
                    try {
                        LeavesConfig.reload();
                        throw new AssertionError("invalid UTF-8 accepted: " + corrupt);
                    } catch (IllegalArgumentException expected) {
                        check(expected.getMessage().contains(corrupt.toString())
                            && expected.getMessage().contains("Invalid UTF-8")
                            && expected.getMessage().contains("backup"), "encoding repair instructions");
                    }
                    check(Arrays.equals(invalid, Files.readAllBytes(corrupt))
                        && LeavesConfig.config == oldLeaves && carpetYaml.get(null) == oldGeneral, "corrupt file or memory changed");
                    check(corrupt.equals(leaves) ? Files.readString(migration).equals(untouched)
                        : Files.readString(leaves).equals(first), "invalid UTF-8 changed companion file");
                } finally {
                    Files.write(corrupt, previous);
                }
            }
            AtomicConfigFile.write(leaves, "settings: [\n");
            try {
                LeavesConfig.reload();
                throw new AssertionError("malformed Leaves YAML accepted");
            } catch (IllegalArgumentException expected) {}
            check(LeavesConfig.config == oldLeaves && carpetYaml.get(null) == oldGeneral
                && Files.readString(migration).equals(untouched), "invalid primary file changed secondary or memory");
            AtomicConfigFile.write(leaves, first);
            if (posix) {
                Files.setPosixFilePermissions(migration, PosixFilePermissions.fromString("r--r-----"));
                try {
                    if (!Files.isWritable(migration)) {
                        CarpetConfigLifecycle.prepareReload();
                        check(Files.readString(migration).equals(untouched), "read-only header migration");
                    }
                } finally {
                    Files.setPosixFilePermissions(migration, PosixFilePermissions.fromString("rw-r-----"));
                }
            }
            AtomicConfigFile.write(migration, "carpet: [\n");
            try {
                LeavesConfig.reload();
                throw new AssertionError("malformed Carpet YAML accepted");
            } catch (IllegalArgumentException expected) {}
            check(LeavesConfig.config == oldLeaves && carpetYaml.get(null) == oldGeneral
                && Files.readString(leaves).equals(first), "invalid secondary file changed primary or memory");
            leavesFile.set(null, dir.toFile());
            carpetFile.set(null, dir);
            failed(oldLeaves, oldGeneral, IOException.class);
            leavesFile.set(null, leaves.toFile());
            carpetFile.set(null, general);
            var broken = new YamlConfiguration() {
                @Override public String saveToString() { throw new IllegalStateException("test serializer"); }
            };
            LeavesConfig.config = broken;
            carpetYaml.set(null, broken);
            failed(broken, broken, IllegalStateException.class);
            check(first.equals(Files.readString(leaves)), "failed save changed original");
            try (var files = Files.list(dir)) {
                check(files.noneMatch(path -> path.toString().endsWith(".tmp")), "temporary file leak");
            }
        } finally {
            LeavesConfig.config = oldLeaves;
            carpetYaml.set(null, oldGeneral);
            leavesFile.set(null, oldLeavesFile);
            carpetFile.set(null, oldCarpetFile);
            for (var file : List.of(general, leaves, target, migration, dir)) Files.deleteIfExists(file);
        }
        Bukkit.getLogger().info("[COUNTER] PASS atomic configuration, comments, read-only migration, two-file validation, access, symlinks, strict UTF-8 read/write and rollback");
    }

    private static void legacyRules(Path file, YamlConfiguration original) throws Exception {
        String recording = "org.recordServerCommand";
        String old = "org.recordPlayerCommand";
        String older = "general.recordPlayerCommand";
        String height = "tis.naturalSpawningUse13Heightmap";
        String extra = height + "Extra";
        String dispenser = "tis.dispenserNoItemCost";
        String dropper = "tis.dropperNoItemCost";
        var config = new YamlConfiguration();
        config.loadFromString(original.saveToString());
        config.set(recording, null);
        config.set(old, true);
        config.set(older, false);
        config.set(dispenser, true);
        config.set(dropper, null);
        config.set(height, null);
        config.set(extra, null);
        config.set("tis.natualSpawningUse13Heightmap", true);
        config.set("tis.natualSpawningUse13HeightmapExtra", "true");
        config.save(file.toFile());
        CarpetConfigLifecycle.prepareReload();
        config.load(file.toFile());
        check("all".equals(config.get(recording)) && !config.contains(old) && !config.contains(older),
            "Org command recording migration and section priority");
        check(config.getBoolean(dropper) && config.getBoolean(height) && config.getBoolean(extra),
            "split TIS item cost and legacy heightmap spelling");
        String once = Files.readString(file);
        CarpetConfigLifecycle.prepareReload();
        check(once.equals(Files.readString(file)), "Carpet migration repeated");

        config.set(old, true);
        config.set(recording, "only_player");
        config.set(dropper, false);
        config.set(extra, false);
        config.save(file.toFile());
        CarpetConfigLifecycle.prepareReload();
        config.load(file.toFile());
        check("only_player".equals(config.get(recording)) && !config.contains(old)
                && Boolean.FALSE.equals(config.get(dropper)) && Boolean.FALSE.equals(config.get(extra)),
            "explicit rules take precedence");

        config.set(recording, null);
        config.set(older, "FaLsE");
        config.set(old, "invalid");
        config.save(file.toFile());
        CarpetConfigLifecycle.prepareReload();
        config.load(file.toFile());
        check("false".equals(config.get(recording)) && "invalid".equals(config.get(old)) && !config.contains(older),
            "quoted legacy false and unknown input retention");
        config.set(old, true);
        config.set(recording, "invalid");
        config.save(file.toFile());
        String before = Files.readString(file);
        try {
            CarpetConfigLifecycle.prepareReload();
            throw new AssertionError("invalid current rule silently replaced");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(recording) && Files.readString(file).equals(before),
                "migration persisted before validation");
        }
    }

    private static void failed(YamlConfiguration leaves, YamlConfiguration general, Class<? extends Exception> cause) {
        for (String name : List.of("fakePlayerHeal", "hopperCountersUnlimitedSpeed")) {
            var binding = CarpetRuleRegistry.get(name);
            boolean shared = name.equals("hopperCountersUnlimitedSpeed");
            String path = shared ? "settings.modify.hopper-counter.unlimited-speed" : binding.path();
            var yaml = shared ? leaves : general;
            Object raw = yaml.get(path, null);
            Object saved = CarpetConfigLifecycle.savedValue(name);
            Object live = binding.value();
            reject(() -> CarpetCompatCommand.run(Bukkit.getConsoleSender(), "setDefault " + name + " " + !(boolean) saved,
                Cause.COMMAND, line -> {}), cause);
            check(java.util.Objects.equals(raw, yaml.get(path, null)) && live.equals(binding.value())
                && saved.equals(CarpetConfigLifecycle.savedValue(name)), "rollback " + name);
        }
        var ordinary = GlobalConfigManager.getVerifiedConfig("modify.bow-infinity-fix");
        Object raw = leaves.get(ordinary.path(), null);
        boolean value = (boolean) ordinary.get();
        reject(() -> ordinary.set(Boolean.toString(!value)), cause);
        check(ordinary.get().equals(value) && java.util.Objects.equals(raw, leaves.get(ordinary.path(), null)),
            "non-carpet rollback");
    }

    private static void reject(Runnable operation, Class<? extends Exception> cause) {
        try {
            operation.run();
            throw new AssertionError("configuration save should have failed");
        } catch (IllegalArgumentException failure) {
            check(cause.isInstance(failure.getCause()), "unexpected save failure " + failure);
        }
    }
}
