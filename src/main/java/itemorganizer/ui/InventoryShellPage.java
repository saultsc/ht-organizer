package itemorganizer.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.function.FunctionCodec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.util.RawJsonReader;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.packets.interface_.CustomPage;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.protocol.packets.interface_.Page;
import com.hypixel.hytale.protocol.packets.inventory.DropItemStack;
import com.hypixel.hytale.protocol.packets.inventory.SmartMoveItemStack;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.builtin.adventure.memories.component.PlayerMemories;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.ItemGridSlot;
import com.hypixel.hytale.server.core.ui.PatchStyle;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import itemorganizer.internal.*;
import itemorganizer.inventory.NativeInventoryContent;
import itemorganizer.inventory.NativeInventorySection;
import itemorganizer.inventory.NearbyChestOrganizer;
import itemorganizer.inventory.InventoryOperations;
import itemorganizer.inventory.PocketCraftingContent;
import itemorganizer.inventory.CollectedMemoriesContent;
import itemorganizer.inventory.BackpackInventoryContent;
import itemorganizer.ui.player.PlayerInventoryPanel;
import itemorganizer.ui.player.UtilitySlotSelector;

import java.util.Objects;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class InventoryShellPage extends InteractiveCustomUIPage<InventoryShellPage.Event> {
  private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
  public static final String DEFAULT_PAGE = "inventory:native";
  public static final String MEMORIES_PAGE = "inventory:memories";
  public static final String BACKPACK_PAGE = "inventory:backpack";

  private static final String INVENTORY_PANELS = "@inventory:panels";
  private static final String PLAYER_PANEL = "@inventory:player";
  private static final int MAX_VISIBLE_BACKPACK_SLOTS = 45;
  private final NativeInventoryContent inventoryPanels;
  private final PlayerInventoryPanel playerPanel = new PlayerInventoryPanel();
  private static final java.util.List<String> TABS =
      java.util.List.of(DEFAULT_PAGE, MEMORIES_PAGE, BACKPACK_PAGE);
  private static final String ORGANIZE = "Organize";
  private String navigationInstanceId;
  private final Consumer<InventoryShellPage> dismissedCallback;
  private final AtomicBoolean refreshQueued = new AtomicBoolean();
  private final AtomicBoolean panelRefreshQueued = new AtomicBoolean();
  private ScheduledFuture<?> panelRefresh;
  private String renderedPageId;
  private String pageInstanceId = UUID.randomUUID().toString();
  private InventoryContent activeContent;
  private volatile InventoryContext activeContext;
  private String pageId = DEFAULT_PAGE;
  private String sessionId;

  private String contentSessionId;
  private long revision;
  private volatile boolean dismissed;
  private NativeTabState nativeTabState;
  private String memoriesTabSelector;
  private String backpackTabSelector;

  public InventoryShellPage(PlayerRef playerRef, Consumer<InventoryShellPage> dismissedCallback) {
    super(playerRef, CustomPageLifetime.CanDismissOrCloseThroughInteraction, Event.CODEC);
    this.inventoryPanels = new NativeInventoryContent();
    this.dismissedCallback = Objects.requireNonNull(dismissedCallback);
  }

  @Override
  public void build(
      Ref<EntityStore> ref,
      UICommandBuilder commands,
      UIEventBuilder events,
      Store<EntityStore> store) {
    activeContext = createContext(ref, store);
    render(commands, events, true);
    startPanelRefresh();
  }

  public void refocus(Ref<EntityStore> ref, Store<EntityStore> store) {
    if (!canRefocus(ref, store) || !remainInAdventure(ref, store)) return;
    activeContext = createContext(ref, store);
    var commands = new UICommandBuilder();
    var events = new UIEventBuilder();
    try {
      render(commands, events, true);
      var player = store.getComponent(ref, Player.getComponentType());
      if (player != null && isActive(ref, store)) {
        player
            .getPageManager()
            .updateLegacyCustomPage(
                new CustomPage(
                    getClass().getName(),
                    true,
                    true,
                    getLifetime(),
                    commands.getCommands(),
                    events.getEvents()));
      }
    } catch (RuntimeException failure) {
      if (isActive(ref, store)) {
        store
            .getComponent(ref, Player.getComponentType())
            .getPageManager()
            .setPage(ref, store, Page.None);
      } else onDismiss(ref, store);
      throw failure;
    }
  }

  private void render(UICommandBuilder commands, UIEventBuilder events, boolean initial) {
    if ((MEMORIES_PAGE.equals(pageId) && memoryCapacity(activeContext) == 0)
        || (BACKPACK_PAGE.equals(pageId) && backpackCapacity(activeContext) == 0)) {
      pageId = DEFAULT_PAGE;
    }
    boolean pageChanged = !pageId.equals(renderedPageId);
    if (pageChanged) {
      dismissContent();
      renderedPageId = pageId;
      activeContent =
          switch (pageId) {
            case MEMORIES_PAGE -> new CollectedMemoriesContent();
            case BACKPACK_PAGE -> new BackpackInventoryContent();
            default -> new PocketCraftingContent();
          };
    }
    boolean keepBackpackBody =
        !initial && !pageChanged && activeContent instanceof BackpackInventoryContent;
    sessionId = pageInstanceId + ":" + (++revision);
    if (initial) navigationInstanceId = UUID.randomUUID().toString();

    if (initial) {
      commands.append("Inventory/InventoryShell.ui");
      commands.set(
          "#InventoryBackdrop #InventoryDropZone.Slots", new ItemGridSlot[] {new ItemGridSlot()});
      commands.append("Inventory/Navigation.ui");
      commands.set("#NavigationVersionLabel.Text", GameVersionLabel.text());
      commands.append("Inventory/InputHints.ui");
      commands.append("#PlayerPanelHost", "Inventory/PlayerPanel.ui");
      commands.append("#InventoryPanelHost", "Inventory/InventoryPanel.ui");
      commands.append("#OrganizerHost", "ItemOrganizer/OrganizerButton.ui");
      commands.set("#ItemOrganizerButton.TooltipText", Message.translation("server.itemorganizer.organize"));
    } else if (pageChanged) {
      commands.clear("#ContentHost");
    }

    if (initial) {
      var backdropEvents =
          new InventoryEventBindings(
              events, "#InventoryBackdrop", INVENTORY_PANELS, pageInstanceId);
      backdropEvents.bind(
          CustomUIEventBindingType.Dropped, "#InventoryDropZone", "DropOutside", "", false);
      var hintsEvents =
          new InventoryEventBindings(
              events, "#InventoryHelpHints", INVENTORY_PANELS, pageInstanceId);
      hintsEvents.bind(
          CustomUIEventBindingType.Activating, "#InventoryDropButton", "DropSelected", "", false);
      hintsEvents.bind(
          CustomUIEventBindingType.Activating,
          "#InventoryDropButtonActive",
          "DropSelected",
          "",
          false);
      playerPanel.build(
          activeContext,
          commands,
          new InventoryEventBindings(events, "#PlayerPanelHost", PLAYER_PANEL, pageInstanceId),
          "#PlayerPanelHost");
      inventoryPanels.build(
          activeContext,
          commands,
          new InventoryEventBindings(events, "#InventoryShell", INVENTORY_PANELS, pageInstanceId),
          "#InventoryShell");
      events.addEventBinding(
          CustomUIEventBindingType.Activating,
          "#NavigationInventoryButton",
          persistentCoreEvent("Close"));
      events.addEventBinding(
          CustomUIEventBindingType.Activating,
          "#InventoryBackButton",
          persistentCoreEvent("Close"));
      events.addEventBinding(
          CustomUIEventBindingType.Activating, "#NavigationMapButton", persistentCoreEvent("Map"));
      events.addEventBinding(
          CustomUIEventBindingType.Activating,
          "#NavigationChaptersButton",
          persistentCoreEvent("Chapters"));
      events.addEventBinding(
          CustomUIEventBindingType.Activating,
          "#ItemOrganizerButton",
          persistentCoreEvent(ORGANIZE),
          false);
    } else {
      inventoryPanels.refresh(activeContext, commands, "#InventoryShell");
      playerPanel.refresh(activeContext, commands, "#PlayerPanelHost");
    }
    renderHeader(commands, events, initial || pageChanged);
    commands.set(
        "#NavigationMapButton.Disabled",
        !activeContext
            .store()
            .getExternalData()
            .getWorld()
            .getWorldMapManager()
            .isWorldMapEnabled());
    if (!(activeContent instanceof BackpackInventoryContent)) inventoryPanels.unmountBackpack();
    memoriesTabSelector = null;
    backpackTabSelector = null;

    for (int index = 0; index < TABS.size(); index++) {
      String tab = TABS.get(index);
      if (initial) commands.append("#Navigation", "Inventory/NavigationButton.ui");
      String selector = "#Navigation[" + index + "] #EntryButton";
      commands.setObject("#Navigation[" + index + "].Anchor", tabAnchor(index));
      renderTab(commands, selector, tab, pageId.equals(tab));
      if (MEMORIES_PAGE.equals(tab)) memoriesTabSelector = selector;
      if (BACKPACK_PAGE.equals(tab)) backpackTabSelector = selector;
      if (initial)
        events.addEventBinding(CustomUIEventBindingType.Activating, selector, navigationEvent(tab));
    }
    applyCharacterTabLayout(commands, TABS.size());
    nativeTabState = readNativeTabState(activeContext);
    writeNativeBadges(commands, nativeTabState);

    if (!keepBackpackBody) {
      var bindings = new InventoryEventBindings(events, "#ContentHost", pageId, sessionId);
      if (!initial && !pageChanged)
        activeContent.refresh(activeContext, commands, bindings, "#ContentHost");
      else activeContent.build(activeContext, commands, bindings, "#ContentHost");

      if (initial || pageChanged || bindings.bindingCount() > 0) contentSessionId = sessionId;
    }
    if (activeContent instanceof BackpackInventoryContent) {
      inventoryPanels.mountBackpack(
          activeContext,
          commands,
          new InventoryEventBindings(events, "#InventoryShell", INVENTORY_PANELS, pageInstanceId),
          "#InventoryShell",
          !keepBackpackBody);
      commands.set(
          "#ContentHost #BackpackGrid.ShowScrollbar",
          backpackCapacity(activeContext) > MAX_VISIBLE_BACKPACK_SLOTS);
    }
  }

  private InventoryContext createContext(Ref<EntityStore> ref, Store<EntityStore> store) {
    return new InventoryContext(ref, store, playerRef, this::requestRefresh);
  }

  private static void runOnWorld(World world, Runnable task) {
    if (world.isInThread()) task.run();
    else world.execute(task);
  }

  private void renderHeader(UICommandBuilder commands, UIEventBuilder events, boolean mount) {
    if (mount) commands.clear("#PageHeaderActions");
    boolean memories = activeContent instanceof CollectedMemoriesContent;
    boolean backpack = activeContent instanceof BackpackInventoryContent;
    boolean crafting = activeContent instanceof PocketCraftingContent;
    int capacity = backpack ? backpackCapacity(activeContext) : 0;
    applyContentLayout(commands, backpack, memories, capacity);
    if (crafting || memories) {
      commands.set(
          "#PageTitle.Text",
          Message.translation(
              crafting ? "client.inventory.fieldcraft.title" : "client.inventory.memories.title"));
    } else {
      commands.set("#PageTitle.Text", "");
    }
    if (crafting) {
      var content = (PocketCraftingContent) activeContent;
      if (mount) {
        commands.append("#PageHeaderActions", "Inventory/CraftingHeader.ui");
        commands.set("#CraftingSearch.Value", content.getSearch());
        bindRecipeSearch(events, pageInstanceId);
        events.addEventBinding(
            CustomUIEventBindingType.Activating,
            "#ToggleUnknownRecipes",
            headerEvent("CraftingHeader", "ToggleUnknownRecipes"));
      }
      applyRecipeVisibility(commands, content.isHideUnknownRecipes());
    } else if (memories) {
      if (mount) commands.append("#PageHeaderActions", "Inventory/Memories/Count.ui");
      commands.set(
          "#MemoryCount.Text", memoryCount(activeContext) + "/" + memoryCapacity(activeContext));
    } else if (backpack && mount) {
      commands.append("#PageHeaderActions", "Inventory/BackpackActions.ui");
      String[] ids = {
        "#TakeAllButton", "#PutAllButton", "#QuickStackButton", "#BackpackSortButton"
      };
      String[] actions = {"TakeAll", "PutAll", "QuickStack", "SortBackpack"};
      for (int index = 0; index < ids.length; index++) {
        events.addEventBinding(
            CustomUIEventBindingType.Activating,
            ids[index],
            headerEvent("BackpackHeader", actions[index]));
        commands.set(
            ids[index] + ".TooltipText", InventoryTooltips.containerAction(actions[index]));
      }
    }
  }

  static void applyCharacterTabLayout(UICommandBuilder commands, int entries) {
    var anchor = new Anchor();
    anchor.setLeft(Value.of(303));
    anchor.setTop(Value.of(98));
    anchor.setWidth(Value.of(72));
    anchor.setHeight(Value.of(Math.max(212, entries * 67 + 11)));
    commands.setObject("#CharacterTabs.Anchor", anchor);
  }

  static void applyContentLayout(
      UICommandBuilder commands, boolean backpack, boolean memories, int capacity) {
    var anchor = new Anchor();
    int visibleSlots = Math.max(1, Math.min(capacity, MAX_VISIBLE_BACKPACK_SLOTS));
    int panelHeight = memories ? 423 : 422;
    if (backpack) panelHeight = 70 + ((visibleSlots + 8) / 9) * 76;
    anchor.setHeight(Value.of(panelHeight));
    commands.setObject("#ContentPanel.Anchor", anchor);
    commands.set(
        "#ContentPanel #Content.Padding",
        Value.ref(
            "Inventory/InventoryShell.ui",
            memories
                ? "MemoriesContentPadding"
                : backpack
                    ? capacity > MAX_VISIBLE_BACKPACK_SLOTS
                        ? "ScrollableBackpackContentPadding"
                        : "BackpackContentPadding"
                    : "CraftingContentPadding"));
    commands.set(
        "#PageTitle.Style",
        Value.ref(
            "Inventory/InventoryShell.ui",
            memories ? "MemoriesPanelTitleStyle" : "PanelTitleStyle"));
  }

  static void applyRecipeVisibility(UICommandBuilder commands, boolean hideUnknown) {
    commands.set(
        "#ToggleUnknownRecipes.Style",
        Value.ref(
            "Inventory/CraftingHeader.ui",
            hideUnknown ? "HideUnknownRecipesStyle" : "ShowUnknownRecipesStyle"));
  }

  private EventData headerEvent(String action, String contentAction) {
    return new EventData()
        .append("Action", action)
        .append("ContentAction", contentAction)
        .append("SessionId", pageInstanceId);
  }

  public static void bindRecipeSearch(UIEventBuilder events, String pageInstanceId) {
    events.addEventBinding(
        CustomUIEventBindingType.ValueChanged,
        "#CraftingSearch",
        new EventData()
            .append("Action", "CraftingHeader")
            .append("ContentAction", "FilterRecipes")
            .append("SessionId", pageInstanceId)
            .append(Event.SEARCH_QUERY, "#CraftingSearch.Value"),
        false);
  }

  private static String tabIconPath(String icon, String state) {
    return "Recipes".equals(icon)
        ? "Common/RecipesIcon.png"
        : "Inventory/Textures/" + icon + state + "Icon.png";
  }

  private void renderTab(UICommandBuilder commands, String selector, String id, boolean selected) {
    String icon =
        DEFAULT_PAGE.equals(id)
            ? "PocketCrafting"
            : MEMORIES_PAGE.equals(id)
                ? "Memories"
                : BACKPACK_PAGE.equals(id) ? "Backpack" : "Recipes";
    boolean locked =
        MEMORIES_PAGE.equals(id) && memoryCapacity(activeContext) == 0
            || BACKPACK_PAGE.equals(id) && backpackCapacity(activeContext) == 0;
    commands.set(selector + ".Disabled", locked);
    String tooltip =
        switch (id) {
          case DEFAULT_PAGE -> "client.inventory.character.tooltip.togglePocketCrafting";
          case MEMORIES_PAGE ->
              locked
                  ? "client.inventory.character.tooltip.lockedMemories"
                  : "client.inventory.character.tooltip.toggleMemories";
          case BACKPACK_PAGE ->
              locked
                  ? "client.inventory.character.tooltip.lockedBackpack"
                  : "client.inventory.character.tooltip.toggleBackpack";
          default -> throw new IllegalArgumentException("Unknown inventory tab: " + id);
        };
    commands.set(selector + ".TooltipText", Message.translation(tooltip));
    commands.setObject(
        selector + " #IconInactive.Background",
        new PatchStyle(Value.of(tabIconPath(icon, locked ? "Locked" : ""))));
    commands.setObject(
        selector + " #IconActive.Background",
        new PatchStyle(Value.of(tabIconPath(icon, "Active"))));
    int size = "Backpack".equals(icon) ? 50 : 48;
    var iconAnchor = new Anchor();
    iconAnchor.setWidth(Value.of(size));
    iconAnchor.setHeight(Value.of(size));
    if ("Memories".equals(icon)) iconAnchor.setTop(Value.of(12));
    commands.setObject(selector + " #IconInactive.Anchor", iconAnchor);
    commands.setObject(selector + " #IconActive.Anchor", iconAnchor);
    commands.set(selector + " #IconInactive.Visible", !selected);
    commands.set(selector + " #IconActive.Visible", selected);
    commands.set(
        selector + ".Style",
        Value.ref("Inventory/NavigationButton.ui", selected ? "ActiveStyle" : "DefaultStyle"));
    commands.set(selector + " #Lock.Visible", locked);
    commands.set(selector + " #Alert.Visible", locked && MEMORIES_PAGE.equals(id));
  }

  private static Anchor tabAnchor(int index) {
    var anchor = new Anchor();
    anchor.setTop(Value.of(4 + index * 67));
    anchor.setWidth(Value.of(70));
    anchor.setHeight(Value.of(70));
    return anchor;
  }

  private static int memoryCapacity(InventoryContext context) {
    var memories = context.store().getComponent(context.ref(), PlayerMemories.getComponentType());
    return memories == null ? 0 : memories.getMemoriesCapacity();
  }

  private static int memoryCount(InventoryContext context) {
    var memories = context.store().getComponent(context.ref(), PlayerMemories.getComponentType());
    return memories == null ? 0 : memories.getRecordedMemories().size();
  }

  private static int backpackCapacity(InventoryContext context) {
    var backpack =
        InventoryOperations.resolveContainer(
            context.ref(), context.store(), NativeInventorySection.BACKPACK);
    return backpack == null ? 0 : backpack.getCapacity();
  }

  private static NativeTabState readNativeTabState(InventoryContext context) {
    var backpack =
        InventoryOperations.resolveContainer(
            context.ref(), context.store(), NativeInventorySection.BACKPACK);
    return new NativeTabState(
        memoryCapacity(context),
        memoryCount(context),
        backpack == null ? 0 : backpack.getCapacity(),
        InventorySlotUsage.occupiedSlots(backpack));
  }

  private void writeNativeBadges(UICommandBuilder commands, NativeTabState state) {
    if (memoriesTabSelector != null) {
      commands.set(memoriesTabSelector + " #Badge.Visible", state.memoryCount() > 0);
      commands.set(memoriesTabSelector + " #BadgeCount.Text", String.valueOf(state.memoryCount()));
    }
    if (backpackTabSelector != null) {
      commands.set(backpackTabSelector + " #Badge.Visible", state.backpackCount() > 0);
      commands.set(
          backpackTabSelector + " #BadgeCount.Text", String.valueOf(state.backpackCount()));
    }
  }

  private record NativeTabState(
      int memoryCapacity, int memoryCount, int backpackCapacity, int backpackCount) {}

  private EventData navigationEvent(String target) {
    return new EventData()
        .append("Action", "Navigate")
        .append("Target", target)
        .append("SessionId", navigationInstanceId);
  }

  private EventData persistentCoreEvent(String action) {
    return new EventData().append("Action", action).append("SessionId", pageInstanceId);
  }

  @Override
  public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event event) {
    boolean panelEvent =
        "Content".equals(event.action)
            && (INVENTORY_PANELS.equals(event.pageId) || PLAYER_PANEL.equals(event.pageId));
    boolean persistentEvent =
        panelEvent
            || "Close".equals(event.action)
            || "Map".equals(event.action)
            || "Chapters".equals(event.action)
            || "Refresh".equals(event.action)
            || "CraftingHeader".equals(event.action)
            || "BackpackHeader".equals(event.action)
            || ORGANIZE.equals(event.action);
    String expectedSession =
        "Navigate".equals(event.action)
            ? navigationInstanceId
            : persistentEvent ? pageInstanceId : contentSessionId;
    if (dismissed
        || !acceptsEvent(expectedSession, event.sessionId)
        || !isActive(ref, store)
        || !remainInAdventure(ref, store)) return;
    switch (event.action == null ? "" : event.action) {
      case "Close" ->
          store
              .getComponent(ref, Player.getComponentType())
              .getPageManager()
              .setPage(ref, store, Page.None);
      case "Map" -> {
        if (store.getExternalData().getWorld().getWorldMapManager().isWorldMapEnabled()) {
          store
              .getComponent(ref, Player.getComponentType())
              .getPageManager()
              .setPage(ref, store, Page.Map);
        }
      }
      case "Chapters" ->
          store
              .getComponent(ref, Player.getComponentType())
              .getPageManager()
              .setPage(ref, store, Page.Chapters);
      case "CraftingHeader", "BackpackHeader" -> {
        if (!Objects.equals(pageId, renderedPageId)) return;
        if (("CraftingHeader".equals(event.action)
                && activeContent instanceof PocketCraftingContent)
            || ("BackpackHeader".equals(event.action)
                && activeContent instanceof BackpackInventoryContent)) {
          activeContent.handleEvent(activeContext, event.headerContentEvent());
          requestRefresh();
        }
      }
      case "Navigate" -> {
        if (event.target != null && TABS.contains(event.target)) {
          pageId = event.target;
          requestRefresh();
        }
      }
      case ORGANIZE -> {
        if (!inventoryPanels.canOrganize()) return;
        var context = activeContext;
        store.getComponent(ref, Player.getComponentType()).getPageManager()
            .setPage(ref, store, Page.None);
        NearbyChestOrganizer.organize(context);
      }
      case "Content" -> {
        var contentEvent =
            new InventoryContentEvent(
                event.contentAction,
                event.payload,
                event.slotIndex,
                event.dragData(),
                event.resolvedMouseButton(),
                event.formValues(),
                event.shiftHeld);
        if (INVENTORY_PANELS.equals(event.pageId)) {
          boolean utilityHover =
              "UtilityWheelHover".equals(event.contentAction)
                  || "UtilityWheelUnhover".equals(event.contentAction);
          if (utilityHover) {
            playerPanel.handleEvent(
                activeContext,
                new InventoryContentEvent(
                    "UtilityWheelHover".equals(event.contentAction)
                        ? UtilitySlotSelector.HOVER
                        : UtilitySlotSelector.UNHOVER,
                    event.payload,
                    event.slotIndex));
          }
          inventoryPanels.handleEvent(activeContext, contentEvent);
          if ("HoverSource".equals(event.contentAction)
              || "UnhoverSource".equals(event.contentAction)
              || "UtilityWheelHover".equals(event.contentAction)
              || "UtilityWheelUnhover".equals(event.contentAction)) {
            if (!inventoryPanels.hasPendingReleasedSources()) {
              var commands = new UICommandBuilder();
              if (utilityHover) playerPanel.refresh(activeContext, commands, "#PlayerPanelHost");
              inventoryPanels.refreshDropAction(activeContext, commands);
              sendPresentationUpdate(ref, store, commands);
              return;
            }
          }
          if (!inventoryPanels.hasPendingReleasedSources()
              && ("DragSource".equals(event.contentAction)
                  || "UtilityWheelDragSource".equals(event.contentAction)
                  || "CancelDrag".equals(event.contentAction)
                  || ("DragPress".equals(event.contentAction)
                      && !contentEvent.rightMouseButton()))) {
            var commands = new UICommandBuilder();
            inventoryPanels.refreshDropAction(activeContext, commands);
            sendPresentationUpdate(ref, store, commands);
            return;
          }
          requestRefresh();
          return;
        }
        if (PLAYER_PANEL.equals(event.pageId)) {
          if (UtilitySlotSelector.HOVER.equals(event.contentAction)) {
            var index = UtilitySlotSelector.parseSlot(event.payload);
            if (index != null && index >= 0) inventoryPanels.observeUtilityHover(index, false);
          } else if (UtilitySlotSelector.HOVER_CENTER.equals(event.contentAction)
              || UtilitySlotSelector.OPEN.equals(event.contentAction)) {
            inventoryPanels.observeUtilityHover(null, true);
          }
          if (playerPanel.handleEvent(activeContext, contentEvent)) {
            if (UtilitySlotSelector.isPresentationEvent(event.contentAction)) {
              var commands = new UICommandBuilder();
              playerPanel.refresh(activeContext, commands, "#PlayerPanelHost");
              inventoryPanels.refreshDropAction(activeContext, commands);
              sendPresentationUpdate(ref, store, commands);
            } else requestRefresh();
          }
          return;
        }

        if (activeContent != null
            && Objects.equals(pageId, renderedPageId)
            && Objects.equals(pageId, event.pageId)) {
          activeContent.handleEvent(activeContext, contentEvent);
          requestRefresh();
        }
      }
      default -> {}
    }
  }

  public boolean tryHandleInventoryInput(
      Ref<EntityStore> ref, Store<EntityStore> store, String rawData) {
    if (rawData == null || !isActive(ref, store)) return false;
    Event event;
    var extraInfo = ExtraInfo.THREAD_LOCAL.get();
    try {
      event = Event.CODEC.decodeJson(new RawJsonReader(rawData.toCharArray()), extraInfo);
    } catch (IOException failure) {
      throw new RuntimeException(failure);
    }
    extraInfo.getValidationResults().logOrThrowValidatorExceptions(LOGGER);
    if (!"Content".equals(event.action)
        || !(INVENTORY_PANELS.equals(event.pageId) || PLAYER_PANEL.equals(event.pageId)))
      return false;
    handleDataEvent(ref, store, event);
    return true;
  }

  public void dropHoveredItem(
      Ref<EntityStore> ref, Store<EntityStore> store, DropItemStack packet) {
    if (dismissed || !isActive(ref, store) || !remainInAdventure(ref, store)) return;
    String payload = packet != null ? (packet.inventorySectionId + ":" + packet.slotId) : "";
    inventoryPanels.handleEvent(
        activeContext, new InventoryContentEvent("DropHovered", payload, null));
    requestRefresh();
  }

  public void dropHoveredItem(Ref<EntityStore> ref, Store<EntityStore> store) {
    dropHoveredItem(ref, store, null);
  }

  public void smartMoveItem(
      Ref<EntityStore> ref, Store<EntityStore> store, SmartMoveItemStack packet) {
    if (dismissed || !isActive(ref, store) || !remainInAdventure(ref, store) || packet == null)
      return;
    inventoryPanels.smartMove(
        activeContext,
        NativeInventorySection.fromId(packet.fromSectionId),
        packet.fromSlotId,
        packet.quantity,
        packet.moveType);
  }

  private void sendPresentationUpdate(
      Ref<EntityStore> ref, Store<EntityStore> store, UICommandBuilder commands) {
    if (commands.getCommands().length == 0) return;
    store
        .getComponent(ref, Player.getComponentType())
        .getPageManager()
        .updateLegacyCustomPage(
            new CustomPage(
                getClass().getName(),
                false,
                false,
                getLifetime(),
                commands.getCommands(),
                new UIEventBuilder().getEvents()));
  }

  public static boolean acceptsEvent(String mountedSession, String eventSession) {
    return mountedSession != null && mountedSession.equals(eventSession);
  }

  private boolean isActive(Ref<EntityStore> ref, Store<EntityStore> store) {
    if (!ref.isValid() || ref.getStore() != store) return false;
    var context = activeContext;
    if (context == null || context.ref() != ref || context.store() != store) return false;
    var player = store.getComponent(ref, Player.getComponentType());
    return player != null && player.getPageManager().getCustomPage() == this;
  }

  private boolean remainInAdventure(Ref<EntityStore> ref, Store<EntityStore> store) {
    var player = store.getComponent(ref, Player.getComponentType());
    if (player != null && player.getGameMode() == GameMode.Adventure) return true;
    if (isActive(ref, store)) player.getPageManager().setPage(ref, store, Page.None);
    return false;
  }

  public boolean canRefocus(Ref<EntityStore> ref, Store<EntityStore> store) {
    return !dismissed && isActive(ref, store);
  }

  private void requestRefresh() {
    if (dismissed) return;
    if (!refreshQueued.compareAndSet(false, true)) return;
    var ref = playerRef.getReference();
    if (ref == null || !ref.isValid()) {
      refreshQueued.set(false);
      return;
    }
    var store = ref.getStore();
    var retainedContext = activeContext;
    if (retainedContext != null && retainedContext.store() != store) {
      refreshQueued.set(false);
      closeForWorldRemoval(retainedContext.store().getExternalData().getWorld());
      return;
    }
    try {
      store
          .getExternalData()
          .getWorld()
          .execute(() -> {
            refreshQueued.set(false);
            if (dismissed || !isActive(ref, store) || !remainInAdventure(ref, store)) return;
            activeContext = createContext(ref, store);
            var commands = new UICommandBuilder();
            var events = new UIEventBuilder();
            try {
              render(commands, events, false);
            } catch (RuntimeException failure) {
              LOGGER.atWarning().withCause(failure).log("Failed to refresh custom inventory");
              var player = store.getComponent(ref, Player.getComponentType());
              if (player != null && isActive(ref, store))
                player.getPageManager().setPage(ref, store, Page.None);
              else onDismiss(ref, store);
              return;
            }

            var player = store.getComponent(ref, Player.getComponentType());
            if (player != null && isActive(ref, store)) {
              player
                  .getPageManager()
                  .updateLegacyCustomPage(
                      new CustomPage(
                          getClass().getName(),
                          false,
                          false,
                          getLifetime(),
                          commands.getCommands(),
                          events.getEvents()));
            }
          });
    } catch (RuntimeException worldStopped) {
      refreshQueued.set(false);
    }
  }

  private void startPanelRefresh() {
    if (panelRefresh != null) return;
    panelRefresh =
        HytaleServer.SCHEDULED_EXECUTOR.scheduleAtFixedRate(
            () -> {
              if (dismissed || !panelRefreshQueued.compareAndSet(false, true)) return;
              var context = activeContext;
              if (context == null) {
                panelRefreshQueued.set(false);
                return;
              }
              try {
                context
                    .store()
                    .getExternalData()
                    .getWorld()
                    .execute(() -> {
                      try {
                        if (dismissed
                            || playerRef.getReference() != context.ref()
                            || !isActive(context.ref(), context.store())
                            || !remainInAdventure(context.ref(), context.store())) return;
                        var commands = new UICommandBuilder();
                        playerPanel.refresh(context, commands, "#PlayerPanelHost");
                        inventoryPanels.refreshHotbar(context, commands, "#InventoryShell");
                        inventoryPanels.refreshUtility(context, commands, "#InventoryShell");
                        var tabs = readNativeTabState(context);
                        if (!tabs.equals(nativeTabState)) {
                          if (nativeTabState != null
                              && (tabs.memoryCapacity() != nativeTabState.memoryCapacity()
                                  || tabs.backpackCapacity() != nativeTabState.backpackCapacity()))
                            requestRefresh();
                          else {
                            writeNativeBadges(commands, tabs);
                            nativeTabState = tabs;
                          }
                        }
                        if (activeContent instanceof CollectedMemoriesContent memories
                            && memories.needsRefresh(context)) requestRefresh();
                        if (commands.getCommands().length == 0) return;
                        var player =
                            context.store().getComponent(context.ref(), Player.getComponentType());
                        player
                            .getPageManager()
                            .updateLegacyCustomPage(
                                new CustomPage(
                                    getClass().getName(),
                                    false,
                                    false,
                                    getLifetime(),
                                    commands.getCommands(),
                                    new UIEventBuilder().getEvents()));
                      } catch (RuntimeException failure) {
                        LOGGER.atWarning().withCause(failure).log(
                            "Failed to update inventory player panel");
                      } finally {
                        panelRefreshQueued.set(false);
                      }
                    });
              } catch (RuntimeException failure) {
                panelRefreshQueued.set(false);
                LOGGER.atWarning().withCause(failure).log(
                    "Failed to queue inventory player panel update");
              }
            },
            1,
            1,
            TimeUnit.SECONDS);
  }

  private void dismissContent() {
    var content = activeContent;
    activeContent = null;
    renderedPageId = null;
    if (content != null) content.onDismiss(activeContext);
  }

  @Override
  public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
    if (dismissed) return;
    var context = activeContext;
    if (context != null) {
      var world = context.store().getExternalData().getWorld();
      if (!world.isInThread()) {
        world.execute(() -> onDismiss(context.ref(), context.store()));
        return;
      }
    }
    dismissed = true;
    if (panelRefresh != null) {
      panelRefresh.cancel(false);
      panelRefresh = null;
    }
    try {
      try {
        dismissContent();
      } finally {
        inventoryPanels.onDismiss(activeContext);
      }
    } finally {
      activeContext = null;
      dismissedCallback.accept(this);
    }
  }

  public void closeForShutdown() {
    var ref = playerRef.getReference();
    var retainedContext = activeContext;
    if (retainedContext == null) return;
    var store = retainedContext.store();
    var contextRef = retainedContext.ref();
    runOnWorld(
        store.getExternalData().getWorld(),
        () -> {
          if (dismissed) return;
          if (ref != null && isActive(ref, store)) {
            store
                .getComponent(ref, Player.getComponentType())
                .getPageManager()
                .setPage(ref, store, Page.None);
          } else onDismiss(contextRef, store);
        });
  }

  public boolean belongsTo(PlayerRef player) {
    return playerRef == player;
  }

  public void closeForWorldRemoval(World world) {
    var retainedContext = activeContext;
    if (retainedContext == null || retainedContext.store().getExternalData().getWorld() != world)
      return;
    runOnWorld(
        world,
        () -> {
          if (!dismissed
              && activeContext != null
              && activeContext.store() == retainedContext.store())
            onDismiss(retainedContext.ref(), retainedContext.store());
        });
  }

  public static final class Event {
    public static final String SEARCH_QUERY = "@SearchQuery";

    private static final Codec<Integer> OPTIONAL_INTEGER =
        new FunctionCodec<>(Codec.INTEGER, value -> value, value -> value);

    private static final Codec<String> MOUSE_BUTTON =
        new Codec<>() {
          @Override
          public String decode(org.bson.BsonValue value, ExtraInfo info) {
            if (value == null || value.isNull()) return null;
            if (value.isString()) return value.asString().getValue();
            if (value.isNumber()) return Integer.toString(value.asNumber().intValue());
            return null;
          }

          @Override
          public org.bson.BsonValue encode(String value, ExtraInfo info) {
            return value == null ? org.bson.BsonNull.VALUE : new org.bson.BsonString(value);
          }

          @Override
          public com.hypixel.hytale.codec.schema.config.Schema toSchema(
              com.hypixel.hytale.codec.schema.SchemaContext context) {
            return Codec.STRING.toSchema(context);
          }
        };

    private static final Codec<String> UI_MOUSE_BUTTON =
        new FunctionCodec<>(
            MOUSE_BUTTON,
            value ->
                value == null
                    ? null
                    : switch (value) {
                      case "0", "1" -> "Left";
                      case "2" -> "Middle";
                      case "3" -> "Right";
                      case "4" -> "XButton1";
                      case "5" -> "XButton2";
                      default -> value;
                    },
            value -> value);
    public static final BuilderCodec<Event> CODEC =
        BuilderCodec.builder(Event.class, Event::new)
            .append(new KeyedCodec<>("Action", Codec.STRING), (d, v) -> d.action = v, d -> d.action)
            .add()
            .append(new KeyedCodec<>("Target", Codec.STRING), (d, v) -> d.target = v, d -> d.target)
            .add()
            .append(new KeyedCodec<>("PageId", Codec.STRING), (d, v) -> d.pageId = v, d -> d.pageId)
            .add()
            .append(
                new KeyedCodec<>("SessionId", Codec.STRING),
                (d, v) -> d.sessionId = v,
                d -> d.sessionId)
            .add()
            .append(
                new KeyedCodec<>("ContentAction", Codec.STRING),
                (d, v) -> d.contentAction = v,
                d -> d.contentAction)
            .add()
            .append(
                new KeyedCodec<>("Payload", Codec.STRING), (d, v) -> d.payload = v, d -> d.payload)
            .add()
            .append(
                new KeyedCodec<>(SEARCH_QUERY, Codec.STRING),
                (d, v) -> d.searchQuery = v,
                d -> d.searchQuery)
            .add()
            .append(
                new KeyedCodec<>("@Text", Codec.STRING),
                (d, v) -> d.textValue = v,
                d -> d.textValue)
            .add()
            .append(
                new KeyedCodec<>("@Color", Codec.STRING),
                (d, v) -> d.colorValue = v,
                d -> d.colorValue)
            .add()
            .append(
                new KeyedCodec<>("@Choice", Codec.STRING),
                (d, v) -> d.choiceValue = v,
                d -> d.choiceValue)
            .add()
            .append(
                new KeyedCodec<>("@Checked", Codec.BOOLEAN),
                (d, v) -> d.checkedValue = v,
                d -> d.checkedValue)
            .add()
            .append(
                new KeyedCodec<>("ShiftHeld", Codec.BOOLEAN),
                (d, v) -> d.shiftHeld = v,
                d -> d.shiftHeld)
            .add()
            .append(
                new KeyedCodec<>("SlotIndex", OPTIONAL_INTEGER),
                (d, v) -> d.slotIndex = v,
                d -> d.slotIndex)
            .add()
            .append(
                new KeyedCodec<>("PressedMouseButton", UI_MOUSE_BUTTON),
                (d, v) -> d.pressedMouseButton = v,
                d -> d.pressedMouseButton)
            .add()
            .append(
                new KeyedCodec<>("DragPressedMouseButton", UI_MOUSE_BUTTON),
                (d, v) -> d.dragPressedMouseButton = v,
                d -> d.dragPressedMouseButton)
            .add()
            .append(
                new KeyedCodec<>("MouseButton", MOUSE_BUTTON),
                (d, v) -> d.mouseButton = v,
                d -> d.mouseButton)
            .add()
            .append(
                new KeyedCodec<>("ClickMouseButton", UI_MOUSE_BUTTON),
                (d, v) -> d.clickMouseButton = v,
                d -> d.clickMouseButton)
            .add()
            .append(new KeyedCodec<>("Button", MOUSE_BUTTON), (d, v) -> d.button = v, d -> d.button)
            .add()
            .append(
                new KeyedCodec<>("SourceInventorySectionId", OPTIONAL_INTEGER),
                (d, v) -> d.sourceInventorySectionId = v,
                d -> d.sourceInventorySectionId)
            .add()
            .append(
                new KeyedCodec<>("SourceSlotId", OPTIONAL_INTEGER),
                (d, v) -> d.sourceSlotId = v,
                d -> d.sourceSlotId)
            .add()
            .append(
                new KeyedCodec<>("DragSourceInventorySectionId", OPTIONAL_INTEGER),
                (d, v) -> d.dragSourceInventorySectionId = v,
                d -> d.dragSourceInventorySectionId)
            .add()
            .append(
                new KeyedCodec<>("DragSourceSlotId", OPTIONAL_INTEGER),
                (d, v) -> d.dragSourceSlotId = v,
                d -> d.dragSourceSlotId)
            .add()
            .append(
                new KeyedCodec<>("ItemStackId", Codec.STRING),
                (d, v) -> d.itemStackId = v,
                d -> d.itemStackId)
            .add()
            .append(
                new KeyedCodec<>("ItemStackQuantity", OPTIONAL_INTEGER),
                (d, v) -> d.itemStackQuantity = v,
                d -> d.itemStackQuantity)
            .add()
            .append(
                new KeyedCodec<>("DragItemStackId", Codec.STRING),
                (d, v) -> d.dragItemStackId = v,
                d -> d.dragItemStackId)
            .add()
            .append(
                new KeyedCodec<>("DragItemStackQuantity", OPTIONAL_INTEGER),
                (d, v) -> d.dragItemStackQuantity = v,
                d -> d.dragItemStackQuantity)
            .add()
            .build();
    public String action;
    public String target;
    public String pageId;
    public String sessionId;
    public String contentAction;
    public String payload;
    public String searchQuery;
    public String textValue;
    public String colorValue;
    public String choiceValue;
    public Boolean checkedValue;
    public Boolean shiftHeld;
    public Integer slotIndex;
    public String pressedMouseButton;
    public String dragPressedMouseButton;
    public String mouseButton;
    public String clickMouseButton;
    public String button;
    public Integer sourceInventorySectionId;
    public Integer sourceSlotId;
    public Integer dragSourceInventorySectionId;
    public Integer dragSourceSlotId;
    public String itemStackId;
    public Integer itemStackQuantity;
    public String dragItemStackId;
    public Integer dragItemStackQuantity;

    public String resolvedMouseButton() {
      if (clickMouseButton != null) return clickMouseButton;
      if (mouseButton != null) return mouseButton;
      if (button != null) return button;
      if ("DragSource".equals(contentAction) || "UtilityWheelDragSource".equals(contentAction)) {
        if (pressedMouseButton != null) return pressedMouseButton;
        return dragPressedMouseButton;
      }

      return null;
    }

    public InventoryContentEvent headerContentEvent() {
      return new InventoryContentEvent(
          contentAction,
          "FilterRecipes".equals(contentAction) && searchQuery != null ? searchQuery : payload,
          slotIndex,
          dragData());
    }

    public Map<String, String> formValues() {
      var values = new HashMap<String, String>();
      if (textValue != null) values.put("@Text", textValue);
      if (colorValue != null) values.put("@Color", colorValue);
      if (choiceValue != null) values.put("@Choice", choiceValue);
      if (checkedValue != null) values.put("@Checked", checkedValue.toString());
      return values;
    }

    public InventoryDragData dragData() {
      return new InventoryDragData(
          sourceInventorySectionId,
          sourceSlotId,
          dragSourceInventorySectionId,
          dragSourceSlotId,
          itemStackId,
          itemStackQuantity,
          dragItemStackId,
          dragItemStackQuantity,
          dragPressedMouseButton);
    }
  }
}
