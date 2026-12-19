package com.gearbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import java.util.regex.Pattern;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PluginMessage;

/**
 * Snapshot blocks added in round 3: prayer unlocks and spellbook, slayer, boss kill counts and personal bests, the
 * house costume room, Group Ironman storage, storages from a storage-tracking plugin and, when the player turns it
 * on, saved gear setups. Registered on the event bus by the plugin; everything runs on the client thread unless noted.
 */
class AccountExtras
{
	/** Saved settings this class reads: the client's per-profile config, and saved gear setups. */
	interface Settings
	{
		/** The logged-in RuneScape profile's key, or null. */
		String profile();

		List<String> profileKeys(String group);

		String profileValue(String group, String key);

		/** Stored gear setups, key to JSON. */
		Map<String, String> setups();

		boolean sendSetups();
	}

	static final int MAX_HOUSE_STACKS = 1000;
	static final int MAX_GROUP_STACKS = 500;
	/** The loading box the group storage shows while it loads and saves. */
	static final int LOADER_GROUP = InterfaceID.LOADING_ICON_MODAL;
	static final int MAX_PENDING_KC = 50;
	/** One message writes one count; two in a tick can be two kills at once. More is a bulk rewrite. */
	static final int MAX_KC_PER_TICK = 2;
	/**
	 * A game message that reports a count: "kill count is: 12", "completion count", "Total completions: 3",
	 * "Rifts you have closed: 123", "12 times", "5 rumours", "5 offerings", "one offering", "opened ... once".
	 */
	private static final Pattern COUNT_MESSAGE = Pattern.compile("(?i)(count|completions?|closed)\\b.*\\d"
		+ "|\\d[\\d,]*\\s+(times?|rumours?|offerings?)\\b|\\bone\\s+offering\\b|\\bopened\\b.*\\bonce\\b");

	private final Client client;
	private final Settings settings;
	private final EventBus eventBus;
	private final BooleanSupplier linked;
	private final Runnable changed;
	private final Consumer<Map<String, Object>> record;
	private final IntPredicate placeholder;
	private final SavedSetupsReader setups;
	final StorageBridge storages = new StorageBridge();

	private int[][] house;
	private long houseAtMs;
	private int[][] groupPending;
	private int[][] group;
	private long groupAtMs;
	private int chatTick = -10;
	/** The game mode the house and group storage were read in; another mode drops them, as the snapshot does. */
	private String mode;
	/** Kill count writes waiting for the end of their tick: {key, old, new, tick}. */
	private final List<Object[]> pendingKc = new ArrayList<>();

	AccountExtras(Client client, Settings settings, EventBus eventBus, SavedSetupsReader setups,
		BooleanSupplier linked, Runnable changed, Consumer<Map<String, Object>> record, IntPredicate placeholder)
	{
		this.client = client;
		this.settings = settings;
		this.eventBus = eventBus;
		this.setups = setups;
		this.linked = linked;
		this.changed = changed;
		this.record = record;
		this.placeholder = placeholder;
	}

	void reset()
	{
		house = null;
		houseAtMs = 0;
		groupPending = null;
		group = null;
		groupAtMs = 0;
		chatTick = -10;
		mode = null;
		pendingKc.clear();
		storages.reset();
		setups.clear();
	}

	boolean houseSeen()
	{
		return house != null;
	}

	boolean groupSeen()
	{
		return group != null;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			reset();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getItemContainer() == null || !linked.getAsBoolean())
		{
			return;
		}
		int id = event.getContainerId();
		if (id == InventoryID.POH_COSTUMES || id == InventoryID.INV_GROUP_TEMP)
		{
			modeSeen(RuneScapeProfileType.getCurrent(client).name());
		}
		if (id == InventoryID.POH_COSTUMES)
		{
			int[][] items = bounded(ItemReader.read(event.getItemContainer().getItems(), placeholder), MAX_HOUSE_STACKS);
			if (!Arrays.deepEquals(items, house))
			{
				house = items;
				houseAtMs = System.currentTimeMillis();
				changed.run();
			}
		}
		else if (id == InventoryID.INV_GROUP_TEMP)
		{
			groupPending = bounded(ItemReader.read(event.getItemContainer().getItems(), placeholder), MAX_GROUP_STACKS);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		settleKillCounts();
		if (groupPending != null && groupStorageReadable(loaderText(), visible(InterfaceID.SHARED_BANK)))
		{
			if (!Arrays.deepEquals(groupPending, group))
			{
				group = groupPending;
				groupAtMs = System.currentTimeMillis();
				changed.run();
			}
			groupPending = null;
		}
		if (linked.getAsBoolean() && client.getGameState() == GameState.LOGGED_IN
			&& storages.due(client.getTickCount(), settings.profile()))
		{
			eventBus.post(new PluginMessage(StorageBridge.NAMESPACE, StorageBridge.REQUEST, StorageBridge.requestData()));
		}
	}

	/**
	 * The group storage is read only once it has loaded: while its loading box says "Loading" the container may be
	 * half filled. While it says "Saving" it holds what is being saved.
	 */
	static boolean groupStorageReadable(String loader, boolean storageOpen)
	{
		String text = loader == null ? "" : loader.toLowerCase();
		if (text.contains("saving"))
		{
			return true;
		}
		return storageOpen && !text.contains("loading");
	}

	@Subscribe
	public void onPluginMessage(PluginMessage message)
	{
		if (storages.response(message.getNamespace(), message.getName(), message.getData(), settings.profile(),
			System.currentTimeMillis()))
		{
			changed.run();
		}
	}

