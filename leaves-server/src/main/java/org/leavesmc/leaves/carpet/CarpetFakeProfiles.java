package org.leavesmc.leaves.carpet;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.leavesmc.leaves.bot.ServerBot;
import org.leavesmc.leaves.bot.agent.Actions;
import org.leavesmc.leaves.bot.agent.actions.AbstractBotAction;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Org profile metadata is independent of inventories. Reusing a profile never copies items. */
final class CarpetFakeProfiles {
    private static final int PROFILE_VERSION = 5;
    final Path directory;
    private volatile Map<String, JsonObject> profiles = Map.of();

    CarpetFakeProfiles(MinecraftServer server) {
        directory = server.getWorldPath(LevelResource.ROOT).resolve("config/carpet-org-addition/player_data");
    }

    static boolean valid(String name) { return name.matches("[A-Za-z0-9_]{4,16}") && !name.equalsIgnoreCase("list"); }

    private Path path(String name) {
        if (!valid(name)) throw new IllegalArgumentException("Invalid fake-player profile name");
        return directory.resolve(name + ".json");
    }

    static void atomic(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".carpet-", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void reload() throws IOException {
        Map<String, JsonObject> next = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (Files.isDirectory(directory)) {
            try (var stream = Files.list(directory)) {
                for (Path file : stream.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).toList()) {
                    String fileName = file.getFileName().toString();
                    if (!fileName.endsWith(".json")) continue;
                    String name = fileName.substring(0, fileName.length() - 5);
                    if (!valid(name)) continue;
                    JsonObject object;
                    try {
                        object = prepare(JsonParser.parseString(Files.readString(file)).getAsJsonObject());
                    } catch (RuntimeException failure) {
                        throw new IOException("Invalid player profile " + name + ": " + failure.getMessage(), failure);
                    }
                    if (next.put(name, object) != null) throw new IOException("Duplicate player profile " + name);
                }
            }
        }
        profiles = Collections.unmodifiableMap(next);
    }

    List<String> names(CommandSourceStack source) {
        return profiles.entrySet().stream().filter(entry -> permitted(source, entry.getValue())).map(Map.Entry::getKey).toList();
    }

    String canonical(String name) {
        return profiles.keySet().stream().filter(name::equalsIgnoreCase).findFirst().orElse(name);
    }

    boolean exists(String name) { return profiles.containsKey(name); }

    JsonObject load(CommandSourceStack source, String name) {
        var value = profiles.get(name);
        if (value == null || !permitted(source, value)) throw new IllegalArgumentException("Unknown or protected player profile");
        return value.deepCopy();
    }

    private static boolean permitted(CommandSourceStack source, JsonObject profile) {
        if (Commands.LEVEL_GAMEMASTERS.check(source.permissions())) return true;
        return source.getPlayer() != null && source.getBukkitSender() == source.getPlayer().getBukkitEntity()
            && !(source.getPlayer() instanceof ServerBot) && profile.has("_leaves_owner")
            && source.getPlayer().getStringUUID().equals(profile.get("_leaves_owner").getAsString())
            && "survival".equals(profile.get("gamemode").getAsString());
    }

