package org.leavesmc.leaves;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Brand and startup paths. Do not initialize Minecraft or the config registry here. */
public final class RedVein {
    public static final String NAME = "RedVein";
    public static final String CONFIG = "redvein.yml";
    public static final String REPOSITORY = "https://github.com/BaiLanYaQWQ/RedVein";
    public static final String RELEASES = REPOSITORY + "/releases/latest";

    private RedVein() {}

    public static File configFile(File requested) {
        return switch (requested.getName()) {
            case "leaves.yml", "Leaves.yml" -> new File(requested.getParentFile(), CONFIG);
            default -> requested;
        };
    }

    /** Run once after EULA acceptance, before region conversion or config normalization. */
    public static File prepareConfig(File requested) throws IOException {
        File selected = configFile(requested);
        if (!CONFIG.equals(selected.getName())) return selected;

        Path target = selected.toPath();
        Path lower = target.resolveSibling("leaves.yml");
        Path upper = target.resolveSibling("Leaves.yml");
        boolean hasLower = !Files.notExists(lower, LinkOption.NOFOLLOW_LINKS);
        boolean hasUpper = !Files.notExists(upper, LinkOption.NOFOLLOW_LINKS);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(target)) throw new IOException("Invalid RedVein configuration file: " + target);
            if (hasLower || hasUpper) {
                LeavesLogger.LOGGER.warn("Using {}. Existing Leaves configuration files were left untouched.", target);
            }
            return selected;
        }
        if (!hasLower && !hasUpper) return selected;

        Path legacy = hasLower ? lower : upper;
        if (hasLower && hasUpper && !Files.isSameFile(lower, upper)) {
            if (selected.equals(requested)) {
                throw new IOException("Found both " + lower + " and " + upper
                    + ". Select one with --redvein-settings or rename the intended file to " + target);
            }
            legacy = requested.toPath();
        }
        if (!Files.isRegularFile(legacy)) throw new IOException("Invalid legacy configuration file: " + legacy);
        // A same-directory rename preserves the file and its permissions. Never replace an existing destination.
        Files.move(legacy, target);
        LeavesLogger.LOGGER.info("Migrated {} to {}", legacy, target);
        return selected;
    }
}
