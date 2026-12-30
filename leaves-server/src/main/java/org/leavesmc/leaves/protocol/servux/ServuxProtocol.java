package org.leavesmc.leaves.protocol.servux;

import io.papermc.paper.ServerBuildInfo;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Contract;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ServuxProtocol {

    public static final String PROTOCOL_ID = "servux";
    public static final Logger LOGGER = LoggerFactory.getLogger(PROTOCOL_ID.toUpperCase());
    // Masa clients check the compatibility prefix as well as the numeric channel version.
    public static final String SERVUX_STRING = "servux-fabric-" + ServerBuildInfo.buildInfo().minecraftVersionId()
        + "-redvein-" + ServerBuildInfo.buildInfo().asString(ServerBuildInfo.StringRepresentation.VERSION_SIMPLE);

    @Contract("_ -> new")
    public static Identifier id(String path) {
        return Identifier.tryBuild(PROTOCOL_ID, path);
    }
}
