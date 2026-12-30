package org.leavesmc.leaves.protocol.servux.litematics.placement;

import com.google.common.collect.ImmutableMap;
import net.minecraft.core.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.protocol.servux.ServuxProtocol;
import org.leavesmc.leaves.protocol.servux.litematics.LitematicaSchematic;
import org.leavesmc.leaves.protocol.servux.litematics.selection.Box;
import org.leavesmc.leaves.protocol.servux.litematics.utils.IntBoundingBox;
import org.leavesmc.leaves.protocol.servux.litematics.utils.NbtUtils;
import org.leavesmc.leaves.protocol.servux.litematics.utils.PositionUtils;
import org.leavesmc.leaves.protocol.servux.litematics.utils.ReplaceBehavior;
import org.leavesmc.leaves.protocol.servux.litematics.utils.SchematicPlacingUtils;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

public class SchematicPlacement {

    private static final int MAX_SECTIONS = 65_536;
    private final Map<String, SubRegionPlacement> relativeSubRegionPlacements = new LinkedHashMap<>();
    private final Map<ChunkPos, Set<String>> regionsByChunk = new LinkedHashMap<>();
    private final Map<String, Box> enabledBoxes = new LinkedHashMap<>();
    private final PasteLayerRange layers;
    private final LitematicaSchematic schematic;
    private final BlockPos origin;
    private final String name;
    private Rotation rotation = Rotation.NONE;
    private Mirror mirror = Mirror.NONE;

    private SchematicPlacement(LitematicaSchematic schematic, BlockPos origin, String name, PasteLayerRange layers) {
        this.schematic = schematic;
        this.origin = origin;
        this.name = name;
        this.layers = layers;
    }

    public static SchematicPlacement createFromNbt(CompoundTag tags) {
        SchematicPlacement placement = new SchematicPlacement(
            LitematicaSchematic.readFromNBT(tags.getCompoundOrEmpty("Schematics")),
            NbtUtils.readBlockPosFromArrayTag(tags, "Origin"),
            tags.getStringOr("Name", ""),
            PasteLayerRange.read(tags)
        );
        if (placement.origin == null) throw new IllegalArgumentException("Missing schematic origin");
        placement.mirror = Mirror.values()[tags.getIntOr("Mirror", 0)];
        placement.rotation = Rotation.values()[tags.getIntOr("Rotation", 0)];
        for (String name : tags.getCompoundOrEmpty("SubRegions").keySet()) {
            CompoundTag compound = tags.getCompoundOrEmpty("SubRegions").getCompoundOrEmpty(name);
            var sub = new SubRegionPlacement(
                compound.getStringOr("Name", "?"),
                NbtUtils.readBlockPosFromArrayTag(compound, "Pos"),
                Rotation.values()[compound.getIntOr("Rotation", 0)],
                Mirror.values()[compound.getIntOr("Mirror", 0)],
                compound.getBooleanOr("Enabled", true),
                compound.getBooleanOr("IgnoreEntities", false)
            );
            if (sub.enabled() && (sub.pos() == null || placement.schematic.getSubRegion(name).blockContainers() == null)) {
                throw new IllegalArgumentException("Incomplete schematic region " + name);
            }
            placement.relativeSubRegionPlacements.put(name, sub);
        }
        placement.indexRegions();
        return placement;
    }

    public static IntBoundingBox getBoundsWithinChunkForBox(Box box, int chunkX, int chunkZ) {
        final int chunkXMin = chunkX << 4;
        final int chunkZMin = chunkZ << 4;
        final int chunkXMax = chunkXMin + 15;
        final int chunkZMax = chunkZMin + 15;
        BlockPos boxPos1 = box.pos1();
        BlockPos boxPos2 = box.pos2();
        if (boxPos1 == null || boxPos2 == null) {
            return null;
        }

        int x1 = boxPos1.getX();
        int x2 = boxPos2.getX();
        int y1 = boxPos1.getY();
        int y2 = boxPos2.getY();
        int z1 = boxPos1.getZ();
        int z2 = boxPos2.getZ();
        final int boxXMin = Math.min(x1, x2);
        final int boxZMin = Math.min(z1, z2);
        final int boxXMax = Math.max(x1, x2);
        final int boxZMax = Math.max(z1, z2);

        boolean notOverlapping = boxXMin > chunkXMax || boxZMin > chunkZMax || boxXMax < chunkXMin || boxZMax < chunkZMin;

        if (!notOverlapping) {
            final int xMin = Math.max(chunkXMin, boxXMin);
            final int yMin = Math.min(y1, y2);
            final int zMin = Math.max(chunkZMin, boxZMin);
            final int xMax = Math.min(chunkXMax, boxXMax);
            final int yMax = Math.max(y1, y2);
            final int zMax = Math.min(chunkZMax, boxZMax);

            return new IntBoundingBox(xMin, yMin, zMin, xMax, yMax, zMax);
        }

        return null;
    }

    public boolean ignoreEntities() {
        return false;
    }

    public String getName() {
        return this.name;
    }

    public LitematicaSchematic getSchematic() {
        return schematic;
    }

    public BlockPos getOrigin() {
        return origin;
    }

    public Rotation getRotation() {
        return rotation;
    }

    public Mirror getMirror() {
        return mirror;
    }

    @Nullable
    public SubRegionPlacement getRelativeSubRegionPlacement(String areaName) {
        return this.relativeSubRegionPlacements.get(areaName);
    }

