import fi.dy.masa.litematica.network.ServuxLitematicaPacket;
import fi.dy.masa.malilib.network.IClientPayloadData;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.ListData;
import fi.dy.masa.malilib.util.data.tag.util.DataByteBufUtils;
import fi.dy.masa.malilib.util.data.tag.util.DataOps;
import fi.dy.masa.malilib.util.position.LayerRange;
import fi.dy.masa.minihud.network.ServuxEntitiesPacket;
import fi.dy.masa.minihud.network.ServuxHudPacket;
import fi.dy.masa.minihud.network.ServuxStructuresPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Optional offline check of published client codecs. No mod is loaded into the server JVM. */
public final class PublishedServuxCodec {
    private static final Path ROOT = Path.of("codec");
    private static final BlockPos BARREL = new BlockPos(16, 100, 8);

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static CompoundData version(int value) {
        var tag = new CompoundData();
        tag.putInt("version", value);
        return tag;
    }

    private static CompoundData xyz(int x, int y, int z) {
        var tag = new CompoundData();
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    private static CompoundData block(String id, String property, String value) {
        var state = new CompoundData();
        state.putString("id", "minecraft:" + id);
        if (property != null) {
            var properties = new CompoundData();
            properties.putString(property, value);
            state.put("properties", properties);
        }
        return state;
    }

    private static CompoundData placement() {
        var data = new CompoundData();
        data.putString("Task", "LitematicaPaste");
        data.putInt("Interval", 1);
        data.putString("Name", "模组联调");
        data.putIntArray("Origin", new int[]{15, 100, 8});
        data.putString("ReplaceMode", "all");
        var subs = new CompoundData();
        var sub = new CompoundData();
        sub.putString("Name", "probe");
        sub.putBoolean("Enabled", true);
        sub.putIntArray("Pos", new int[]{0, 0, 0});
        subs.put("probe", sub);
        data.put("SubRegions", subs);

        var region = new CompoundData();
        region.put("Position", xyz(0, 0, 0));
        region.put("Size", xyz(2, 1, 1));
        var palette = new ListData();
        palette.add(block("air", null, null));
        palette.add(block("oak_log", "axis", "x"));
        palette.add(block("barrel", "facing", "west"));
        region.put("BlockStatePalette", palette);
        region.putLongArray("BlockStates", new long[]{9}); // Two 2-bit palette indices, 1 then 2.
        var barrel = xyz(1, 0, 0);
        barrel.putString("id", "minecraft:barrel");
        var items = new ListData();
        var item = new CompoundData();
        item.putByte("Slot", (byte) 0);
        item.putString("id", "minecraft:gold_ingot");
        item.putInt("count", 7);
        items.add(item);
        barrel.put("Items", items);
        var tiles = new ListData();
        tiles.add(barrel);
        region.put("TileEntities", tiles);
        var regions = new CompoundData();
        regions.put("probe", region);
        var schematics = new CompoundData();
        schematics.putInt("Version", 7);
        schematics.putInt("SubVersion", 1);
        schematics.put("Regions", regions);
        data.put("Schematics", schematics);
        return data;
    }

    private static void write(String name, IClientPayloadData packet) throws IOException {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.toPacket(buf);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            check(bytes.length > 0, name);
            Files.write(ROOT.resolve("c-" + name), bytes);
            System.out.println("C2S " + name + " id=" + bytes[0] + " bytes=" + bytes.length);
        } finally {
            buf.release();
        }
    }

    private static void encode() throws IOException {
        write("litematics", ServuxLitematicaPacket.MetadataRequest(version(ServuxLitematicaPacket.PROTOCOL_VERSION)));
        write("entity_data", ServuxEntitiesPacket.MetadataRequest(version(ServuxEntitiesPacket.PROTOCOL_VERSION)));
        write("hud_metadata", ServuxHudPacket.MetadataRequest(version(ServuxHudPacket.PROTOCOL_VERSION)));
        write("structures", ServuxStructuresPacket.StructuresRegister(version(ServuxStructuresPacket.PROTOCOL_VERSION)));
        write("spawn", ServuxHudPacket.SpawnRequest(new CompoundData()));
        var loggers = new CompoundData();
        loggers.putBoolean("tps", true);
        loggers.putBoolean("mob_caps", true);
        write("loggers", ServuxHudPacket.DataLoggerRequest(loggers));
        write("be", ServuxLitematicaPacket.BlockEntityRequest(BARREL));
        write("hud_be", ServuxEntitiesPacket.BlockEntityRequest(BARREL));
        var request = new CompoundData();
        request.putString("Task", "BulkEntityRequest");
        request.putInt("minY", 100);
        request.putInt("maxY", 100);
        write("bulk", ServuxLitematicaPacket.BulkNbtRequest(ChunkPos.containing(BARREL), request));
        upload("paste", placement());

        var layer = new CompoundData();
        layer.putString("axis", "x");
        layer.putString("mode", "single_layer");
        layer.putInt("layer_single", 15);
        for (String key : new String[]{"layer_above", "layer_below", "layer_range_min", "layer_range_max", "follow_player_offset"}) {
            layer.putInt(key, 0);
        }
        for (String key : new String[]{"hotkey_range_min", "hotkey_range_max", "follow_player"}) {
            layer.putBoolean(key, false);
        }
        var range = LayerRange.CODEC.parse(DataOps.INSTANCE, layer).getOrThrow();
        check(range.isPositionWithinRange(15, 100, 8) && !range.isPositionWithinRange(BARREL), "client layer bounds");
        var restricted = placement();
        restricted.putString("PasteLayerBehavior", "rendered_only");
        restricted.putCodec("RenderLayerRange", LayerRange.CODEC, range);
        upload("layer", restricted);
        System.out.println("PASS requests and layer selection encoded by published client jars");
    }

