package itemorganizer.inventory;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.ui.ItemGridSlot;
import org.bson.BsonDocument;

public final class InventoryDisplay {
    private InventoryDisplay() {}

    public static ItemGridSlot slot(ItemStack stack) {
        return slot(stack, metadataDescription(stack));
    }

    public static ItemGridSlot slot(ItemStack stack, String description) {
        ItemGridSlot display = new ItemGridSlot();
        display.setActivatable(true);
        if (ItemStack.isEmpty(stack)) return display;

        ItemStack copy = stack.withMetadata((BsonDocument) null);
        copy.setOverrideDroppedItemAnimation(stack.getOverrideDroppedItemAnimation());
        display.setItemStack(copy);

        ItemDisplayMetadata metadata = stack.getFromMetadataOrNull(ItemDisplayMetadata.KEYED_CODEC);
        Message nameMsg = metadata != null ? metadata.getName() : null;
        if (nameMsg != null && nameMsg.getRawText() != null) {
            display.setName(nameMsg.getRawText());
        }
        if (description != null) {
            display.setDescription(description);
        } else if (metadata != null && metadata.getDescription() != null && metadata.getDescription().getRawText() != null) {
            display.setDescription(metadata.getDescription().getRawText());
        }
        return display;
    }

    static String metadataDescription(ItemStack stack) {
        if (ItemStack.isEmpty(stack)) return null;
        ItemDisplayMetadata metadata = stack.getFromMetadataOrNull(ItemDisplayMetadata.KEYED_CODEC);
        return metadata == null || metadata.getDescription() == null ? null : metadata.getDescription().getRawText();
    }
}