    public ImmutableMap<String, Box> getSubRegionBoxes(SubRegionPlacement.RequiredEnabled required) {
        ImmutableMap.Builder<String, Box> builder = ImmutableMap.builder();
        Map<String, BlockPos> areaSizes = this.schematic.getAreaSizes();

        for (Map.Entry<String, SubRegionPlacement> entry : this.relativeSubRegionPlacements.entrySet()) {
            String name = entry.getKey();
            BlockPos areaSize = areaSizes.get(name);

            if (areaSize == null) {
                ServuxProtocol.LOGGER.warn("SchematicPlacement.getSubRegionBoxes(): Size for sub-region '{}' not found in the schematic '{}'", name, this.schematic.metadata().name());
                continue;
            }

            SubRegionPlacement placement = entry.getValue();

            if (placement.matchesRequirement(required)) {
                putBoxPosIntoBuilder(builder, name, areaSize, placement);
            }
        }

        return builder.build();
    }

    private void putBoxPosIntoBuilder(ImmutableMap.Builder<String, Box> builder, String name, BlockPos areaSize, SubRegionPlacement placement) {
        BlockPos boxOriginRelative = placement.pos();

        BlockPos boxOriginAbsolute = PositionUtils.getTransformedBlockPos(boxOriginRelative, this.mirror, this.rotation).offset(this.origin);
        BlockPos pos2 = PositionUtils.getRelativeEndPositionFromAreaSize(areaSize);
        pos2 = PositionUtils.getTransformedBlockPos(pos2, this.mirror, this.rotation);
        pos2 = PositionUtils.getTransformedBlockPos(pos2, placement.mirror(), placement.rotation()).offset(boxOriginAbsolute);

        builder.put(name, new Box(boxOriginAbsolute, pos2, name));
    }

    public ImmutableMap<String, Box> getSubRegionBoxFor(String regionName, SubRegionPlacement.RequiredEnabled required) {
        SubRegionPlacement placement = this.relativeSubRegionPlacements.get(regionName);
        if (placement == null) {
            return ImmutableMap.of();
        }
        ImmutableMap.Builder<String, Box> builder = ImmutableMap.builder();
        Map<String, BlockPos> areaSizes = this.schematic.getAreaSizes();

        if (placement.matchesRequirement(required)) {
            BlockPos areaSize = areaSizes.get(regionName);

            if (areaSize != null) {
                putBoxPosIntoBuilder(builder, regionName, areaSize, placement);
            } else {
                ServuxProtocol.LOGGER.warn("SchematicPlacement.getSubRegionBoxFor(): Size for sub-region '{}' not found in the schematic '{}'", regionName, this.schematic.metadata().name());
            }
        }

        return builder.build();
    }

    // Index only enabled subregions. Two distant boxes must not force a scan of every chunk between them.
    private void indexRegions() {
        var regions = getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED);
        if (regions.isEmpty()) throw new IllegalArgumentException("No enabled schematic regions");
        long remaining = MAX_SECTIONS;
        for (Box region : regions.values()) {
            BlockBox box = region.toVanilla();
            if (box == null) throw new IllegalArgumentException("Missing subregion bounds");
            ChunkPos min = ChunkPos.containing(box.min());
            ChunkPos max = ChunkPos.containing(box.max());
            long height = (long) (box.max().getY() >> 4) - (box.min().getY() >> 4) + 1;
            long area = (long) (max.x() - min.x() + 1) * (max.z() - min.z() + 1);
            if (area > remaining / height) throw new IllegalArgumentException("Schematic exceeds the section limit");
            remaining -= area * height;
            // Charge the full section budget before clipping. Only schedule chunks touched by the selection.
            BlockBox selected = layers.clip(box);
            if (selected == null) continue;
            enabledBoxes.put(region.name(), new Box(selected.min(), selected.max(), region.name()));
            streamChunkPos(selected).forEach(chunk ->
                regionsByChunk.computeIfAbsent(chunk, key -> new LinkedHashSet<>()).add(region.name()));
        }
    }

    public boolean includesEntity(double x, double y, double z) {
        return layers.contains(x, y, z);
    }

    public Set<String> getRegionsTouchingChunk(int chunkX, int chunkZ) {
        return regionsByChunk.getOrDefault(new ChunkPos(chunkX, chunkZ), Set.of());
    }

    @Nullable
    public IntBoundingBox getBoxWithinChunkForRegion(String regionName, int chunkX, int chunkZ) {
        Box box = enabledBoxes.get(regionName);
        return box != null ? getBoundsWithinChunkForBox(box, chunkX, chunkZ) : null;
    }

    public Stream<ChunkPos> streamChunkPos(@NotNull BlockBox box) {
        return ChunkPos.rangeClosed(ChunkPos.containing(box.min()), ChunkPos.containing(box.max()));
    }

    public List<ChunkPos> chunks(ServerLevel world) {
        for (Box box : enabledBoxes.values()) {
            if (!world.isInWorldBounds(box.pos1()) || !world.isInWorldBounds(box.pos2())) {
                throw new IllegalArgumentException("Schematic outside the world build range");
            }
        }
        return List.copyOf(regionsByChunk.keySet());
    }

    public void pasteTo(ServerLevel serverWorld, ReplaceBehavior replaceBehavior) {
        for (ChunkPos chunk : chunks(serverWorld)) {
            SchematicPlacingUtils.placeToWorldWithinChunk(serverWorld, chunk, this, replaceBehavior, false);
        }
    }
}
