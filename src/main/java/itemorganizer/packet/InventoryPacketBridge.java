package itemorganizer.packet;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.packets.interface_.Page;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEvent;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageEventType;
import com.hypixel.hytale.protocol.packets.inventory.DropItemStack;
import com.hypixel.hytale.protocol.packets.inventory.SmartMoveItemStack;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.io.adapter.PacketAdapters;
import com.hypixel.hytale.server.core.io.adapter.PacketFilter;
import com.hypixel.hytale.server.core.io.adapter.PlayerPacketWatcher;
import com.hypixel.hytale.server.core.io.handlers.game.GamePacketHandler;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import itemorganizer.inventory.InventoryOperations;
import itemorganizer.ui.InventoryShellPage;

import java.util.Objects;
import java.util.function.BiPredicate;

public final class InventoryPacketBridge implements AutoCloseable {
    @FunctionalInterface
    public interface InventoryOpener {
        void open(Ref<EntityStore> ref, Store<EntityStore> store, PlayerRef playerRef);
    }

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private final InventoryOpener opener;
    private final InventoryPacketRouter<PlayerRef> router;
    private final BiPredicate<PlayerRef, Packet> packetRoute = this::route;
    private PacketFilter inboundRegistration;
    private PacketFilter outboundRegistration;
    private volatile boolean registered;
    private volatile boolean closed;
    public InventoryPacketBridge(InventoryOpener opener) {
        this.opener = Objects.requireNonNull(opener);
        router = new InventoryPacketRouter<>(new InventoryPacketRouter.Actions<>() {
            @Override
            public boolean enqueue(PlayerRef playerRef, Runnable task) {
                return enqueueOnWorld(playerRef, task, () -> { });
            }

            @Override
            public boolean enqueue(PlayerRef playerRef, Runnable task, Runnable discarded) {
                return enqueueOnWorld(playerRef, task, discarded);
            }

            @Override
            public boolean isInventoryOpen(PlayerRef playerRef) {
                return ownedPage(currentContext(playerRef)) != null;
            }

            @Override
            public void openInventory(PlayerRef playerRef) {
                redirect(currentContext(playerRef));
            }

            @Override
            public void closeInventory(PlayerRef playerRef) {
                var context = currentContext(playerRef);
                var page = ownedPage(context);
                if (page != null) {
                    context.player().getPageManager().setPage(context.ref(), context.store(), Page.None);
                }
            }

            @Override
            public void closeWindowZero(PlayerRef playerRef) {
                var context = currentContext(playerRef);
                if (context == null || context.player().getGameMode() != GameMode.Adventure) return;
                var windows = context.player().getWindowManager();
                if (windows.getWindow(0) != null) windows.closeWindow(context.ref(), 0, context.store());
            }

            @Override
            public void relinquishInventory(PlayerRef playerRef) {
                var context = currentContext(playerRef);
                if (ownedPage(context) != null) {
                    context.player().getPageManager().resetPages(playerRef);
                }
            }

            @Override
            public void dropHoveredInventoryItem(PlayerRef playerRef, DropItemStack dropPacket) {
                var context = currentContext(playerRef);
                var page = ownedPage(context);
                if (page != null) page.dropHoveredItem(context.ref(), context.store(), dropPacket);
            }

            @Override
            public void smartMoveInventoryItem(PlayerRef playerRef, SmartMoveItemStack smartPacket) {
                var context = currentContext(playerRef);
                var page = ownedPage(context);
                if (page != null) page.smartMoveItem(context.ref(), context.store(), smartPacket);
            }

            @Override
            public void handleCustomPageInput(PlayerRef playerRef, CustomPageEvent event) {
                var context = currentContext(playerRef);
                var page = ownedPage(context);
                if (context == null) return;
                if (event.type == CustomPageEventType.Data && page != null && router.canDispatchInventoryInput(playerRef)
                        && page.tryHandleInventoryInput(context.ref(), context.store(), event.data)) return;
                context.player().getPageManager().handleLegacyCustomPageEvent(context.ref(), context.store(), event);
            }
        }, InventoryShellPage.class.getName());
    }

