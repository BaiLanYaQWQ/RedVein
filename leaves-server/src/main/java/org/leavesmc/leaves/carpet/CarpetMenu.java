package org.leavesmc.leaves.carpet;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.leavesmc.leaves.LeavesConfig;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.List;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.event.ClickEvent.runCommand;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.format;
import static org.leavesmc.leaves.carpet.CarpetRuleRegistry.get;

/** Interactive chat only. Console and the Carpet clientCommand channel retain plain output. */
record CarpetMenu(Player player, CarpetTranslations lang, @Nullable CommandSourceStack source) {
    private static final int PAGE_SIZE = 8;
    private static final String ROOT = "/carpet";

    CarpetMenu(Player player, @Nullable CommandSourceStack source) {
        this(player, CarpetTranslations.forSender(player), source);
    }

    void list(List<String> names, String filter, int page, boolean home) {
        boolean defaults = filter.equals("defaults");
        int pages = Math.max(1, (names.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages);
        String heading = home ? lang.tr("menu.changes") : lang.category(filter.isEmpty() ? "all" : filter);
        player.sendMessage(text(heading + " (" + names.size() + ")", WHITE, TextDecoration.BOLD));
        int start = (page - 1) * PAGE_SIZE;
        for (String name : names.subList(start, Math.min(start + PAGE_SIZE, names.size()))) {
            Object value = defaults ? CarpetConfigLifecycle.savedValue(name) : get(name).value();
            player.sendMessage(row(name, value));
        }
        if (!home && names.isEmpty()) player.sendMessage(text(lang.tr("menu.empty"), GRAY));
        if (pages > 1 || !home) {
            String prefix = ROOT + " list " + (home ? "modified " : filter.isEmpty() ? "" : filter + " ");
            var nav = text();
            if (page > 1) nav.append(link("← " + lang.tr("menu.previous"), prefix + (page - 1)));
            if (pages > 1) nav.append(text(" " + page + "/" + pages + " ", GRAY));
            if (page < pages) nav.append(link(lang.tr("menu.next") + " →", prefix + (page + 1)));
            if (!home) nav.append(text(" ")).append(link(lang.tr("menu.home"), ROOT));
            player.sendMessage(nav.build());
        }
        if (home) {
            player.sendMessage(text("RedVein Carpet " + lang.tr("settings.command.version") + ": "
                + Bukkit.getMinecraftVersion() + " (" + lang.tr("menu.total") + ": "
                + (CarpetRuleRegistry.availableNames().size() - 1) + ")  ", GRAY)
                .append(link(languageLabel(), ROOT + " language")));
            player.sendMessage(text(lang.tr("settings.command.browse_categories") + ":", WHITE));
            var tags = new LinkedHashSet<>(List.of("all", "implemented", "defaults", "carpet", "Org", "AMS", "TIS"));
            tags.addAll(CarpetRuleMetadata.categories());
            player.sendMessage(categories(tags));
        }
    }

    private String languageLabel() {
        String mode = CarpetTranslations.automatic() ? "auto → " : "";
        return lang.tr("menu.language") + ": " + mode + lang.code();
    }

    private static Component link(String label, String command) {
        return text("[" + label + "]", AQUA).clickEvent(runCommand(command)).hoverEvent(text(command, GRAY));
    }

    private Component categories(Iterable<String> tags) {
        var line = text();
        for (String tag : tags) {
            String command = ROOT + " list" + (tag.equals("all") ? "" : " " + tag);
            line.append(link(lang.category(tag), command)).append(text(" "));
        }
        return line.build();
    }

    void confirm(String name, Object value, boolean persisted) {
        var message = row(name, value);
        if (!persisted && !value.equals(CarpetConfigLifecycle.savedValue(name))) {
            // Use the canonical value, not the original command text. Clicking goes through
            // Brigadier again so permissions, validation and plugin vetoes are rechecked.
            String command = ROOT + " setDefault " + name + " " + format(value);
            String file = CarpetConfigHooks.SHARED.containsKey(name) ? LeavesConfig.configFileName() : "carpet/general.yml";
            var save = text("[" + lang.tr("settings.command.change_permanently") + "]", AQUA)
                .clickEvent(runCommand(command))
                .hoverEvent(text(lang.tr("settings.command.change_permanently_tooltip", file), GRAY)
                    .appendNewline().append(text(command, YELLOW)));
            String status = get(name).restart() ? "menu.pending" : "menu.temporary";
            message = message.append(text("  " + lang.tr(status) + " ", GRAY)).append(save);
        } else {
            message = message.append(text("  " + lang.tr("menu.saved"), GRAY));
        }
        player.sendMessage(message);
    }

    Component row(String name, Object value) {
        String title = lang.title(name);
        String label = title.equals(name) ? name : title + " (" + name + ")";
        String command = ROOT + " " + name;
        String tooltip = lang.description(name);
        var support = CarpetRuleRegistry.support(name);
        if (support != CarpetRuleRegistry.Support.GAMEPLAY) {
            tooltip += (tooltip.isEmpty() ? "" : "\n") + lang.tr(support.message);
        }
        var line = text().append(text("- " + label, WHITE).clickEvent(runCommand(command))
            .hoverEvent(text(tooltip.isBlank() ? command : tooltip, GRAY)));
        String selected = format(value);
        if (CarpetRuleChanges.readOnly(name, source)) {
            return line.append(text(" " + selected + " (" + lang.tr("menu.readOnly") + ")", GRAY)).build();
        }
        List<String> choices = CarpetRuleMetadata.options(name);
        for (String option : choices) {
            boolean active = option.equals(selected);
            var button = text("[" + option + "]", active ? GREEN : YELLOW);
            if (active) button = button.decorate(TextDecoration.UNDERLINED);
            String hint = lang.tr(active ? "settings.command.current_value" : "menu.persist") + ": " + option;
            if (name.equals("language") && option.equals(CarpetTranslations.AUTO)) hint += "\n" + lang.tr("menu.auto");
            line.append(text(" ")).append(button.clickEvent(runCommand(ROOT + " setDefault " + name + " " + option)).hoverEvent(text(hint, GRAY)));
        }
        if (name.equals("language")) line.append(text(" (" + languageLabel() + ")", GRAY));
        if (!choices.contains(selected)) line.append(text(" [" + selected + "]", GREEN, TextDecoration.UNDERLINED));
        if (choices.isEmpty() || !CarpetRuleMetadata.get(name).strict() && get(name).field().getType() != boolean.class) {
            line.append(text(" [" + lang.tr("menu.edit") + "]", AQUA)
                .clickEvent(ClickEvent.suggestCommand(ROOT + " setDefault " + name + " ")));
        }
        if (get(name).restart()) {
            line.append(text(" (" + lang.tr("menu.restart") + ")", GRAY));
        }
        return line.build();
    }

    void details(String name) {
        var binding = get(name);
        var metadata = CarpetRuleMetadata.get(name);
        player.sendMessage(row(name, binding.value()));
        String description = lang.description(name);
        if (!description.isBlank()) player.sendMessage(text(description, WHITE));
        lang.extra(name, extra -> player.sendMessage(text(extra, GRAY)));
        var tags = new LinkedHashSet<>(metadata.categories());
        tags.add(switch (binding.section()) {
            case "ams" -> "AMS";
            case "tis" -> "TIS";
            case "org" -> "Org";
            default -> "carpet";
        });
        player.sendMessage(text(lang.tr("settings.command.tags") + ": ").append(categories(tags)));
        player.sendMessage(text(lang.tr("settings.command.current_value") + ": " + format(binding.value())
            + "  " + lang.tr("menu.default") + ": " + format(binding.defaultValue())
            + "  " + lang.tr("menu.saved") + ": " + format(CarpetConfigLifecycle.savedValue(name)), GRAY));
        if (!name.equals("removed")) {
            String shared = CarpetConfigHooks.SHARED.get(name);
            player.sendMessage(text(shared == null ? "carpet/general.yml: " + binding.path()
                : LeavesConfig.configFileName() + ": settings." + shared, GRAY));
            var support = CarpetRuleRegistry.support(name);
            if (support != CarpetRuleRegistry.Support.GAMEPLAY) {
                player.sendMessage(text(lang.tr(support.message), GRAY));
            }
        }
        var footer = text().append(link(lang.tr("menu.home"), ROOT));
        if (!CarpetRuleChanges.readOnly(name, source)) {
            footer.append(text(" ")).append(link(lang.tr("menu.reset"), ROOT + " removeDefault " + name));
        }
        player.sendMessage(footer.build());
    }
}