    void save(String name, JsonObject profile, boolean replace) throws IOException {
        profile = prepare(profile);
        Path file = path(canonical(name));
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS) != replace || profiles.containsKey(name) != replace)
            throw new IOException(replace ? "No saved profile" : "Profile already exists");
        atomic(file, new GsonBuilder().setPrettyPrinting().create().toJson(profile) + "\n");
        var copy = new TreeMap<String, JsonObject>(String.CASE_INSENSITIVE_ORDER);
        copy.putAll(profiles);
        copy.put(name, profile);
        profiles = Collections.unmodifiableMap(copy);
    }

    void remove(CommandSourceStack source, String name) throws IOException {
        load(source, name);
        Files.delete(path(canonical(name)));
        var copy = new TreeMap<String, JsonObject>(String.CASE_INSENSITIVE_ORDER);
        copy.putAll(profiles);
        copy.remove(name);
        profiles = Collections.unmodifiableMap(copy);
    }

    static JsonObject blank(String dimension, Vec3 at, float yaw, float pitch, GameType mode, boolean flying, UUID owner) {
        JsonObject profile = new JsonObject(), pos = new JsonObject(), direction = new JsonObject();
        profile.addProperty("data_version", PROFILE_VERSION);
        pos.addProperty("x", at.x);
        pos.addProperty("y", at.y);
        pos.addProperty("z", at.z);
        profile.add("pos", pos);
        direction.addProperty("yaw", yaw);
        direction.addProperty("pitch", pitch);
        profile.add("direction", direction);
        profile.addProperty("dimension", dimension);
        profile.addProperty("gamemode", mode.getName());
        profile.addProperty("flying", flying);
        profile.addProperty("sneaking", false);
        profile.addProperty("autologin", false);
        profile.addProperty("annotation", "");
        profile.add("group", new JsonArray());
        profile.add("startup_action", new JsonArray());
        if (owner != null) profile.addProperty("_leaves_owner", owner.toString());
        return profile;
    }

    static JsonObject capture(ServerBot bot) {
        var profile = blank(bot.level().dimension().identifier().toString(), bot.position(), bot.getYRot(), bot.getXRot(),
            bot.gameMode(), bot.getAbilities().flying, bot.createPlayer);
        profile.addProperty("sneaking", bot.isShiftKeyDown());
        profile.addProperty("_leaves_sprinting", bot.isSprinting());
        profile.addProperty("_leaves_slot", bot.getInventory().getSelectedSlot());
        JsonArray actions = new JsonArray();
        JsonObject simple = new JsonObject();
        for (var action : bot.getBotActions()) {
            if (action.isCancelled() || action.getDoNumberRemaining() == 0 || bot.carpetActions.owns(action)) continue;
            actions.add(action.save(new CompoundTag()).toString());
            var descriptor = new JsonObject();
            descriptor.addProperty("interval", action.getDoIntervalTick() + 1);
            descriptor.addProperty("continuous", action.isCarpetContinuous());
            simple.add(action.getName().equals("use_auto") ? "use" : action.getName(), descriptor);
        }
        profile.add("simple_action", simple);
        profile.add("script_action", CarpetFakeActionCodec.write(bot.carpetActions.get()));
        profile.add("_leaves_actions", actions);
        return profile;
    }

    // Adapted from Lophine's OrgPlayerProfileUpdater (e767de70) and Carpet Org Addition
    // (MIT, copyright 2024 fcsailboat). Upgrade in memory, leaving the original file
    // untouched until an explicit save. Modern fields take precedence in mixed Leaves profiles.
    private static JsonObject prepare(JsonObject input) {
        var profile = input.deepCopy();
        var versionTag = profile.has("data_version") ? profile.get("data_version") : profile.get("DataVersion");
        int version = versionTag == null ? 0 : Integer.parseInt(versionTag.getAsJsonPrimitive().getAsString());
        if (version < 0 || version > PROFILE_VERSION) throw new IllegalArgumentException("Unsupported profile version " + version);
        if (version == 0 && profile.has("script_action")) {
            upgradeScript(profile.getAsJsonObject("script_action"));
        }
        if (version <= 3) {
            rename(profile, "hand_action", "simple_action");
            var legacyStartup = profile.remove("startup");
            if (legacyStartup != null && !profile.has("startup_action")) {
                var startup = legacyStartup.getAsJsonArray();
                for (var entry : startup) {
                    var action = entry.getAsJsonObject();
                    var legacyAction = action.remove("action");
                    if (legacyAction == null || action.has("function")) continue;
                    var function = new JsonObject();
                    function.addProperty("type", "simple");
                    function.add("value", legacyAction);
                    action.add("function", function);
                }
                profile.add("startup_action", startup);
            }
        }
        if (version <= 4 && profile.has("script_action")) {
            var script = profile.getAsJsonObject("script_action");
            if (script.has("rename")) rename(script.getAsJsonObject("rename"), "new_name", "name");
        }
        profile.remove("DataVersion");
        profile.addProperty("data_version", PROFILE_VERSION);
        validate(profile);
        return profile;
    }

    private static void rename(JsonObject object, String oldKey, String key) {
        var legacy = object.remove(oldKey);
        if (legacy != null && !object.has(key)) object.add(key, legacy);
    }

    private static void upgradeScript(JsonObject script) {
        rename(script, "inventory_crafting", "inventory_craft");
        rename(script, "sorting", "categorize");
        rename(script, "planting", "plant");
        for (String key : List.of("clean", "fill")) {
            String target = key.equals("clean") ? "empty_the_container" : "fill_the_container";
            var legacy = script.remove(key);
            if (legacy == null || script.has(target)) continue;
            var old = legacy.getAsJsonObject();
            var action = new JsonObject();
            String item = "*";
            if (old.has("item") && !(old.has("allItem") && old.get("allItem").getAsBoolean())) {
                var id = Identifier.parse(old.get("item").getAsString());
                if (BuiltInRegistries.ITEM.getOptional(id).isEmpty()) throw new IllegalArgumentException("Unknown item " + id);
                item = id.toString();
            }
            action.addProperty("item", item);
            if (key.equals("fill")) action.addProperty("dropOther", !old.has("dropOther") || old.get("dropOther").getAsBoolean());
            script.add(target, action);
        }
    }

    static void validate(JsonObject profile) {
        if (!position(profile).isFinite() || !Float.isFinite(yaw(profile)) || !Float.isFinite(pitch(profile)))
            throw new IllegalArgumentException("Invalid profile position or rotation");
        Identifier.parse(profile.get("dimension").getAsString());
        if (GameType.byName(profile.get("gamemode").getAsString(), null) == null) throw new IllegalArgumentException("Invalid game mode");
        if (profile.has("_leaves_owner")) UUID.fromString(profile.get("_leaves_owner").getAsString());
        if (profile.has("startup_action")) {
            if (profile.getAsJsonArray("startup_action").size() > 64) throw new IllegalArgumentException("Too many startup actions");
            for (var entry : profile.getAsJsonArray("startup_action")) {
                var object = entry.getAsJsonObject();
                var function = object.getAsJsonObject("function");
                if (object.get("delay").getAsInt() < 1 || !List.of("simple", "command").contains(function.get("type").getAsString())
                        || function.get("value").getAsString().isBlank()) throw new IllegalArgumentException("Invalid startup action");
            }
        }
        if (profile.has("_leaves_slot") && (profile.get("_leaves_slot").getAsInt() < 0 || profile.get("_leaves_slot").getAsInt() > 8))
            throw new IllegalArgumentException("Invalid hotbar selection");
    }

    static Vec3 position(JsonObject profile) {
        var pos = profile.getAsJsonObject("pos");
        return new Vec3(pos.get("x").getAsDouble(), pos.get("y").getAsDouble(), pos.get("z").getAsDouble());
    }

    static float yaw(JsonObject profile) { return profile.getAsJsonObject("direction").get("yaw").getAsFloat(); }
    static float pitch(JsonObject profile) { return profile.getAsJsonObject("direction").get("pitch").getAsFloat(); }

    static List<AbstractBotAction<?>> actions(JsonObject profile, CommandSourceStack source) {
        var result = new ArrayList<AbstractBotAction<?>>();
        if (profile.has("_leaves_actions")) {
            for (var record : profile.getAsJsonArray("_leaves_actions")) {
                try {
                    var saved = TagParser.parseCompoundFully(record.getAsString());
                    var type = Actions.getByName(saved.getString("actionName").orElseThrow());
                    if (type == null) continue;
                    var action = type.create();
                    action.load(saved);
                    if (action.getCarpetPerTick() > 1 && !CarpetCommandPermissions.canUse(source, GeneralCompatConfig.commandPlayerActionPerTick)) continue;
                    action.setStartDelayTick(Math.max(0, saved.getIntOr("tickToNext", 0)));
                    action.setDoNumber(saved.getIntOr("numberRemaining", 1));
                    result.add(action);
                } catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) {
                    throw new IllegalArgumentException("Corrupt saved action", failure);
                }
            }
        } else if (profile.has("simple_action")) {
            for (var entry : profile.getAsJsonObject("simple_action").entrySet()) {
                String type = switch (entry.getKey()) {
                    case "use" -> "use_auto";
                    case "swap_hands" -> "swap";
                    default -> entry.getKey();
                };
                var registered = Actions.getByName(type);
                if (registered == null) continue;
                var action = registered.create();
                var descriptor = entry.getValue().getAsJsonObject();
                action.setDoIntervalTick(Math.max(1, descriptor.get("interval").getAsInt()) - 1);
                // Org simple actions repeat, including interval 1. The separate continuous
                // flag determines how the inventory control displays and toggles them.
                action.setDoNumber(-1);
                action.setCarpetContinuous(descriptor.get("continuous").getAsBoolean());
                result.add(action);
            }
        }
        return result;
    }
}
