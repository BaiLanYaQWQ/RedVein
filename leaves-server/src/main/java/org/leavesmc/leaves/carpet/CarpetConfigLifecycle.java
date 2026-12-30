package org.leavesmc.leaves.carpet;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.carpet.tis.TisDebugSettings;
import org.leavesmc.leaves.carpet.tis.TisMicroTimingMarkers;
import org.leavesmc.leaves.config.AtomicConfigFile;
import org.leavesmc.leaves.event.carpet.CarpetRuleChangeEvent.Cause;
import org.leavesmc.leaves.protocol.CarpetServerProtocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.get;

/** Independent of Leaves' settings.* tree, whose cleanup pass removes unknown keys. */
public final class CarpetConfigLifecycle {
    private static final String GENERAL_HEADER = "RedVein Carpet。默认隐藏的 Org 规则也会保存在此文件。";
    private static final String OWNER_HEADER = "experimentalMinecartEnabled、largeShulkerBox 重启生效。仅 4 级玩家本人或本机控制台可通过命令修改 carpetCommandPermissionLevel。";
    private static Path file;
    private static YamlConfiguration yaml;
    private static final Map<String, Object> saved = new HashMap<>();

    private CarpetConfigLifecycle() {}

    public static void init(Path leavesFile) {
        file = leavesFile.toAbsolutePath().resolveSibling("carpet/general.yml");
        prepareReload().run();
        CarpetRuntime.start();
        new CarpetCompatCommand().register();
    }

    static boolean initialized() { return yaml != null; }

    public static Object savedValue(String name) { return saved.get(name); }

    static void validateLive(String name, Object value) {
        var candidate = new HashMap<String, Object>();
        for (String key : CarpetRuleRegistry.names()) candidate.put(key, get(key).value());
        candidate.put(name, value);
        CarpetRuleRegistry.validateTogether(candidate);
    }

    static void save(CarpetRuleRegistry.Binding binding, Object value) {
        var candidate = new HashMap<>(saved);
        candidate.put(binding.name(), value);
        CarpetRuleRegistry.validateTogether(candidate);
        Object old = yaml.get(binding.path(), null);
        yaml.set(binding.path(), value);
        try {
            write(yaml);
        } catch (IOException | RuntimeException e) {
            yaml.set(binding.path(), old);
            throw new IllegalArgumentException("Cannot save " + file + ": " + e.getMessage(), e);
        }
        saved.put(binding.name(), value);
    }

    private static void write(YamlConfiguration config) throws IOException {
        AtomicConfigFile.write(file, config.saveToString());
    }

    private static Boolean legacyBoolean(YamlConfiguration config, String path) {
        Object raw = config.get(path);
        if (raw instanceof Boolean value) return value;
        if (!(raw instanceof String text)) return null;
        if ("true".equalsIgnoreCase(text)) return true;
        if ("false".equalsIgnoreCase(text)) return false;
        return null;
    }

    private static boolean migrateLegacyRules(YamlConfiguration config) {
        boolean changed = false;
        String recording = get("recordServerCommand").path();
        for (String legacy : List.of("org.recordPlayerCommand", "general.recordPlayerCommand")) {
            Boolean value = legacyBoolean(config, legacy);
            if (value == null) continue;
            // The original boolean logged commands from all sources, including the console.
            if (!config.contains(recording)) config.set(recording, value ? "all" : "false");
            config.set(legacy, null);
            changed = true;
        }
        // Older TIS configurations used one flag for both dispensers and droppers.
        String dropper = get("dropperNoItemCost").path();
        Boolean dispenser = legacyBoolean(config, get("dispenserNoItemCost").path());
        if (!config.contains(dropper) && dispenser != null) {
            config.set(dropper, dispenser);
            changed = true;
        }
        for (String rule : List.of("naturalSpawningUse13Heightmap", "naturalSpawningUse13HeightmapExtra")) {
            String path = get(rule).path();
            Boolean value = legacyBoolean(config, path.replace("natural", "natual"));
            if (!config.contains(path) && value != null) {
                config.set(path, value);
                changed = true;
            }
        }
        return changed;
    }

