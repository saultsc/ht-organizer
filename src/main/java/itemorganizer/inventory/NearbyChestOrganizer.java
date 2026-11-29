package itemorganizer.inventory;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.entity.item.PickupItemComponent;
import com.hypixel.hytale.server.core.modules.entity.item.PreventPickup;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import itemorganizer.internal.InventoryContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.joml.Vector3d;

public final class NearbyChestOrganizer {
  private static final int RADIUS = 20;
  private static final int DELAY_MILLIS = 750;
  private static final String NO_DESTINATION = "server.itemorganizer.noDestination";
  private static final List<NativeInventorySection> SOURCES =
      List.of(NativeInventorySection.STORAGE, NativeInventorySection.HOTBAR);

  private NearbyChestOrganizer() {}

  public static void organize(InventoryContext context) {
    if (InventoryOperations.locked(context.ref(), context.store())) return;
    var transform = context.store().getComponent(context.ref(), TransformComponent.getComponentType());
    if (transform == null) return;

    var chunkStore = context.store().getExternalData().getWorld().getChunkStore().getStore();
    var destinations = findDestinations(chunkStore, transform.getPosition());
    List<Transfer> transfers = new ArrayList<>();
    for (var section : SOURCES) {
      var inventory = InventoryOperations.resolveContainer(context.ref(), context.store(), section);
      if (inventory == null) continue;
      for (short slot = 0; slot < inventory.getCapacity(); slot++) {
        var stack = inventory.getItemStack(slot);
        if (ItemStack.isEmpty(stack)) continue;
        if (section == NativeInventorySection.HOTBAR && stack.getItem().getWeapon() != null) continue;
        var destination = destinations.get(stack.getItemId());
        if (destination != null) {
          transfers.add(new Transfer(section, inventory, slot, stack, destination));
        }
      }
    }
    if (transfers.isEmpty()) {
      context.playerRef().sendMessage(Message.translation(NO_DESTINATION));
      return;
    }
    var world = context.store().getExternalData().getWorld();
    HytaleServer.SCHEDULED_EXECUTOR.schedule(() -> {
      if (context.ref().isValid()) {
        world.execute(() -> send(context, transfers));
      }
    }, DELAY_MILLIS, TimeUnit.MILLISECONDS);
  }

  private static void send(InventoryContext context, List<Transfer> transfers) {
    if (context.playerRef().getReference() != context.ref()
        || InventoryOperations.locked(context.ref(), context.store())) return;
    var player = context.store().getComponent(context.ref(), Player.getComponentType());
    if (player == null || player.getGameMode() != GameMode.Adventure) return;

    List<Flight> flights = new ArrayList<>();
    for (var transfer : transfers) {
      var source = InventoryOperations.resolveContainer(context.ref(), context.store(), transfer.section());
      if (source != transfer.source() || !InventoryOperations.validSlot(source, transfer.slot())
          || !transfer.stack().equals(source.getItemStack(transfer.slot()))) continue;
      var destination = transfer.destination();
      if (!destination.ref().isValid()) continue;
      var chest = destination.ref().getStore().getComponent(destination.ref(), ItemContainerBlock.getComponentType());
      if (chest == null || chest.getItemContainer() != destination.container()) continue;
      var move = source.moveItemStackFromSlot(
          transfer.slot(), transfer.stack().getQuantity(), destination.container(), false, true);
      if (move == null || !move.succeeded()) continue;
      var remainder = move.getAddTransaction().getRemainder();
      if (ItemStack.isEmpty(remainder) || remainder.getQuantity() < transfer.stack().getQuantity()) {
        flights.add(new Flight(transfer.stack(), destination.center()));
      }
    }
    if (flights.isEmpty()) {
      context.playerRef().sendMessage(Message.translation(NO_DESTINATION));
      return;
    }
    var transform = context.store().getComponent(context.ref(), TransformComponent.getComponentType());
    if (transform != null) {
      var start = new Vector3d(transform.getPosition()).add(0, 1.35, 0);
      animate(context.store(), start, flights);
      SoundUtil.playSoundEvent2dToPlayer(
          context.playerRef(),
          SoundEvent.getAssetMap().getIndex("SFX_Player_Pickup_Item"),
          SoundCategory.UI);
    }
  }

  private static void animate(Store<EntityStore> store, Vector3d start, List<Flight> flights) {
    Map<Vector3d, Ref<EntityStore>> targets = new HashMap<>();
    for (var flight : flights) {
      var target = targets.computeIfAbsent(flight.center(), center -> {
        var marker = EntityStore.REGISTRY.newHolder();
        marker.addComponent(TransformComponent.getComponentType(),
            new TransformComponent(new Vector3d(center), Rotation3f.IDENTITY));
        marker.addComponent(DespawnComponent.getComponentType(),
            DespawnComponent.despawnInSeconds(store.getResource(TimeResource.getResourceType()), 3));
        marker.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());
        return store.addEntity(marker, AddReason.SPAWN);
      });
      if (target == null) continue;

      var visual = ItemComponent.generatePickedUpItem(flight.stack(), start, store, target);
      visual.ensureComponent(PreventPickup.getComponentType());
      float duration = (float) Math.clamp(start.distance(flight.center()) / 12, 0.65, 1.8);
      visual.getComponent(PickupItemComponent.getComponentType()).setInitialLifeTime(duration);
      store.addEntity(visual, AddReason.SPAWN);
    }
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
      var center = new Vector3d(
          ChunkUtil.worldCoordFromLocalCoord(section.getX(), ChunkUtil.xFromIndex(index)) + 0.5,
          ChunkUtil.worldCoordFromLocalCoord(section.getY(), ChunkUtil.yFromIndex(index)) + 0.5,
          ChunkUtil.worldCoordFromLocalCoord(section.getZ(), ChunkUtil.zFromIndex(index)) + 0.5);
      double distance = position.distanceSquared(center);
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
          destinations.put(itemId, new Destination(ref, container, quantity, distance, center));
        }
      });
    }
    return destinations;
  }

  private record Destination(
      Ref<ChunkStore> ref, ItemContainer container, long quantity, double distanceSquared, Vector3d center) {}

  private record Transfer(
      NativeInventorySection section, ItemContainer source, short slot, ItemStack stack,
      Destination destination) {}

  private record Flight(ItemStack stack, Vector3d center) {}
}
