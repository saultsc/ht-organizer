package itemorganizer;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerReadyEvent;
import com.hypixel.hytale.server.core.event.events.player.RemovedPlayerFromWorldEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import itemorganizer.internal.ExtraEquipment;
import itemorganizer.inventory.ExtraEquipmentDeathSystem;
import itemorganizer.inventory.InventoryOperations;
import itemorganizer.packet.InventoryPacketBridge;
import itemorganizer.ui.InventoryShellPage;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ItemOrganizerPlugin extends JavaPlugin {
    private final Set<InventoryShellPage> sessions = ConcurrentHashMap.newKeySet();
    private final InventoryPacketBridge packetBridge = new InventoryPacketBridge(this::open);
    private volatile boolean running;

    public ItemOrganizerPlugin(@Nonnull JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        ExtraEquipment.TYPE = getEntityStoreRegistry().registerComponent(
                ExtraEquipment.class, "CustomInventory_ExtraEquipment", ExtraEquipment.CODEC);
        getEntityStoreRegistry().registerSystem(new ExtraEquipmentDeathSystem());

        running = true;
        getEventRegistry().registerGlobal(PlayerReadyEvent.class, this::onPlayerReady);
        getEventRegistry().registerGlobal(PlayerDisconnectEvent.class, event -> {
            packetBridge.disconnect(event.getPlayerRef());
            for (var page : sessions) if (page.belongsTo(event.getPlayerRef())) page.closeForShutdown();
        });
        getEventRegistry().registerGlobal(RemovedPlayerFromWorldEvent.class, event -> {
            var playerRef = event.getHolder().getComponent(PlayerRef.getComponentType());
            if (playerRef != null) {
                packetBridge.worldRemoval(playerRef);
                for (var page : sessions) if (page.belongsTo(playerRef)) page.closeForWorldRemoval(event.getWorld());
            }
        });
    }

    @Override
    protected void start() {
        packetBridge.register();

        for (var playerRef : Universe.get().getPlayers().toArray(new PlayerRef[0])) {
            packetBridge.synchronizeGameMode(playerRef);
        }
    }

    private void onPlayerReady(PlayerReadyEvent event) {
        var ref = event.getPlayerRef();
        if (!running || !ref.isValid()) return;
        var store = ref.getStore();
        var world = store.getExternalData().getWorld();
        Runnable seed = () -> {
            if (!running || !ref.isValid() || ref.getStore() != store) return;
            var playerRef = store.getComponent(ref, PlayerRef.getComponentType());
            if (playerRef != null && playerRef.getReference() == ref) {
                packetBridge.synchronizeGameMode(playerRef);
            }
        };
        if (world.isInThread()) seed.run();
        else {
            try { world.execute(seed); }
            catch (RuntimeException worldStopped) {
            }
        }
    }

    private void open(Ref<EntityStore> ref, Store<EntityStore> store, PlayerRef playerRef) {
        if (!running || !ref.isValid() || ref.getStore() != store || playerRef.getReference() != ref
                || InventoryOperations.locked(ref, store)) return;
        var player = store.getComponent(ref, Player.getComponentType());
        if (player == null || player.getGameMode() != GameMode.Adventure) return;
        if (player.getPageManager().getCustomPage() instanceof InventoryShellPage active
                && active.belongsTo(playerRef) && active.canRefocus(ref, store)) {
            active.refocus(ref, store);
            return;
        }
        var page = new InventoryShellPage(playerRef, sessions::remove);
        sessions.add(page);
        try {
            player.getPageManager().openCustomPage(ref, store, page);
        } catch (RuntimeException failure) {
            page.onDismiss(ref, store);
            throw failure;
        }
    }

    @Override
    protected void shutdown() {
        running = false;
        packetBridge.close();
        for (var page : sessions) page.closeForShutdown();
        sessions.clear();
    }
}
