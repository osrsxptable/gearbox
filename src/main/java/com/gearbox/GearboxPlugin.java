package com.gearbox;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldType;
import net.runelite.api.WorldView;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.ItemQuantityChanged;
import net.runelite.api.events.ItemSpawned;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.overlay.OverlayManager;
import okhttp3.OkHttpClient;

@PluginDescriptor(
	name = "Gearbox",
	description = "Posts your account, bank, gear, progress, loot, deaths, trades and screenshots to an endpoint you set.",
	tags = {"gear", "bank", "sync", "account", "export", "calculator", "dps", "setup", "slayer", "kc", "storage", "shop"}
)
public class GearboxPlugin extends Plugin
{
	static final int LOGIN_SETTLE_TICKS = 5;
	/** Screenshot kind for the second trade screen; the server's own "trade" kind is a different thing. */
	static final String TRADE_SHOT = "player_trade";
	private static final Skill[] SKILLS = skills();
	private static final long BUILD_PERIOD_S = 60;
	private static final EnumSet<WorldType> SKIPPED_WORLDS = EnumSet.of(WorldType.BETA_WORLD,
		WorldType.TOURNAMENT_WORLD, WorldType.PVP_ARENA, WorldType.QUEST_SPEEDRUNNING, WorldType.NOSAVE_MODE);

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private GearboxConfig config;
	@Inject
	private ItemManager itemManager;
	@Inject
	private OkHttpClient okHttpClient;
	@Inject
	private Gson gson;
	@Inject
	private ScheduledExecutorService executor;
	@Inject
	private DrawManager drawManager;
	@Inject
	private ConfigManager configManager;
	@Inject
	private EventBus eventBus;
	@Inject
	private OverlayManager overlayManager;

	private final SnapshotBuilder builder = new SnapshotBuilder();
	private SnapshotUploader uploader;
	private ScheduledFuture<?> timer;
	private int loginTick = -1;
	private boolean loginSnapshotDue;
	/** Set from the client thread and, for saved-setting changes, from the settings panel's thread. */
	private volatile boolean changed;
	private final OfferTracker offers = new OfferTracker();
	private boolean freshLogin;
	private boolean sessionOpen;
	private String sessionHash;
	private String sessionProfile;
	private long sessionStartMs;
	private final int[] xpStart = new int[SKILLS.length];
	private final int[] xpNow = new int[SKILLS.length];
	private final DeathTracker deaths = new DeathTracker();
	private final DropDetector drops = new DropDetector();
	private final PickupDetector pickups = new PickupDetector();
	private final AlchTracker alchs = new AlchTracker();
	private final TradeTracker trades = new TradeTracker();
	private Screenshots shots;
	/** No frame for this many ticks after a shot was asked for: the chat comes back and the shot is dropped. */
	static final int SHOT_WAIT_TICKS = 2;
	private boolean chatHidden;
	private boolean pmsHidden;
	private int hiddenTick = -1;
	private int shotSeq;
	private AccountExtras extras;
	private final SyncStatus status = new SyncStatus();
	private SyncStatusOverlay statusOverlay;
	private ShopClockOverlay shopOverlay;
	private Map<Integer, Long> invCounts;
	private boolean shopOpen;
	private int lastWorld;
	private int[] hop;
	private final int[] levels = new int[SKILLS.length];

