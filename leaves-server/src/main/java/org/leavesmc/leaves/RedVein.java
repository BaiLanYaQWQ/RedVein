package org.leavesmc.leaves;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;

/** Constants used before Minecraft and the configuration system are initialized. */
public final class RedVein {
    public static final String NAME = "RedVein";
    public static final String CONFIG = "redvein.yml";
    public static final String REPOSITORY = "https://github.com/BaiLanYaQWQ/RedVein";
    public static final String RELEASES = REPOSITORY + "/releases/latest";

    private RedVein() {}

    // Pick one file before region conversion and use it for the entire server lifetime.
    // Never create a parallel configuration when upgrading an existing installation.
    public static File defaultConfig() {
        File current = new File(CONFIG);
        File legacy = new File("leaves.yml");
        return Files.notExists(current.toPath(), LinkOption.NOFOLLOW_LINKS)
            && !Files.notExists(legacy.toPath(), LinkOption.NOFOLLOW_LINKS) ? legacy : current;
    }
}
