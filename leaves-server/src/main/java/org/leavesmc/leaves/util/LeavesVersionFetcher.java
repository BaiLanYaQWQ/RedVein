package org.leavesmc.leaves.util;

import com.destroystokyo.paper.PaperVersionFetcher;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.RedVein;

/** RedVein and upstream build numbers are independent. */
public class LeavesVersionFetcher extends PaperVersionFetcher {
    public static Component releases() {
        return Component.text("RedVein releases: ").append(Component.text(RedVein.RELEASES, NamedTextColor.AQUA)
            .clickEvent(ClickEvent.openUrl(RedVein.RELEASES)));
    }

    @Override
    public @NotNull Component getVersionMessage() {
        Component history = this.getHistory();
        return history == null ? releases() : Component.textOfChildren(releases(), Component.newline(), history);
    }
}
