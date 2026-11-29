package itemorganizer.ui.player;

import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.ItemUtils;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSettings;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import itemorganizer.internal.InventoryContentEvent;
import itemorganizer.internal.InventoryContext;
import itemorganizer.internal.InventoryEventBindings;
import itemorganizer.inventory.InventoryOperations;

import java.util.Objects;

public final class PlayerInventoryPanel {
    public static final String TOGGLE_ARMOR_VISIBILITY = "ToggleArmorVisibility";
    private final UtilitySlotSelector utilitySelector = new UtilitySlotSelector();
    private Snapshot snapshot;
    private String snapshotHost;

    public void build(InventoryContext context, UICommandBuilder commands,
                      InventoryEventBindings events, String hostSelector) {
        for (var slot : ArmorVisibilityPreferences.Slot.values()) {
            events.bind(CustomUIEventBindingType.Activating, slot.selector(), TOGGLE_ARMOR_VISIBILITY, slot.name(), true);
        }
        utilitySelector.build(context, commands, events, hostSelector);

        snapshot = null;
        snapshotHost = null;
        refresh(context, commands, hostSelector);
    }

    public void refresh(InventoryContext context, UICommandBuilder commands, String hostSelector) {
        utilitySelector.refresh(context, commands, hostSelector);
        var next = readSnapshot(context);
        if (Objects.equals(snapshotHost, hostSelector) && next.equals(snapshot)) return;
        commands.set(selector(hostSelector, "#PlayerName.Text"), next.name());
        updateArmorVisibility(commands, hostSelector, next);
        commands.set(selector(hostSelector, "#StatHealth.Text"), next.health());
        commands.set(selector(hostSelector, "#StatStamina.Text"), next.stamina());
        commands.set(selector(hostSelector, "#StatMana.Text"), next.mana());
        commands.set(selector(hostSelector, "#StatDefense.Text"), next.defense());
        snapshot = next;
        snapshotHost = hostSelector;
    }

    public boolean handleEvent(InventoryContext context, InventoryContentEvent event) {
        if (utilitySelector.handleEvent(context, event)) return true;
        if (!TOGGLE_ARMOR_VISIBILITY.equals(event.action())) return false;
        toggleArmorVisibility(context, ArmorVisibilityPreferences.Slot.parse(event.payload()));

        context.requestRefresh();
        return true;
    }

    private static void toggleArmorVisibility(InventoryContext context, ArmorVisibilityPreferences.Slot slot) {
        if (slot == null || InventoryOperations.locked(context.ref(), context.store())) return;
        var armor = context.store().getComponent(context.ref(), InventoryComponent.Armor.getComponentType());
        if (armor == null || slot.ordinal() >= armor.getInventory().getCapacity()
                || ItemStack.isEmpty(armor.getInventory().getItemStack((short) slot.ordinal()))) return;
        var settings = context.store().getComponent(context.ref(), PlayerSettings.getComponentType());
        if (settings == null) settings = PlayerSettings.defaults();
        var option = context.store().getExternalData().getWorld().getGameplayConfig().getPlayerConfig().getArmorVisibilityOption();
        var updated = ArmorVisibilityPreferences.toggle(settings, slot, option);
        if (updated == settings) return;
        context.store().putComponent(context.ref(), PlayerSettings.getComponentType(), updated);

        armor.setOutdatedEquipment(true);
    }

    private static void updateArmorVisibility(UICommandBuilder commands, String hostSelector,
                                              Snapshot state) {
        for (var slot : ArmorVisibilityPreferences.Slot.values()) {
            int bit = 1 << slot.ordinal();
            boolean occupied = (state.occupiedSlots() & bit) != 0;
            boolean allowed = (state.allowedSlots() & bit) != 0;
            boolean hidden = (state.hiddenSlots() & bit) != 0;
            String mount = selector(hostSelector, slot.selector());
            commands.set(mount + ".Visible", occupied);
            commands.set(mount + ".Disabled", !allowed);
            commands.set(mount + " #Visible.Visible", !hidden);
            commands.set(mount + " #Hidden.Visible", hidden);
            commands.set(mount + ".TooltipText", Message.translation(slot.translationKey()));
        }
    }

    private static Snapshot readSnapshot(InventoryContext context) {
        var settings = context.store().getComponent(context.ref(), PlayerSettings.getComponentType());
        if (settings == null) settings = PlayerSettings.defaults();
        var option = context.store().getExternalData().getWorld().getGameplayConfig().getPlayerConfig().getArmorVisibilityOption();
        var armor = context.store().getComponent(context.ref(), InventoryComponent.Armor.getComponentType());
        int occupiedSlots = 0;
        int allowedSlots = 0;
        int hiddenSlots = 0;
        for (var slot : ArmorVisibilityPreferences.Slot.values()) {
            boolean occupied = armor != null && slot.ordinal() < armor.getInventory().getCapacity()
                    && !ItemStack.isEmpty(armor.getInventory().getItemStack((short) slot.ordinal()));
            boolean allowed = slot.allowed(option);
            boolean hidden = allowed && slot.hidden(settings);
            int bit = 1 << slot.ordinal();
            if (occupied) occupiedSlots |= bit;
            if (allowed) allowedSlots |= bit;
            if (hidden) hiddenSlots |= bit;
        }
        var stats = context.store().getComponent(context.ref(), EntityStatMap.getComponentType());
        String defense = "0%";
        if (armor != null) {
            var physical = DamageCause.getAssetMap().getAsset("Physical");
            var effects = context.store().getComponent(context.ref(), EffectControllerComponent.getComponentType());
            var resistance = DamageSystems.ArmorDamageReduction.getResistanceModifiers(
                    context.store().getExternalData().getWorld(), armor.getInventory(),
                    ItemUtils.canApplyItemStackPenalties(context.ref(), context.store()), effects).get(physical);
            if (resistance != null) defense = Math.round(Math.clamp(resistance.multiplierModifier * 100f, 0f, 100f)) + "%";
        }
        return new Snapshot(context.playerRef().getUsername(), context.playerRef().getLanguage(), occupiedSlots,
                allowedSlots, hiddenSlots,
                statText(stats, DefaultEntityStatTypes.getHealth()),
                statText(stats, DefaultEntityStatTypes.getStamina()), statText(stats, DefaultEntityStatTypes.getMana()), defense);
    }

    private static String statText(EntityStatMap stats, int id) {
        var stat = stats == null ? null : stats.get(id);
        return stat == null ? "—" : Math.round(stat.get()) + "/" + Math.round(stat.getMax());
    }

    private static String selector(String host, String localSelector) {
        if (host == null || !host.startsWith("#")) throw new IllegalArgumentException("Player panel host must start with #");
        return host + " " + localSelector;
    }

    private record Snapshot(String name, String language, int occupiedSlots, int allowedSlots, int hiddenSlots,
                            String health, String stamina, String mana, String defense) { }
}
