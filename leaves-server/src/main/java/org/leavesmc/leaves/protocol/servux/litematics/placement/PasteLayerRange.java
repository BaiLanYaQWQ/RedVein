package org.leavesmc.leaves.protocol.servux.litematics.placement;

import net.minecraft.core.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/** Litematica sends the render range in world coordinates, even for rotated subregions. */
record PasteLayerRange(Direction.Axis axis, int min, int max) {
    static final PasteLayerRange ALL = new PasteLayerRange(Direction.Axis.Y, Integer.MIN_VALUE, Integer.MAX_VALUE);

    PasteLayerRange {
        if (axis == null || min > max) throw new IllegalArgumentException("Invalid Litematica render range");
    }

    static PasteLayerRange read(CompoundTag placement) {
        if (!placement.contains("PasteLayerBehavior")) return ALL; // Legacy clients
        String behavior = placement.getStringOr("PasteLayerBehavior", "");
        if ("all".equals(behavior)) return ALL;
        if (!"rendered_only".equals(behavior)) throw new IllegalArgumentException("Unknown paste layer behavior");

        // Missing coordinates must never turn a restricted paste into a full replacement.
        CompoundTag range = placement.getCompoundOrEmpty("RenderLayerRange");
        Direction.Axis axis = Direction.Axis.byName(range.getStringOr("axis", ""));
        return switch (range.getStringOr("mode", "")) {
            case "all" -> ALL;
            case "single_layer" -> {
                int layer = range.getInt("layer_single").orElseThrow();
                yield new PasteLayerRange(axis, layer, layer);
            }
            case "layer_range" -> new PasteLayerRange(axis, range.getInt("layer_range_min").orElseThrow(),
                range.getInt("layer_range_max").orElseThrow());
            case "all_below" -> new PasteLayerRange(axis, Integer.MIN_VALUE, range.getInt("layer_below").orElseThrow());
            case "all_above" -> new PasteLayerRange(axis, range.getInt("layer_above").orElseThrow(), Integer.MAX_VALUE);
            default -> throw new IllegalArgumentException("Unknown Litematica render mode");
        };
    }

    @Nullable BlockBox clip(BlockBox bounds) {
        if (this == ALL) return bounds;
        int first = bounds.min().get(axis);
        int last = bounds.max().get(axis);
        if (first > max || last < min) return null;
        return new BlockBox(bounds.min().relative(axis, Math.max(first, min) - first),
            bounds.max().relative(axis, Math.min(last, max) - last));
    }

    boolean contains(double x, double y, double z) {
        if (this == ALL) return true;
        int layer = BlockPos.containing(x, y, z).get(axis);
        return layer >= min && layer <= max;
    }
}