    private static void upload(String name, CompoundData data) throws IOException {
        var start = ServuxLitematicaPacket.ResponseC2SStart(data);
        var buf = DataByteBufUtils.toByteBuf(start.getCompound(), "");
        var first = new FriendlyByteBuf(Unpooled.buffer());
        var second = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // The real handler uses PacketSplitter. Force two fragments even for this small placement.
            int length = buf.readableBytes();
            first.writeVarInt(length);
            first.writeBytes(buf, length / 2);
            second.writeBytes(buf, buf.readableBytes());
            write(name + "1", ServuxLitematicaPacket.ResponseC2SData(first));
            write(name + "2", ServuxLitematicaPacket.ResponseC2SData(second));
        } finally {
            buf.release();
            first.release();
            second.release();
        }
    }

    private static FriendlyByteBuf read(String name) throws IOException {
        return new FriendlyByteBuf(Unpooled.wrappedBuffer(Files.readAllBytes(ROOT.resolve("s-" + name))));
    }

    private static void metadata(String channel, CompoundData data, int version) {
        check(data.getString("id").equals("servux:" + channel) && data.getInt("version") == version
            && data.getString("servux").startsWith("servux-fabric-26.3-"), channel);
        System.out.println("PASS " + channel + " v" + version + " " + data.getString("servux"));
    }

    private static void barrel(CompoundData tag) {
        check("minecraft:barrel".equals(tag.getString("id")), "missing barrel");
        var item = tag.getList("Items").getCompoundAt(0);
        check("minecraft:gold_ingot".equals(item.getString("id")) && item.getInt("count") == 7, "7 ingots");
    }

    private static CompoundData singleFragment(FriendlyByteBuf buf) {
        try {
            int length = buf.readVarInt();
            check(buf.readableBytes() == length, "fragment length");
            var tag = (CompoundData) DataByteBufUtils.fromByteBuf(buf).orElseThrow();
            check(!buf.isReadable(), "trailing bytes");
            return tag;
        } finally {
            buf.release();
        }
    }

    private static void decode() throws IOException {
        metadata("litematics", ServuxLitematicaPacket.fromPacket(read("litematics")).getCompound(), ServuxLitematicaPacket.PROTOCOL_VERSION);
        metadata("entity_data", ServuxEntitiesPacket.fromPacket(read("entity_data")).getCompound(), ServuxEntitiesPacket.PROTOCOL_VERSION);
        metadata("hud_metadata", ServuxHudPacket.fromPacket(read("hud_metadata")).getCompound(), ServuxHudPacket.PROTOCOL_VERSION);
        metadata("structures", ServuxStructuresPacket.fromPacket(read("structures")).getCompound(), ServuxStructuresPacket.PROTOCOL_VERSION);
        var structures = singleFragment(ServuxStructuresPacket.fromPacket(read("village")).getBuffer()).getList("Structures");
        var first = structures.getCompoundAt(0);
        check("minecraft:village_plains".equals(first.getString("id")) && first.getList("Children").size() > 0, "village");
        System.out.println("PASS MiniHUD village pieces " + first.getList("Children").size());

        var spawn = ServuxHudPacket.fromPacket(read("spawn")).getCompound();
        check("minecraft:overworld".equals(spawn.getString("spawnDimension")) && !spawn.contains("worldSeed", 4), "spawn");
        var loggers = ServuxHudPacket.fromPacket(read("loggers")).getCompound();
        check(loggers.getCompound("mob_caps").getCompound("minecraft:overworld").getInt("cap_count") > 0, "mob caps");
        check(loggers.getCompound("tps").getDouble("tps") > 0, "TPS");
        System.out.println("PASS MiniHUD spawn, seed withheld, mob caps and TPS");

        var row = ServuxLitematicaPacket.fromPacket(read("progress")).getCompound().getList("InfoHudSync").getCompoundAt(0);
        check("REMAINING_CHUNKS".equals(row.getString("Type")), "HUD type");
        var progress = row.getList("Data").getCompoundAt(0);
        check(progress.getInt("rc") == 2 && "模组联调".equals(progress.getString("n")), "HUD progress");
        check(ServuxLitematicaPacket.fromPacket(read("done")).getCompound().getBoolean("InfoHudComplete"), "HUD complete");
        var filtered = ServuxLitematicaPacket.fromPacket(read("layer-progress")).getCompound().getList("InfoHudSync").getCompoundAt(0);
        check(filtered.getList("Data").getCompoundAt(0).getInt("rc") == 1, "layer filter scheduled unexpected chunks");
        check(ServuxLitematicaPacket.fromPacket(read("layer-done")).getCompound().getBoolean("InfoHudComplete"), "layer complete");
        System.out.println("PASS Litematica remaining chunks, Chinese name, selected layer and completion");

        var tile = ServuxLitematicaPacket.fromPacket(read("be"));
        check(tile.getPos().equals(BARREL), "position");
        barrel(tile.getCompound());
        barrel(ServuxEntitiesPacket.fromPacket(read("hud_be")).getCompound());
        var body = singleFragment(ServuxLitematicaPacket.fromPacket(read("bulk")).getBuffer());
        check("BulkEntityReply".equals(body.getString("Task")), "bulk task");
        barrel(body.getList("TileEntities").getCompoundAt(0));
        System.out.println("PASS Litematica simple and bulk plus MiniHUD entity data, each with seven gold ingots");
    }

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "encode" -> encode();
            case "decode" -> decode();
            default -> throw new IllegalArgumentException("Use encode or decode");
        }
    }
}
