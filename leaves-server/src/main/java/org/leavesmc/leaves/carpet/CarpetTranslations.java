package org.leavesmc.leaves.carpet;

import com.google.gson.JsonParser;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Immutable dictionaries. Resolve the recipient on each command, never change a global locale to render a message. */
public final class CarpetTranslations {
    static final String AUTO = "auto";
    private static final String ENGLISH = "en_us";
    private static final Map<String, CarpetTranslations> LANGUAGES = load();
    private final String code;
    private final Map<String, String> strings;

    private CarpetTranslations(String code, Map<String, String> strings) {
        this.code = code;
        this.strings = Map.copyOf(strings);
    }

    private static Map<String, CarpetTranslations> load() {
        var languages = new HashMap<String, CarpetTranslations>();
        for (String language : CarpetRuleMetadata.options("language")) {
            if (AUTO.equals(language)) continue;
            String path = "/assets/carpet/lang/" + language + ".json";
            try (var stream = CarpetTranslations.class.getResourceAsStream(path)) {
                if (stream == null) throw new IllegalStateException("Missing Carpet translation: " + path);
                var strings = new HashMap<String, String>();
                var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                json.entrySet().forEach(entry -> strings.put(entry.getKey(), entry.getValue().getAsString()));
                languages.put(language, new CarpetTranslations(language, strings));
            } catch (IOException e) {
                throw new UncheckedIOException(path, e);
            }
        }
        return Map.copyOf(languages);
    }

    public static boolean automatic() {
        return AUTO.equals(GeneralCompatConfig.language);
    }

    public static String languageFor(@Nullable CommandSender sender) {
        if (!automatic()) return GeneralCompatConfig.language;
        if (!(sender instanceof Player player)) {
            String server = LeavesConfig.mics.serverLang;
            return LANGUAGES.containsKey(server) ? server : ENGLISH;
        }
        return clientLanguage(player);
    }

    private static String clientLanguage(Player player) {
        Locale locale = player.locale();
        // Minecraft also offers regional variants without a dedicated Carpet pack.
        return switch (locale.getLanguage()) {
            case "zh" -> switch (locale.getCountry()) {
                case "TW", "HK", "MO" -> "zh_tw";
                default -> "zh_cn";
            };
            case "fr" -> "fr_fr";
            case "es" -> "es_ar";
            case "pt" -> "pt_br";
            default -> ENGLISH;
        };
    }

    /** Servux is independent of Carpet. With Carpet disabled, use the Minecraft client locale. */
    public static String servux(Player player, String key, Object... args) {
        var dictionary = LeavesConfig.protocol.leavesCarpetSupport ? forSender(player) : LANGUAGES.get(clientLanguage(player));
        return dictionary.tr("servux.paste." + key, args);
    }

    public static String respawnExplosionDisabled(CommandSender sender) {
        return forSender(sender).tr("message.disableRespawnBlocksExplode");
    }

    static CarpetTranslations forSender(CommandSender sender) {
        return LANGUAGES.get(languageFor(sender));
    }

    String code() {
        return code;
    }

    private String lookup(String key, String fallback) {
        String local = strings.get(key);
        return local != null ? local : LANGUAGES.get(ENGLISH).strings.getOrDefault(key, fallback);
    }

    String tr(String key, Object... args) {
        String message = lookup(key, key);
        return args.length == 0 ? message : String.format(Locale.ROOT, message, args);
    }

    String title(String name) {
        return lookup("rule." + name + ".name", name);
    }

    String description(String name) {
        return configName(lookup("rule." + name + ".desc", CarpetRuleMetadata.get(name).description()));
    }

    private static String configName(String text) {
        return text.contains("leaves.yml") ? text.replace("leaves.yml", LeavesConfig.configFileName()) : text;
    }

    void extra(String name, Consumer<String> output) {
        String prefix = "rule." + name + ".extra.";
        // Translators can merge or split paragraphs. Do not append a tail from another language.
        String description = "rule." + name + ".desc";
        var source = strings.containsKey(description) || strings.containsKey(prefix + 0) ? strings : LANGUAGES.get(ENGLISH).strings;
        if (!source.containsKey(prefix + 0) && !source.containsKey(description)) {
            CarpetRuleMetadata.get(name).extra().forEach(line -> output.accept(configName(line)));
            return;
        }
        for (int i = 0; source.containsKey(prefix + i); i++) output.accept(configName(source.get(prefix + i)));
    }

    String category(String tag) {
        return lookup("category." + tag, tag);
    }

    /** Keep config diagnostics in English; a command can format the same failure for its recipient. */
    static final class RuleError extends IllegalArgumentException {
        private final String key;
        private final Object[] args;

        RuleError(String key, Object... args) {
            super(LANGUAGES.get(ENGLISH).tr(key, args));
            this.key = key;
            this.args = args;
        }

        String message(CarpetTranslations language) {
            return language.tr(key, args);
        }
    }
}