    /** Validate first, then let Leaves refresh its own settings before sampling shared values. */
    public static Runnable prepareReload() {
        var next = new YamlConfiguration();
        Map<String, Object> values = new LinkedHashMap<>();
        try {
            boolean existing = Files.exists(file);
            if (existing) AtomicConfigFile.load(file, next);
            boolean phaseZero = next.options().getHeader().stream().anyMatch(line -> line != null && line.startsWith("Leaves Carpet Phase 0:"));
            boolean phaseOne = next.options().getHeader().stream().anyMatch(line -> line != null && line.startsWith("Leaves Carpet Phase 1。"));
            String keys = String.join(", ", CarpetConfigHooks.SHARED.keySet().stream().sorted().toList());
            String settingsHeader = "下列共享项仅在 " + LeavesConfig.configFileName() + " 保存：" + keys;
            if (!existing || phaseZero || phaseOne) next.options().setHeader(List.of(
                GENERAL_HEADER,
                "Carpet 假人规则独立保存，不修改 Leaves /bot 的设置。",
                settingsHeader,
                OWNER_HEADER));
            var header = new java.util.ArrayList<>(next.options().getHeader());
            boolean ownerHeader = java.util.Collections.replaceAll(header, "experimentalMinecartEnabled、largeShulkerBox 重启生效。carpetCommandPermissionLevel 仅可在文件中修改。", OWNER_HEADER);
            boolean title = !header.isEmpty() && ("Leaves Carpet Phase 2。未移植的行为仅保存和同步规则。".equals(header.getFirst())
                || "RSC-Leaves Carpet。默认隐藏的 Org 规则也会保存在此文件。".equals(header.getFirst()));
            if (title) header.set(0, GENERAL_HEADER);
            if (!"leaves.yml".equals(LeavesConfig.configFileName())) {
                title |= java.util.Collections.replaceAll(header, "下列共享项仅在 leaves.yml 保存：" + keys, settingsHeader);
            }
            if (ownerHeader || title) next.options().setHeader(header);
            boolean missing = phaseZero || phaseOne;
            boolean migrateShared = false;
            for (String name : List.of("renewableDeepslate", "renewableSponges")) {
                String path = get(name).path();
                if (next.contains(path)) {
                    next.set(path, null);
                    migrateShared = true;
                }
            }
            for (String section : List.of("carpet", "ams", "org", "tis")) {
                if (next.contains(section) && !next.isConfigurationSection(section)) {
                    throw new IllegalArgumentException("Expected a section: " + section);
                }
            }
            boolean migrated = migrateLegacyRules(next);
            for (String name : CarpetRuleRegistry.names()) {
                var binding = get(name);
                if (CarpetConfigHooks.SHARED.containsKey(name)) continue;
                if (name.equals("removed")) continue; // Luminol's removed-config marker, not a setting.
                Object raw = next.get(binding.path());
                if (raw == null) {
                    // Migrate the formerly shared value once. New installations use the Carpet default.
                    raw = phaseZero && name.equals("openFakePlayerInventory")
                        ? org.leavesmc.leaves.LeavesConfig.modify.fakeplayer.canOpenInventory : binding.defaultValue();
                    next.set(binding.path(), raw);
                    missing = true;
                }
                try {
                    boolean invalidList = raw instanceof List<?> list && (binding.field().getType() != List.class
                        || list.stream().anyMatch(item -> !(item instanceof String)));
                    if (invalidList || next.isConfigurationSection(binding.path())) {
                        throw new IllegalArgumentException("Invalid YAML value type");
                    }
                    values.put(name, binding.parse(format(raw)));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(binding.path() + ": " + e.getMessage(), e);
                }
            }
            CarpetRuleRegistry.validateTogether(values);
            if (migrateShared) {
                // Former placeholders must not silently override the live Leaves settings.
                Path backup = file.resolveSibling("general.pre-phase2.yml.bak");
                if (!Files.exists(backup)) Files.copy(file, backup);
            }
            if (missing || migrateShared || migrated) {
                write(next);
            } else if (title || ownerHeader) {
                // A cosmetic change alone must not prevent loading a complete read-only file.
                try {
                    write(next);
                } catch (IOException | SecurityException failure) {
                    LeavesLogger.LOGGER.warn("Cannot update the header in {}. Keeping the current file: {}", file, failure.getMessage());
                }
            }
        } catch (IOException | InvalidConfigurationException e) {
            throw new IllegalArgumentException("Cannot load " + file + ": " + e.getMessage(), e);
        }
        return () -> apply(next, values);
    }

    private static void apply(YamlConfiguration next, Map<String, Object> values) {
        boolean startup = !initialized();
        for (String name : CarpetConfigHooks.SHARED.keySet()) values.put(name, CarpetConfigHooks.read(name));
        yaml = next;
        saved.clear();
        saved.putAll(values);
        saved.put("removed", get("removed").defaultValue());
        Map<String, Object> previous = new LinkedHashMap<>();
        values.forEach((name, value) -> {
            var binding = get(name);
            if (!startup && binding.restart()) return;
            // These are actions, not modes. Keep the file intact and the previous live selection.
            if (name.equals("microTimingDyeMarker") && "clear".equals(value)) {
                if (!startup) TisMicroTimingMarkers.clear();
                return;
            }
            if (name.equals("ultraSecretSetting") && "mixin_audit".equals(value)) {
                TisDebugSettings.validateUltra("mixin_audit", (String) binding.value(), null);
                return;
            }
            // The AMS load observer resets dependent live rules without discarding saved choices.
            if (org.leavesmc.leaves.protocol.AmsNetworkProtocol.blocksNetworkRuleChange(name, value,
                    binding.defaultValue(), Boolean.TRUE.equals(values.get("amsNetworkProtocol")), true)) {
                value = binding.defaultValue();
            }
            if (!binding.value().equals(value)) {
                previous.put(name, binding.value());
                binding.apply(value);
            }
        });
        CarpetServerProtocol.CarpetRules.refreshPca();
        if (!startup) {
            CarpetServerProtocol.refreshSessions();
            CarpetRuleObservers.changed(previous, Cause.RELOAD);
        }
    }

    static void sharedChanged(String name, Object value) {
        saved.put(name, value);
    }
}
