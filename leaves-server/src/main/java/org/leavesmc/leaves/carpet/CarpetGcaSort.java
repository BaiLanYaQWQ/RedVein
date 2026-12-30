package org.leavesmc.leaves.carpet;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Lophine 26.3 Org sort order, including shulker contents. Leave shared representations in place. */
final class CarpetGcaSort {
    private CarpetGcaSort() {}

    static void sort(Inventory inventory) {
        ArrayList<Integer> slots = new ArrayList<>();
        for (int offset = 0; offset < 36; offset++) {
            int slot = offset < 27 ? offset + 9 : offset - 27;
            ItemStack stack = inventory.getItem(slot);
            if (slot != inventory.getSelectedSlot() && stack.getCount() <= stack.getMaxStackSize()
                    && !CarpetOrgItemShadows.bound(stack)) slots.add(slot);
        }
        for (int first = 0; first < slots.size(); first++) {
            ItemStack source = inventory.getItem(slots.get(first));
            if (source.isEmpty()) continue;
            for (int later = first + 1; later < slots.size(); later++) {
                ItemStack destination = inventory.getItem(slots.get(later));
                if (destination == source || destination.isEmpty() || !ItemStack.isSameItemSameComponents(source, destination))
                    continue;
                int count = Math.min(source.getCount(), Math.max(0, destination.getMaxStackSize() - destination.getCount()));
                source.shrink(count);
                destination.grow(count);
            }
        }
        ArrayList<ItemStack> stacks = new ArrayList<>();
        for (int slot : slots) stacks.add(inventory.getItem(slot));
        sortStacks(stacks);
        for (int index = 0; index < slots.size(); index++) inventory.setItem(slots.get(index), stacks.get(index));
        inventory.setChanged();
    }

    private static void sortStacks(List<ItemStack> stacks) {
        if (stacks.isEmpty()) return;
        int start = 0, end = stacks.size() - 1;
        ItemStack pivot = stacks.getFirst();
        while (start < end) {
            boolean changed = false;
            while (end > start && compareStacks(pivot, stacks.get(end)) <= 0) {
                end--;
                changed = true;
            }
            while (end > start && compareStacks(pivot, stacks.get(start)) >= 0) {
                start++;
                changed = true;
            }
            if (!changed) throw new IllegalStateException("Trapped in an infinite loop while sorting items");
            Collections.swap(stacks, start, end);
        }
        Collections.swap(stacks, 0, start);
        sortStacks(stacks.subList(0, start));
        sortStacks(stacks.subList(start + 1, stacks.size()));
    }

    private static int compareStacks(ItemStack first, ItemStack second) {
        if (ItemStack.isSameItemSameComponents(first, second))
            return -Integer.compare(first.getCount(), second.getCount());
        if (first.isEmpty()) return 1;
        if (second.isEmpty()) return -1;
        if (first.is(second.getItem())) {
            if (CarpetOrgGameplay.isShulkerBox(first)) return compareBoxes(first, second);
            int components = Integer.compare(first.getComponents().size(), second.getComponents().size());
            if (components != 0) return components;
            // The pinned source returns this equal component-size comparison when
            // different component values also have different stack counts.
            if (first.getCount() != second.getCount()) return components;
            return Integer.compare(ItemStack.hashItemAndComponents(first), ItemStack.hashItemAndComponents(second));
        }
        boolean firstBox = CarpetOrgGameplay.isShulkerBox(first), secondBox = CarpetOrgGameplay.isShulkerBox(second);
        if (firstBox != secondBox) return firstBox ? 1 : -1;
        return BuiltInRegistries.ITEM.getKey(first.getItem()).compareTo(BuiltInRegistries.ITEM.getKey(second.getItem()));
    }

    private static int compareBoxes(ItemStack first, ItemStack second) {
        var firstItems = first.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItemCopyStream().toList();
        var secondItems = second.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItemCopyStream().toList();
        if (firstItems.isEmpty() && secondItems.isEmpty()) return 0;
        if (firstItems.isEmpty()) return 1;
        if (secondItems.isEmpty()) return -1;
        var firstType = firstItems.getFirst().getItem();
        var secondType = secondItems.getFirst().getItem();
        boolean firstSingle = firstItems.stream().allMatch(stack -> stack.is(firstType)), secondSingle = secondItems.stream().allMatch(stack -> stack.is(secondType));
        if (firstSingle != secondSingle) return firstSingle ? -1 : 1;
        if (firstSingle) {
            int item = BuiltInRegistries.ITEM.getKey(firstType).compareTo(BuiltInRegistries.ITEM.getKey(secondType));
            if (item != 0) return item;
        }
        int count = -Integer.compare(firstItems.stream().mapToInt(ItemStack::getCount).sum(), secondItems.stream().mapToInt(ItemStack::getCount).sum());
        return count != 0 ? count : Integer.compare(ItemStack.hashItemAndComponents(first), ItemStack.hashItemAndComponents(second));
    }
}
