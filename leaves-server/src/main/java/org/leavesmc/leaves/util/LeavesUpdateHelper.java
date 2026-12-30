package org.leavesmc.leaves.util;

import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.RedVein;

/** Keep the old entry points without ever staging an upstream jar over RedVein. */
public class LeavesUpdateHelper {
    public static void init() {
        LeavesLogger.LOGGER.warn("Leaves auto-update is ignored by RedVein. Use {}", RedVein.RELEASES);
    }

    public static void tryUpdateLeaves() {
        LeavesLogger.LOGGER.info("RedVein releases: {}", RedVein.RELEASES);
    }
}
