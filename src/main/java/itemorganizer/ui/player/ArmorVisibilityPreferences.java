package itemorganizer.ui.player;

import com.hypixel.hytale.server.core.asset.type.gameplay.PlayerConfig.ArmorVisibilityOption;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSettings;

import java.util.Objects;

public final class ArmorVisibilityPreferences {
    public enum Slot {
        HELMET("#HelmetVisibility", "client.inventory.character.tooltip.toggleHelmVisibility"),
        CUIRASS("#CuirassVisibility", "client.inventory.character.tooltip.toggleCuirassVisibility"),
        GAUNTLETS("#GauntletsVisibility", "client.inventory.character.tooltip.toggleGauntletsVisibility"),
        PANTS("#PantsVisibility", "client.inventory.character.tooltip.togglePantsVisibility");

        private final String selector;
        private final String translationKey;

        Slot(String selector, String translationKey) {
            this.selector = selector;
            this.translationKey = translationKey;
        }

        public String selector() { return selector; }
        public String translationKey() { return translationKey; }

        public boolean allowed(ArmorVisibilityOption option) {
            Objects.requireNonNull(option);
            return switch (this) {
                case HELMET -> option.canHideHelmet();
                case CUIRASS -> option.canHideCuirass();
                case GAUNTLETS -> option.canHideGauntlets();
                case PANTS -> option.canHidePants();
            };
        }

        public boolean hidden(PlayerSettings settings) {
            Objects.requireNonNull(settings);
            return switch (this) {
                case HELMET -> settings.hideHelmet();
                case CUIRASS -> settings.hideCuirass();
                case GAUNTLETS -> settings.hideGauntlets();
                case PANTS -> settings.hidePants();
            };
        }

        public static Slot parse(String value) {
            if (value == null) return null;
            try {
                return valueOf(value);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
    }

    private ArmorVisibilityPreferences() { }

    public static PlayerSettings toggle(PlayerSettings settings, Slot slot, ArmorVisibilityOption option) {
        Objects.requireNonNull(settings);
        Objects.requireNonNull(slot);
        if (!slot.allowed(option)) return settings;
        return new PlayerSettings(
                settings.showEntityMarkers(),
                settings.armorItemsPreferredPickupLocation(),
                settings.weaponAndToolItemsPreferredPickupLocation(),
                settings.usableItemsItemsPreferredPickupLocation(),
                settings.solidBlockItemsPreferredPickupLocation(),
                settings.miscItemsPreferredPickupLocation(),
                settings.creativeSettings(),
                slot == Slot.HELMET ? !settings.hideHelmet() : settings.hideHelmet(),
                slot == Slot.CUIRASS ? !settings.hideCuirass() : settings.hideCuirass(),
                slot == Slot.GAUNTLETS ? !settings.hideGauntlets() : settings.hideGauntlets(),
                slot == Slot.PANTS ? !settings.hidePants() : settings.hidePants(),
                settings.voiceSettings());
    }
}