	/** A game mode change (a hop to a world of another mode) drops what was read in the old mode. */
	void modeSeen(String now)
	{
		if (mode != null && !mode.equals(now))
		{
			house = null;
			houseAtMs = 0;
			groupPending = null;
			group = null;
			groupAtMs = 0;
		}
		mode = now;
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if ((event.getType() == ChatMessageType.GAMEMESSAGE || event.getType() == ChatMessageType.SPAM)
			&& countMessage(event.getMessage()))
		{
			chatTick = client.getTickCount();
		}
	}

	static boolean countMessage(String message)
	{
		return message != null && COUNT_MESSAGE.matcher(message.replaceAll("<[^>]*>", "")).find();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		String group = event.getGroup();
		if (BossRecords.KC_GROUP.equals(group) || BossRecords.PB_GROUP.equals(group))
		{
			if (!client.isClientThread() || event.getProfile() == null || !event.getProfile().equals(settings.profile()))
			{
				return;
			}
			if (BossRecords.KC_GROUP.equals(group) && pendingKc.size() < MAX_PENDING_KC)
			{
				// The count is written while the chat message is still being handed out, which can be before this
				// class sees that message: decide at the next game tick.
				pendingKc.add(new Object[]{event.getKey(), event.getOldValue(), event.getNewValue(), client.getTickCount()});
			}
			changed.run();
		}
		else if (SavedSetupsReader.GROUP.equals(group) && event.getKey() != null
			&& event.getKey().startsWith(SavedSetupsReader.PREFIX)
			|| GearboxConfig.GROUP.equals(group) && GearboxConfig.SEND_SETUPS.equals(event.getKey()))
		{
			// Saved from the settings panel, off the client thread: the plugin's flag is safe to set from there.
			changed.run();
		}
	}

	/**
	 * Kill count writes of earlier ticks: a "kc" event for each that came with a count message in its own tick.
	 * A tick with more writes than one kill message makes (opening the boss log) gives none.
	 */
	void settleKillCounts()
	{
		Map<Integer, Integer> perTick = new HashMap<>();
		for (Object[] p : pendingKc)
		{
			perTick.merge((Integer) p[3], 1, Integer::sum);
		}
		for (Object[] p : pendingKc)
		{
			int tick = (Integer) p[3];
			boolean afterChat = chatTick == tick && perTick.get(tick) <= MAX_KC_PER_TICK;
			Map<String, Object> ev = BossRecords.kcEvent((String) p[0], (String) p[1], (String) p[2], afterChat);
			if (ev != null)
			{
				record.accept(ev);
			}
		}
		pendingKc.clear();
	}

	/** Adds the round 3 blocks to a snapshot that is being built. Client thread. */
	void addTo(Map<String, Object> snap, IntToLongFunction price)
	{
		Object account = snap.get("account");
		Object built = account instanceof Map ? ((Map<?, ?>) account).get("profile_type") : null;
		modeSeen(built instanceof String ? (String) built : RuneScapeProfileType.getCurrent(client).name());
		snap.put("unlocks", AccountUnlocks.read(client));
		snap.put("slayer", SlayerInfo.read(client));
		Map<String, Object> records = BossRecords.block(settings.profileKeys(BossRecords.KC_GROUP),
			k -> settings.profileValue(BossRecords.KC_GROUP, k), settings.profileKeys(BossRecords.PB_GROUP),
			k -> settings.profileValue(BossRecords.PB_GROUP, k));
		if (records != null)
		{
			snap.put("boss_records", records);
		}
		if (house != null)
		{
			snap.put("poh_costume_room", SnapshotBuilder.storeBlock(house, price, houseAtMs, false));
		}
		Map<String, Object> gim = groupIronman(client.getVarbitValue(VarbitID.GIM_GROUPSIZE),
			client.getVarbitValue(VarbitID.IRONMAN), client.getVarbitValue(VarbitID.HC_MAIN));
		if (gim != null)
		{
			snap.put("group_ironman", gim);
		}
		if (group != null)
		{
			snap.put("group_storage", SnapshotBuilder.storeBlock(group, price, groupAtMs, false));
		}
		if (storages.block() != null)
		{
			snap.put("tracked_storages", storages.block());
		}
		if (settings.sendSetups())
		{
			Map<String, Object> s = setups.block(settings.setups());
			if (s != null)
			{
				snap.put("saved_setups", s);
			}
		}
	}

	/** Null for an account outside Group Ironman. */
	static Map<String, Object> groupIronman(int groupSize, int accountTypeRaw, int hcMainRaw)
	{
		String type = SnapshotBuilder.accountTypeName(accountTypeRaw);
		if (groupSize <= 0 && !type.contains("GROUP_IRONMAN"))
		{
			return null;
		}
		Map<String, Object> gim = new LinkedHashMap<>();
		gim.put("group_size", groupSize);
		gim.put("hardcore", "HARDCORE_GROUP_IRONMAN".equals(type));
		gim.put("hc_main_raw", hcMainRaw);
		return gim;
	}

	static int[][] bounded(int[][] items, int max)
	{
		return items.length <= max ? items : Arrays.copyOf(items, max);
	}

	private String loaderText()
	{
		Widget w = client.getWidget(LOADER_GROUP, 1);
		return w == null || w.isHidden() ? null : w.getText();
	}

	private boolean visible(int group)
	{
		Widget w = client.getWidget(group, 0);
		return w != null && !w.isHidden();
	}
}
