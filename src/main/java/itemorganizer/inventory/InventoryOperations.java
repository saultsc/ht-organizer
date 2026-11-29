package itemorganizer.inventory;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.inventory.DropItemStack;
import com.hypixel.hytale.server.core.inventory.InventoryUtils;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.io.handlers.IPacketHandler;
import com.hypixel.hytale.server.core.io.handlers.game.InventoryPacketHandler;
import com.hypixel.hytale.server.core.modules.entity.component.PreventInventoryAccess;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

public final class InventoryOperations {
    public enum Result {
        SUBMITTED, LOCKED, INVALID_SOURCE, INVALID_TARGET, INVALID_QUANTITY, STALE_SELECTION, SAME_SLOT,
        DENIED, DROP_FAILED
    }

    private InventoryOperations() {}

    public static ItemContainer resolveContainer(Ref<EntityStore> ref, Store<EntityStore> store,
                                                NativeInventorySection section) {
        if (ref == null || !ref.isValid() || store == null || section == null) return null;
        return InventoryUtils.getSectionById(ref, section.id(), store);
    }

    public static boolean locked(Ref<EntityStore> ref, Store<EntityStore> store) {
        if (ref == null || !ref.isValid() || store == null) return true;
        return store.getArchetype(ref).contains(PreventInventoryAccess.getComponentType());
    }

    public static boolean validSlot(ItemContainer container, int slot) {
        return container != null && slot >= 0 && slot < container.getCapacity();
    }

    static Result move(Ref<EntityStore> ref, Store<EntityStore> store,
                       InventorySelection selection, NativeInventorySection targetSection, int targetSlot,
                       int quantity, ItemContainer displayedTarget) {
        if (locked(ref, store)) return Result.LOCKED;
        if (selection == null) return Result.INVALID_SOURCE;
        var source = resolveContainer(ref, store, selection.section());
        var result = validateSource(selection, source, quantity);
        if (result != Result.SUBMITTED) return result;
        var target = resolveContainer(ref, store, targetSection);
        if (target != displayedTarget || !validSlot(target, targetSlot)) return Result.INVALID_TARGET;
        if (source == target && selection.slot() == targetSlot) return Result.SAME_SLOT;

        InventoryUtils.moveItem(ref, selection.section().id(), selection.slot(), quantity,
                targetSection.id(), targetSlot, store);
        return Result.SUBMITTED;
    }

    public static Result drop(Ref<EntityStore> ref, Store<EntityStore> store,
                              InventorySelection selection, int quantity) {
        if (locked(ref, store)) return Result.LOCKED;
        ItemContainer source = selection == null ? null : resolveContainer(ref, store, selection.section());
        Result validation = validateSource(selection, source, quantity);
        if (validation != Result.SUBMITTED) return validation;

        var playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null || playerRef.getReference() != ref
                || !(playerRef.getPacketHandler() instanceof IPacketHandler packetHandler)) {
            return Result.INVALID_SOURCE;
        }

        new InventoryPacketHandler(packetHandler).handle(
                new DropItemStack(selection.section().id(), selection.slot(), quantity));
        return Result.SUBMITTED;
    }

    private static Result validateSource(InventorySelection selection, ItemContainer currentSource, int quantity) {
        if (selection == null || !validSlot(currentSource, selection.slot())) return Result.INVALID_SOURCE;
        var currentStack = currentSource.getItemStack((short) selection.slot());
        if (currentSource != selection.container()
                || (!selection.matches(currentStack) && !selection.canTakeFrom(currentStack, quantity))) {
            return Result.STALE_SELECTION;
        }
        if (quantity <= 0 || quantity > selection.quantity()) return Result.INVALID_QUANTITY;
        return Result.SUBMITTED;
    }
}
