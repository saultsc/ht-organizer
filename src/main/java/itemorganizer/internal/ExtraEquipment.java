package itemorganizer.internal;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

public final class ExtraEquipment extends InventoryComponent {
    public static final short SLOT_COUNT = 4;
    public static ComponentType<EntityStore, ExtraEquipment> TYPE;
    public static final BuilderCodec<ExtraEquipment> CODEC = BuilderCodec
            .builder(ExtraEquipment.class, ExtraEquipment::new, InventoryComponent.CODEC)
            .append(new com.hypixel.hytale.codec.KeyedCodec<>("LegacyTrueBackpackMigrated", com.hypixel.hytale.codec.Codec.BOOLEAN),
                    (o, value) -> o.legacyTrueBackpackMigrated = value, o -> o.legacyTrueBackpackMigrated).add()

            .append(new com.hypixel.hytale.codec.KeyedCodec<>("HiddenSlots", com.hypixel.hytale.codec.Codec.INTEGER),
                    (o, value) -> o.hiddenSlots = value == null ? 0 : value, o -> o.hiddenSlots).add()
            .build();
    private boolean legacyTrueBackpackMigrated;
    private int hiddenSlots;

    public ExtraEquipment() { super(SLOT_COUNT); }

    @Override public ExtraEquipment clone() {
        var copy = new ExtraEquipment();
        copy.unregisterChangeEvent();
        copy.inventory = new SimpleItemContainer((SimpleItemContainer) inventory);
        copy.legacyTrueBackpackMigrated = legacyTrueBackpackMigrated;
        copy.hiddenSlots = hiddenSlots;
        copy.registerChangeEvent();
        return copy;
    }
}
