package org.leavesmc.leaves.carpet;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.objects.PlayerSprite;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.List;
import java.util.UUID;

/** GCA icon components and menu titles, localized for the player viewing the menu. */
final class CarpetGcaView {
    private CarpetGcaView() {
    }

    private static MutableComponent text(CarpetTranslations language, String key, Object... args) {
        return Component.translatableWithFallback(key, language.tr(key), args);
    }

    private static MutableComponent button(CarpetTranslations language, String suffix, Object... args) {
        return text(language, "carpet-org-addition.button." + suffix, args);
    }

    static ItemStack actionButton(ServerPlayer viewer, int slot, boolean active) {
        var language = CarpetTranslations.forSender(viewer.getBukkitEntity());
        ItemStack icon = new ItemStack(Items.APPLE, slot >= 9 ? slot - 8 : 1);
        icon.set(DataComponents.ITEM_MODEL, BuiltInRegistries.ITEM.getKey(active ? Items.BARRIER : Items.STRUCTURE_VOID));
        MutableComponent name;
        if (slot >= 9) {
            name = button(language, "hotbar", slot - 8);
        } else if (slot == 0) {
            name = button(language, "action.stop.left");
        } else {
            var state = button(language, active ? "on" : "off").withStyle(ChatFormatting.BOLD, active ? ChatFormatting.GREEN : ChatFormatting.RED);
            name = switch (slot) {
                case 5 -> button(language, "action.attack.interval", 12, state);
                case 6 -> button(language, "action.attack.continuous", state);
                default -> button(language, "action.use.continuous", state);
            };
        }
        icon.set(DataComponents.CUSTOM_NAME, name.withStyle(style -> style.withItalic(false).withBold(true).withColor(ChatFormatting.WHITE)));
        String lore = switch (slot) {
            case 0 -> "action.stop.right";
            case 6 -> "action.attack.continuous.right";
            case 8 -> "action.use.continuous.right";
            case 9 -> "hotbar.right.1";
            case 10 -> "hotbar.right.2";
            default -> null;
        };
        if (lore != null) {
            icon.set(DataComponents.LORE, new ItemLore(List.of(button(language, lore).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC))));
        }
        CompoundTag marker = new CompoundTag();
        marker.putBoolean("GcaClear", true);
        marker.putBoolean("carpet-org-addition:button_item", true);
        icon.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
        return icon;
    }

    static ItemStack extraButton(ServerPlayer viewer, int index, boolean active) {
        var language = CarpetTranslations.forSender(viewer.getBukkitEntity());
        ItemStack icon = new ItemStack(index > 1 && index < 26 ? Items.STAINED_GLASS_PANE.red() : active ? Items.BARRIER : Items.STRUCTURE_VOID);
        String label = switch (index) {
            case 0 -> "action.sneak";
            case 1 -> "action.jump.continuous";
            case 26 -> "action.quit";
            default -> "none";
        };
        icon.set(DataComponents.CUSTOM_NAME, button(language, label).withStyle(style -> style.withItalic(false).withBold(true)));
        if (index < 2) {
            icon.set(DataComponents.LORE, new ItemLore(List.of(button(language, active ? "on" : "off"))));
        }
        return icon;
    }

    private static Component title(ResolvableProfile profile, Component name) {
        return Component.object(new PlayerSprite(profile, true)).withStyle(ChatFormatting.WHITE).append(" ").append(name);
    }

    static Component playerTitle(ServerPlayer viewer, ServerPlayer target) {
        var profile = target.getGameProfile();
        var resolved = profile == null ? ResolvableProfile.createUnresolved(target.getUUID()) : ResolvableProfile.createResolved(profile);
        return title(resolved, target.getDisplayName().copy());
    }

    static Component enderTitle(ServerPlayer viewer, ServerPlayer target) {
        return text(CarpetTranslations.forSender(viewer.getBukkitEntity()), "gca.player.ender_chest", target.getDisplayName());
    }

    static Component offlineTitle(ServerPlayer viewer, UUID uuid, String name) {
        var language = CarpetTranslations.forSender(viewer.getBukkitEntity());
        return title(ResolvableProfile.createUnresolved(uuid), text(language, "carpet-org-addition.operation.offline_player_name", name));
    }
}
