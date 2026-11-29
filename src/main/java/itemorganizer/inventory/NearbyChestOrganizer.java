package itemorganizer.inventory;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import itemorganizer.internal.InventoryContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.joml.Vector3d;

public final class NearbyChestOrganizer {
  private static final int RADIUS = 20;
  private static final List<NativeInventorySection> SOURCES =
      List.of(NativeInventorySection.STORAGE, NativeInventorySection.HOTBAR);

  private NearbyChestOrganizer() {}

  public static void organize(InventoryContext context) {
    if (InventoryOperations.locked(context.ref(), context.store())) return;
    var transform = context.store().getComponent(context.ref(), TransformComponent.getComponentType());
    if (transform == null) return;

    var chunkStore = context.store().getExternalData().getWorld().getChunkStore().getStore();
    var destinations = findDestinations(chunkStore, transform.getPosition());
    if (destinations.isEmpty()) return;

    for (var section : SOURCES) {
      var inventory = InventoryOperations.resolveContainer(context.ref(), context.store(), section);
      if (inventory == null) continue;
      for (short slot = 0; slot < inventory.getCapacity(); slot++) {
        var stack = inventory.getItemStack(slot);
        if (ItemStack.isEmpty(stack)) continue;
        var destination = destinations.get(stack.getItemId());
        if (destination != null) {
          inventory.moveItemStackFromSlot(slot, stack.getQuantity(), destination.container(), false, true);
        }
      }
    }
    context.requestRefresh();
  }

  private static Map<String, Destination> findDestinations(
      Store<ChunkStore> store, Vector3d position) {
    var spatial = store.getResource(BlockModule.get().getItemContainerSpatialResourceType());
    var results = SpatialResource.<ChunkStore>getThreadLocalReferenceList();
    spatial.getSpatialStructure().ordered3DAxis(position, RADIUS + 1, RADIUS + 1, RADIUS + 1, results);
    Map<String, Destination> destinations = new HashMap<>();

    for (var ref : results) {
      if (!ref.isValid()) continue;
      var chest = store.getComponent(ref, ItemContainerBlock.getComponentType());
      var block = store.getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
      if (chest == null || block == null || !block.getSectionRef().isValid()) continue;
      var section = store.getComponent(block.getSectionRef(), ChunkSection.getComponentType());
      if (section == null) continue;

      int index = block.getIndex();
      double distance = position.distanceSquared(
          ChunkUtil.worldCoordFromLocalCoord(section.getX(), ChunkUtil.xFromIndex(index)) + 0.5,
          ChunkUtil.worldCoordFromLocalCoord(section.getY(), ChunkUtil.yFromIndex(index)) + 0.5,
          ChunkUtil.worldCoordFromLocalCoord(section.getZ(), ChunkUtil.zFromIndex(index)) + 0.5);
      if (distance > RADIUS * RADIUS) continue;

      var container = chest.getItemContainer();
      Map<String, Long> quantities = new HashMap<>();
      container.forEach((slot, stack) -> {
        if (!ItemStack.isEmpty(stack)) {
          quantities.merge(stack.getItemId(), (long) stack.getQuantity(), Long::sum);
        }
      });
      quantities.forEach((itemId, quantity) -> {
        var current = destinations.get(itemId);
        if (current == null || quantity > current.quantity()
            || quantity == current.quantity() && distance < current.distanceSquared()) {
          destinations.put(itemId, new Destination(container, quantity, distance));
        }
      });
    }
    return destinations;
  }

  private record Destination(ItemContainer container, long quantity, double distanceSquared) {}
}
