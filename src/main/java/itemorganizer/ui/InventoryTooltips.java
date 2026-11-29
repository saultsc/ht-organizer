package itemorganizer.ui;

import com.hypixel.hytale.server.core.Message;

public final class InventoryTooltips {
    private InventoryTooltips() { }

    public static Message sort() {
        return Message.translation("client.inventory.button.autoSort.unassignedTooltip");
    }

    public static Message containerAction(String action) {
        return switch (action) {
            case "TakeAll" -> Message.translation("client.inventory.chest.tooltip.takeAllUnassigned");
            case "PutAll" -> Message.translation("client.inventory.chest.tooltip.putAllUnassigned");
            case "QuickStack" -> Message.translation("client.inventory.chest.tooltip.quickStackUnassigned");
            case "SortBackpack" -> sort();
            default -> throw new IllegalArgumentException("Unknown container action: " + action);
        };
    }
}
