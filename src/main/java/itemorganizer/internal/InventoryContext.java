package itemorganizer.internal;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Objects;

public record InventoryContext(Ref<EntityStore> ref, Store<EntityStore> store,
                               PlayerRef playerRef, Runnable refreshRequest) {
    public InventoryContext {
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(playerRef, "playerRef");
        Objects.requireNonNull(refreshRequest, "refreshRequest");
    }

    public void requestRefresh() {
        refreshRequest.run();
    }
}