    public synchronized void register() {
        if (closed) throw new IllegalStateException("Inventory packet bridge is closed");
        if (registered) return;
        registered = true;
        outboundRegistration = PacketAdapters.registerOutbound((PlayerPacketWatcher) router::observeServerPacket);

        InventoryPacketHooks.install(packetRoute);

        inboundRegistration = (handler, packet) -> InventoryPacketHooks.isHookedPacket(packet)
                && handler instanceof GamePacketHandler game && !InventoryPacketHooks.isHooked(game)
                && route(game.getPlayerRef(), packet);
        PacketAdapters.registerInbound(inboundRegistration);
    }

    public boolean usesTransportHooks(PlayerRef playerRef) {
        return InventoryPacketHooks.isHooked(playerRef.getPacketHandler());
    }

    private boolean route(PlayerRef playerRef, Packet packet) {
        if (playerRef == null || !registered || closed) return false;
        return router.route(playerRef, packet);
    }

    public synchronized void unregister() {
        if (closed) return;
        registered = false;
        closed = true;
        InventoryPacketHooks.uninstall(packetRoute);
        router.close();
        try {
            if (inboundRegistration != null) {
                PacketAdapters.deregisterInbound(inboundRegistration);
                inboundRegistration = null;
            }
        } finally {
            if (outboundRegistration != null) {
                PacketAdapters.deregisterOutbound(outboundRegistration);
                outboundRegistration = null;
            }
        }
    }

    public void disconnect(PlayerRef playerRef) { router.disconnect(playerRef); }

    public void synchronizeGameMode(PlayerRef playerRef) {
        enqueueOnWorld(playerRef, () -> {
            var context = currentContext(playerRef);
            if (context != null) router.observeGameMode(playerRef, context.player().getGameMode());
        }, () -> { });
    }

    public void worldRemoval(PlayerRef playerRef) { router.worldRemoval(playerRef); }

    public int trackedConnections() { return router.trackedConnections(); }

    @Override
    public void close() { unregister(); }

    private boolean enqueueOnWorld(PlayerRef playerRef, Runnable task, Runnable discarded) {
        if (!registered || closed) return false;
        var ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return false;
        var store = ref.getStore();
        var world = store.getExternalData().getWorld();
        try {
            world.execute(() -> {
                if (!registered || closed || playerRef.getReference() != ref || !ref.isValid()
                        || ref.getStore() != store) {
                    discarded.run();
                    return;
                }
                task.run();
            });
            return true;
        } catch (RuntimeException worldStopped) {
            return false;
        }
    }

    private static Context currentContext(PlayerRef playerRef) {
        var ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return null;
        var store = ref.getStore();

        if (!store.getExternalData().getWorld().isInThread()) return null;
        var player = store.getComponent(ref, Player.getComponentType());
        return player == null ? null : new Context(ref, store, playerRef, player);
    }

    private static InventoryShellPage ownedPage(Context context) {
        if (context == null) return null;
        var current = context.player().getPageManager().getCustomPage();
        return current instanceof InventoryShellPage shell && shell.belongsTo(context.playerRef())
                && shell.canRefocus(context.ref(), context.store()) ? shell : null;
    }

    private void redirect(Context context) {
        if (context == null || context.player().getGameMode() != GameMode.Adventure
                || InventoryOperations.locked(context.ref(), context.store())) return;
        try {
            var windows = context.player().getWindowManager();

            if (windows.getWindow(0) != null) windows.closeWindow(context.ref(), 0, context.store());
            opener.open(context.ref(), context.store(), context.playerRef());
        } catch (RuntimeException failure) {
            LOGGER.atWarning().withCause(failure).log("Unable to redirect PocketCrafting to CustomInventory for %s",
                    context.playerRef().getUuid());

            context.player().getPageManager().setPage(context.ref(), context.store(), Page.None);
        }
    }

    private record Context(Ref<EntityStore> ref, Store<EntityStore> store, PlayerRef playerRef, Player player) { }
}