	@Provides
	GearboxConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(GearboxConfig.class);
	}

	@Override
	protected void startUp()
	{
		uploader = new SnapshotUploader(okHttpClient, gson, System::currentTimeMillis);
		shots = new Screenshots(okHttpClient, System::currentTimeMillis);
		extras = new AccountExtras(client, new ConfigSettings(configManager, config), eventBus, new SavedSetupsReader(gson),
			() -> SyncLink.parse(config.syncLink()) != null, () -> changed = true, this::record, this::isPlaceholder);
		statusOverlay = new SyncStatusOverlay(this, status, () -> config.syncStatus() && client.getGameState() == GameState.LOGGED_IN,
			this::statusFooter);
		shopOverlay = new ShopClockOverlay(this, client, config::shopRestockClock);
		eventBus.register(extras);
		eventBus.register(shopOverlay);
		overlayManager.add(statusOverlay);
		overlayManager.add(shopOverlay);
		timer = executor.scheduleWithFixedDelay(() -> clientThread.invokeLater(this::onTimer),
			BUILD_PERIOD_S, BUILD_PERIOD_S, TimeUnit.SECONDS);
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			loginTick = client.getTickCount();
			loginSnapshotDue = true;
			clientThread.invokeLater(() ->
			{
				seedOffers();
				lastWorld = client.getWorld();
			});
		}
	}

	private static Skill[] skills()
	{
		List<Skill> out = new ArrayList<>();
		for (Skill s : Skill.values())
		{
			if (!"Overall".equals(s.getName()))
			{
				out.add(s);
			}
		}
		return out.toArray(new Skill[0]);
	}

	private void seedOffers()
	{
		GrandExchangeOffer[] all = client.getGrandExchangeOffers();
		for (int i = 0; all != null && i < all.length; i++)
		{
			offers.changed(i, all[i]);
		}
	}

	@Override
	protected void shutDown()
	{
		if (timer != null)
		{
			timer.cancel(false);
			timer = null;
		}
		uploader.clear();
		shots.clear();
		eventBus.unregister(extras);
		eventBus.unregister(shopOverlay);
		overlayManager.remove(statusOverlay);
		overlayManager.remove(shopOverlay);
		clientThread.invoke(() ->
		{
			restoreChat();
			builder.reset();
			extras.reset();
			status.reset();
			resetMoves();
			lastWorld = 0;
			loginTick = -1;
			loginSnapshotDue = false;
			changed = false;
			sessionOpen = false;
			deaths.reset();
			offers.reset();
		});
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGGED_IN && loginTick < 0)
		{
			loginTick = client.getTickCount();
			loginSnapshotDue = true;
			freshLogin = true;
			lastWorld = client.getWorld();
		}
		else if (state == GameState.LOGGED_IN)
		{
			int world = client.getWorld();
			if (lastWorld > 0 && world != lastWorld)
			{
				hop = new int[]{lastWorld, world};
			}
			lastWorld = world;
		}
		else if (state == GameState.HOPPING)
		{
			resetMoves();
		}
		else if (state == GameState.LOGIN_SCREEN)
		{
			endSession("logout");
			resetMoves();
			lastWorld = 0;
			uploader.flush(false);
			loginTick = -1;
			loginSnapshotDue = false;
			changed = false;
			deaths.reset();
			builder.reset();
			status.reset();
			offers.reset();
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (loginSnapshotDue && settled())
		{
			loginSettled();
		}
		if (deaths.active())
		{
			Map<String, Object> death = deaths.tick(this::held, client.getVarbitValue(VarbitID.GRAVESTONE_DURATION),
				id -> itemManager.getItemPrice(id));
			if (death != null)
			{
				record(death);
			}
		}
		int tick = client.getTickCount();
		if (hiddenTick >= 0 && tick - hiddenTick >= SHOT_WAIT_TICKS)
		{
			restoreChat();
			shots.release();
		}
		for (int[] d : drops.confirm(tick))
		{
			record(GameEvents.move("drop", d[0], d[1]));
		}
		for (int[] p : pickups.confirm(tick))
		{
			record(GameEvents.move("pickup", p[0], p[1]));
		}
		if (trades.shotDue() && visible(InterfaceID.TRADECONFIRM))
		{
			// A tick after the second trade screen opened, so both offers and the other name are drawn.
			shoot(TRADE_SHOT, null);
		}
		Map<String, Object> trade = trades.tick(tick, this::inventory);
		if (trade != null)
		{
			record(trade);
		}
		if (hop != null && active())
		{
			Map<String, Object> ev = GameEvents.worldHop(hop[0], hop[1]);
			hop = null;
			if (ev != null)
			{
				record(ev);
			}
		}
	}

	private void resetMoves()
	{
		drops.clear();
		pickups.clear();
		trades.reset();
		invCounts = null;
		shopOpen = false;
		hop = null;
	}

	private int[][] inventory()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		return ItemReader.read(inv == null ? null : inv.getItems(), this::isPlaceholder);
	}

	/**
	 * The login (or a link set mid-session) has settled. A "login" event goes out only when the session opens on
	 * the settle tick of a fresh login: with no link yet, or on a skipped world, that moment has passed, so a later
	 * session (link set, or a hop to a normal world) starts from then without one.
	 */
	private void loginSettled()
	{
		boolean fresh = freshLogin;
		if (SyncLink.parse(config.syncLink()) == null)
		{
			freshLogin = false;
			loginSnapshotDue = false;
			return;
		}
		if (onSkippedWorld())
		{
			freshLogin = false;
			return;
		}
		if (!readable())
		{
			return;
		}
		loginSnapshotDue = false;
		freshLogin = false;
		startSession(fresh);
		queue(true);
	}

	private void startSession(boolean fresh)
	{
		if (!active())
		{
			return;
		}
		if (fresh)
		{
			record(GameEvents.of("login"));
		}
		for (int i = 0; i < SKILLS.length; i++)
		{
			xpStart[i] = client.getSkillExperience(SKILLS[i]);
			xpNow[i] = xpStart[i];
			levels[i] = client.getRealSkillLevel(SKILLS[i]);
		}
		alchs.baseline(client.getSkillExperience(Skill.MAGIC));
		sessionHash = Long.toString(client.getAccountHash());
		sessionProfile = profileType();
		sessionStartMs = System.currentTimeMillis();
		sessionOpen = true;
	}

	private void endSession(String reason)
	{
		if (!sessionOpen)
		{
			return;
		}
		sessionOpen = false;
		long now = System.currentTimeMillis();
		String[] names = new String[SKILLS.length];
		for (int i = 0; i < SKILLS.length; i++)
		{
			names[i] = SKILLS[i].getName();
		}
		for (Map<String, Object> alch : alchs.drain())
		{
			uploader.event(GameEvents.stamp(alch, sessionHash, sessionProfile, now));
		}
		alchs.reset();
		Map<String, Object> xp = GameEvents.xpGain(names, xpStart, xpNow);
		if (xp != null)
		{
			uploader.event(GameEvents.stamp(xp, sessionHash, sessionProfile, now));
		}
		uploader.event(GameEvents.stamp(GameEvents.logout(now - sessionStartMs, reason), sessionHash,
			sessionProfile, now));
	}

	private Map<String, Object> record(Map<String, Object> ev)
	{
		if (!active())
		{
			return null;
		}
		Map<String, Object> stamped = GameEvents.stamp(ev, Long.toString(client.getAccountHash()), profileType(),
			System.currentTimeMillis());
		uploader.event(stamped);
		return stamped;
	}

	/** The game mode, the same value the snapshot sends as profile_type. */
	private String profileType()
	{
		return RuneScapeProfileType.getCurrent(client).name();
	}

	private int[][] held()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);
		int[][] a = ItemReader.read(inv == null ? null : inv.getItems(), this::isPlaceholder);
		int[][] b = ItemReader.read(worn == null ? null : worn.getItems(), this::isPlaceholder);
		int[][] all = new int[a.length + b.length][];
		System.arraycopy(a, 0, all, 0, a.length);
		System.arraycopy(b, 0, all, a.length, b.length);
		return all;
	}

	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		if (event.getActor() != null && event.getActor() == client.getLocalPlayer() && active())
		{
			deaths.died(held(), client.getVarbitValue(VarbitID.GRAVESTONE_DURATION));
			shoot("death", null);
		}
	}

	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		if (!active() || event.getItems() == null)
		{
			return;
		}
		List<int[]> items = new ArrayList<>();
		for (ItemStack it : event.getItems())
		{
			if (it.getId() > 0 && it.getQuantity() > 0)
			{
				items.add(new int[]{it.getId(), it.getQuantity()});
			}
		}
		if (!items.isEmpty())
		{
			String type = event.getType() == null ? null : event.getType().name();
			Map<String, Object> ev = record(GameEvents.loot(type, event.getName(), items.toArray(new int[0][]),
				itemManager::getItemPrice));
			if (ev != null && ((Number) ev.get("value")).longValue() >= config.screenshotLootValue())
			{
				shoot("loot", (String) ev.get("event_id"));
			}
		}
	}

	@Subscribe
	public void onGrandExchangeOfferChanged(GrandExchangeOfferChanged event)
	{
		GrandExchangeOffer offer = event.getOffer();
		// Tracked with or without a link, so the first fill after a link is set mid-session is not taken as the
		// starting point; record() sends nothing without a link.
		if (offer == null || offer.getState() == GrandExchangeOfferState.EMPTY && client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		Map<String, Object> trade = offers.changed(event.getSlot(), offer);
		if (trade != null)
		{
			record(trade);
		}
		changed = true;
	}

	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		if (event.getScriptId() != CollectionLog.DRAW_SCRIPT || event.getScriptEvent() == null
			|| client.getGameState() != GameState.LOGGED_IN || SyncLink.parse(config.syncLink()) == null)
		{
			return;
		}
		if (builder.collectionLog.slot(SnapshotBuilder.otherPlayersLog(client), event.getScriptEvent().getArguments()))
		{
			changed = true;
		}
	}

	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == CollectionLog.SETUP_SCRIPT && SnapshotBuilder.otherPlayersLog(client))
		{
			builder.collectionLog.reset();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		int id = event.getContainerId();
		if (SyncLink.parse(config.syncLink()) == null)
		{
			return;
		}
		if (SnapshotBuilder.tracked(id) && event.getItemContainer() != null)
		{
			builder.containerChanged(id, ItemReader.read(event.getItemContainer().getItems(), this::isPlaceholder),
				System.currentTimeMillis());
		}
		if (id == InventoryID.INV || id == InventoryID.WORN)
		{
			deaths.containerChanged();
		}
		if (id == InventoryID.INV && event.getItemContainer() != null)
		{
			inventoryChanged(event.getItemContainer());
		}
		changed = true;
	}

	private void inventoryChanged(ItemContainer inv)
	{
		for (int slot = 0; slot < 28; slot++)
		{
			Item item = inv.getItem(slot);
			drops.inventory(slot, item == null ? -1 : item.getId(), item == null ? 0 : item.getQuantity());
		}
		Map<Integer, Long> now = ItemReader.counts(ItemReader.read(inv.getItems(), this::isPlaceholder));
		Map<Integer, Long> before = invCounts;
		invCounts = now;
		if (before == null || !active())
		{
			return;
		}
		Map<Integer, Long> delta = ItemReader.delta(before, now);
		for (Map.Entry<Integer, Long> e : delta.entrySet())
		{
			pickups.gained(e.getKey(), e.getValue());
		}
		if (shopOpen)
		{
			Map<String, Object> store = StoreTracker.fromChange(delta);
			if (store != null)
			{
				record(store);
			}
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (!active())
		{
			return;
		}
		String option = event.getMenuOption();
		int tick = client.getTickCount();
		MenuAction action = event.getMenuAction();
		if ("Drop".equals(option) && event.getParam1() == InterfaceID.Inventory.ITEMS)
		{
			ItemContainer inv = client.getItemContainer(InventoryID.INV);
			Item item = inv == null ? null : inv.getItem(event.getParam0());
			if (item != null && item.getId() == event.getItemId() && item.getQuantity() > 0)
			{
				drops.clicked(event.getParam0(), item.getId(), item.getQuantity(), tick);
			}
			return;
		}
		if ("Take".equals(option) && groundItemOption(action)
			|| action == MenuAction.WIDGET_TARGET_ON_GROUND_ITEM && event.getMenuTarget() != null
			&& event.getMenuTarget().contains("Telekinetic Grab"))
		{
			pickups.clicked(event.getId(), tick);
			return;
		}
		String spell = AlchTracker.spell(option, event.getMenuTarget());
		if (spell != null)
		{
			int itemId = event.getItemId();
			if (itemId <= 0 && event.getWidget() != null)
			{
				itemId = event.getWidget().getItemId();
			}
			if (itemId > 0)
			{
				ItemComposition comp = itemManager.getItemComposition(itemManager.canonicalize(itemId));
				alchs.prepare(itemId, spell, AlchTracker.coins(spell, comp.getPrice(), comp.getHaPrice()), tick);
			}
		}
	}

	private static boolean groundItemOption(MenuAction a)
	{
		return a == MenuAction.GROUND_ITEM_FIRST_OPTION || a == MenuAction.GROUND_ITEM_SECOND_OPTION
			|| a == MenuAction.GROUND_ITEM_THIRD_OPTION || a == MenuAction.GROUND_ITEM_FOURTH_OPTION
			|| a == MenuAction.GROUND_ITEM_FIFTH_OPTION;
	}

	private boolean onOwnTile(Tile tile)
	{
		Player player = client.getLocalPlayer();
		return tile != null && player != null && tile.getLocalLocation().getWorldView() == WorldView.TOPLEVEL
			&& tile.getWorldLocation().equals(player.getWorldLocation());
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned event)
	{
		TileItem item = event.getItem();
		if (item != null && item.getOwnership() == TileItem.OWNERSHIP_SELF && onOwnTile(event.getTile()))
		{
			drops.ground(item.getId(), item.getQuantity(), client.getTickCount());
		}
	}

	@Subscribe
	public void onItemQuantityChanged(ItemQuantityChanged event)
	{
		TileItem item = event.getItem();
		int change = event.getNewQuantity() - event.getOldQuantity();
		if (item == null)
		{
			return;
		}
		if (change > 0 && item.getOwnership() == TileItem.OWNERSHIP_SELF && onOwnTile(event.getTile()))
		{
			drops.ground(item.getId(), change, client.getTickCount());
		}
		else if (change < 0)
		{
			pickups.removed(item.getId(), -change, client.getTickCount());
		}
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event)
	{
		if (event.getItem() != null)
		{
			pickups.removed(event.getItem().getId(), event.getItem().getQuantity(), client.getTickCount());
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.SHOPMAIN)
		{
			shopOpen = true;
		}
		else if (event.getGroupId() == InterfaceID.TRADECONFIRM && active())
		{
			ItemContainer offer = client.getItemContainer(InventoryID.TRADEOFFER);
			trades.confirmOpened(ItemReader.read(offer == null ? null : offer.getItems(), this::isPlaceholder), inventory());
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() == ChatMessageType.TRADE && TradeTracker.ACCEPTED.equals(event.getMessage()))
		{
			trades.accepted(client.getTickCount());
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged event)
	{
		if (event.getSkill() == Skill.MAGIC)
		{
			alchs.magicXp(event.getXp(), client.getTickCount());
		}
		if (sessionOpen)
		{
			for (int i = 0; i < SKILLS.length; i++)
			{
				if (SKILLS[i] == event.getSkill())
				{
					xpNow[i] = event.getXp();
					int level = client.getRealSkillLevel(SKILLS[i]);
					if (levels[i] > 0 && level > levels[i])
					{
						shoot("level", null);
					}
					levels[i] = Math.max(levels[i], level);
				}
			}
		}
		changed = true;
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		if (event.getVarbitId() == VarbitID.COLLECTION_POH_HOST_BOOK_OPEN && event.getValue() != 0)
		{
			// Another player's log is opening: slots drawn just before the flag flipped may be theirs.
			builder.collectionLog.reset();
		}
		changed = true;
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN && event.isUnload())
		{
			clientThread.invokeLater(() -> queue(true));
		}
		else if (event.getGroupId() == InterfaceID.SHOPMAIN)
		{
			shopOpen = false;
		}
		else if (event.getGroupId() == InterfaceID.TRADECONFIRM)
		{
			clientThread.invokeAtTickEnd(trades::closed);
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (GearboxConfig.GROUP.equals(event.getGroup()) && GearboxConfig.SYNC_LINK.equals(event.getKey()))
		{
			clientThread.invokeLater(() ->
			{
				uploader.clear();
				shots.clear();
				builder.reset();
				extras.reset();
				status.reset();
				if (loginTick >= 0)
				{
					loginSnapshotDue = true;
				}
			});
		}
	}

	@Subscribe
	public void onClientShutdown(ClientShutdown event)
	{
		CompletableFuture<Void> done = new CompletableFuture<>();
		clientThread.invoke(() ->
		{
			if (settled())
			{
				for (int i = 0; i < SKILLS.length; i++)
				{
					xpNow[i] = client.getSkillExperience(SKILLS[i]);
				}
				endSession("client_close");
				queue(false);
			}
			uploader.flush(true).whenComplete((v, e) -> done.complete(null));
		});
		event.waitFor(done);
	}

	private void onTimer()
	{
		// Sums wait through a hop or load (record() drops events while not active); logout sends them otherwise.
		if (active())
		{
			for (Map<String, Object> alch : alchs.drain())
			{
				record(alch);
			}
		}
		if (changed && !loginSnapshotDue && settled())
		{
			queue(false);
		}
		uploader.tick();
	}

	private void queue(boolean send)
	{
		SyncLink link = SyncLink.parse(config.syncLink());
		if (link == null || !settled() || !readable())
		{
			return;
		}
		changed = false;
		Map<String, Object> snapshot = builder.build(client, this::isPlaceholder, id -> itemManager.getItemPrice(id),
			System.currentTimeMillis());
		extras.addTo(snapshot, id -> itemManager.getItemPrice(id));
		status.built(snapshot.keySet());
		uploader.offer(link, snapshot, send);
	}

	private String statusFooter()
	{
		SyncLink link = SyncLink.parse(config.syncLink());
		long[] last = uploader.lastResults();
		return SyncStatus.footer(link != null, uploader.refused(link), last[0], last[1], System.currentTimeMillis());
	}

	private boolean active()
	{
		return SyncLink.parse(config.syncLink()) != null && settled() && readable();
	}

	private boolean settled()
	{
		return loginTick >= 0 && client.getTickCount() - loginTick >= LOGIN_SETTLE_TICKS
			&& client.getRealSkillLevel(Skill.HITPOINTS) > 0;
	}

	private boolean readable()
	{
		Player player = client.getLocalPlayer();
		return client.getGameState() == GameState.LOGGED_IN && player != null && player.getName() != null
			&& !onSkippedWorld();
	}

	private boolean onSkippedWorld()
	{
		for (WorldType type : client.getWorldType())
		{
			if (SKIPPED_WORLDS.contains(type))
			{
				return true;
			}
		}
		return false;
	}

	/** One screenshot for an event, if allowed; the chat and private messages are hidden for that frame. */
	private void shoot(String kind, String eventId)
	{
		SyncLink link = SyncLink.parse(config.syncLink());
		if (!config.screenshots() || link == null || Screenshots.target(link) == null || uploader.refused(link)
			|| shots.refused(link) || !active() || visible(InterfaceID.BANKPIN_KEYPAD)
			|| !shots.reserve(config.screenshotsPerHour()))
		{
			return;
		}
		String hash = Long.toString(client.getAccountHash());
		chatHidden = hide(InterfaceID.Chatbox.CHATAREA);
		pmsHidden = hide(InterfaceID.PmChat.CONTAINER);
		hiddenTick = client.getTickCount();
		int seq = ++shotSeq;
		drawManager.requestNextFrameListener(frame -> clientThread.invoke(() ->
		{
			if (seq != shotSeq || hiddenTick < 0)
			{
				// The wait ran out and the chat is back on screen: this frame is not sent.
				return;
			}
			if (visible(InterfaceID.BANKPIN_KEYPAD))
			{
				// The keypad opened between the request and this frame: never send it.
				restoreChat();
				shots.release();
				return;
			}
			restoreChat();
			executor.execute(() -> shots.upload(link, kind, hash, eventId, Screenshots.jpeg(frame)));
		}));
	}

	/** Shows the chat and private messages again after a shot, or when the frame never came. */
	private void restoreChat()
	{
		unhide(chatHidden, InterfaceID.Chatbox.CHATAREA);
		unhide(pmsHidden, InterfaceID.PmChat.CONTAINER);
		chatHidden = false;
		pmsHidden = false;
		hiddenTick = -1;
	}

	/** True while the interface is open and shown; the bank PIN keypad is never shot. */
	private boolean visible(int group)
	{
		Widget w = client.getWidget(group, 0);
		return w != null && !w.isHidden();
	}

	private boolean hide(int component)
	{
		Widget w = client.getWidget(component);
		if (w == null || w.isHidden())
		{
			return false;
		}
		w.setHidden(true);
		return true;
	}

	private void unhide(boolean was, int component)
	{
		Widget w = was ? client.getWidget(component) : null;
		if (w != null)
		{
			w.setHidden(false);
		}
	}

	private boolean isPlaceholder(int itemId)
	{
		return itemManager.getItemComposition(itemId).getPlaceholderTemplateId() != -1;
	}
}
