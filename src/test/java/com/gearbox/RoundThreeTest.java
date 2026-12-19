package com.gearbox;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.ChatMessageType;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.events.ConfigChanged;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RoundThreeTest
{
	private final Map<Integer, Integer> varbits = new HashMap<>();
	private final Map<Integer, Integer> varps = new HashMap<>();
	private final Map<String, Object> answers = new HashMap<>();
	private final HashSet<Integer> openGroups = new HashSet<>();
	private String loaderText;
	private int tick;
	private java.util.EnumSet<net.runelite.api.WorldType> worldType = java.util.EnumSet.noneOf(net.runelite.api.WorldType.class);
	private Client client;

	@Before
	public void setUp()
	{
		answers.put("getVarbitValue", (Function<Object[], Object>) a -> varbits.getOrDefault((Integer) a[0], 0));
		answers.put("getVarpValue", (Function<Object[], Object>) a -> varps.getOrDefault((Integer) a[0], 0));
		answers.put("getTickCount", (Function<Object[], Object>) a -> tick);
		answers.put("isClientThread", true);
		answers.put("getGameState", GameState.LOGGED_IN);
		answers.put("getWorldType", (Function<Object[], Object>) a -> worldType);
		answers.put("getWidget", (Function<Object[], Object>) a ->
		{
			if (a.length != 2)
			{
				return null;
			}
			int group = (Integer) a[0];
			if (group == AccountExtras.LOADER_GROUP && (Integer) a[1] == 1)
			{
				return loaderText == null ? null : widget(loaderText);
			}
			return openGroups.contains(group) ? widget("") : null;
		});
		client = fake(Client.class, answers);
	}

	@SuppressWarnings("unchecked")
	static <T> T fake(Class<T> type, Map<String, Object> answers)
	{
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			if (answers.containsKey(method.getName()))
			{
				Object a = answers.get(method.getName());
				return a instanceof Function ? ((Function<Object[], Object>) a).apply(args) : a;
			}
			Class<?> r = method.getReturnType();
			if (r == boolean.class)
			{
				return false;
			}
			if (r == int.class)
			{
				return 0;
			}
			if (r == long.class)
			{
				return 0L;
			}
			return null;
		});
	}

	private static Widget widget(String text)
	{
		Map<String, Object> a = new HashMap<>();
		a.put("getText", text);
		a.put("isHidden", false);
		return fake(Widget.class, a);
	}

	static AccountExtras.Settings noSettings()
	{
		return settings(null, new HashMap<>(), new HashMap<>(), false);
	}

	static AccountExtras.Settings settings(String profile, Map<String, Map<String, String>> byGroup,
		Map<String, String> setups, boolean sendSetups)
	{
		return new AccountExtras.Settings()
		{
			public String profile()
			{
				return profile;
			}

			public List<String> profileKeys(String group)
			{
				return new ArrayList<>(byGroup.getOrDefault(group, Collections.emptyMap()).keySet());
			}

			public String profileValue(String group, String key)
			{
				return byGroup.getOrDefault(group, Collections.emptyMap()).get(key);
			}

			public Map<String, String> setups()
			{
				return setups;
			}

			public boolean sendSetups()
			{
				return sendSetups;
			}
		};
	}

	private static ItemContainer container(int[][] items)
	{
		Item[] arr = new Item[items.length];
		for (int i = 0; i < items.length; i++)
		{
			arr[i] = new Item(items[i][0], items[i][1]);
		}
		Map<String, Object> a = new HashMap<>();
		a.put("getItems", arr);
		return fake(ItemContainer.class, a);
	}

	// ---- 1. Unlocks ----

	@Test
	public void readsPrayerUnlocksKnightWavesAndSpellbook()
	{
		varbits.put(VarbitID.PRAYER_RIGOUR_UNLOCKED, 1);
		varbits.put(VarbitID.PRAYER_MYSTIC_VIGOUR_UNLOCKED, 1);
		varbits.put(VarbitID.KR_KNIGHTWAVES_STATE, 7);
		varbits.put(VarbitID.SPELLBOOK, 1);
		Map<String, Object> u = AccountUnlocks.read(client);
		Map<?, ?> prayers = (Map<?, ?>) u.get("prayers");
		assertEquals(true, prayers.get("rigour"));
		assertEquals(false, prayers.get("augury"));
		assertEquals(false, prayers.get("deadeye"));
		assertEquals(true, prayers.get("mystic_vigour"));
		assertEquals(false, prayers.get("chivalry_piety"));
		assertEquals("ancient", u.get("spellbook"));
		assertEquals(1, u.get("spellbook_raw"));

		varbits.put(VarbitID.KR_KNIGHTWAVES_STATE, 8);
		varbits.put(VarbitID.SPELLBOOK, 3);
		u = AccountUnlocks.read(client);
		assertEquals(true, ((Map<?, ?>) u.get("prayers")).get("chivalry_piety"));
		assertEquals("arceuus", u.get("spellbook"));
		assertEquals("unknown", AccountUnlocks.spellbook(9));
	}

	// ---- 2. Slayer ----

	@Test
	public void readsSlayerTaskNamesFromTheGameTable()
	{
		varps.put(VarPlayerID.SLAYER_COUNT, 113);
		varps.put(VarPlayerID.SLAYER_TARGET, 42);
		varps.put(VarPlayerID.SLAYER_COUNT_ORIGINAL, 180);
		varps.put(VarPlayerID.SLAYER_AREA, 7);
		varbits.put(VarbitID.SLAYER_POINTS, 1234);
		varbits.put(VarbitID.SLAYER_MASTER, 3);
		varbits.put(VarbitID.SLAYER_TASKS_COMPLETED, 55);
		varbits.put(VarbitID.SLAYER_WILDERNESS_TASKS_COMPLETED, 9);
		varbits.put(VarbitID.SLAYER_HELM_UNLOCKED, 1);
		answers.put("getDBRowsByValue", (Function<Object[], Object>) a ->
		{
			int table = (Integer) a[0];
			if (table == DBTableID.SlayerTask.ID && a[3].equals(42))
			{
				return Collections.singletonList(500);
			}
			if (table == DBTableID.SlayerArea.ID && a[3].equals(7))
			{
				return Collections.singletonList(600);
			}
			return Collections.emptyList();
		});
		answers.put("getDBTableField", (Function<Object[], Object>) a ->
			(Integer) a[0] == 500 ? new Object[]{"Abyssal demons"} : new Object[]{"the Catacombs of Kourend"});

		Map<String, Object> s = SlayerInfo.read(client);
		Map<?, ?> task = (Map<?, ?>) s.get("task");
		assertEquals("Abyssal demons", task.get("name"));
		assertEquals(42, task.get("task_id"));
		assertEquals(113, task.get("amount_left"));
		assertEquals(180, task.get("amount_start"));
		assertEquals("the Catacombs of Kourend", task.get("area"));
		assertEquals(1234, s.get("points"));
		assertEquals(55, s.get("streak"));
		assertEquals(true, ((Map<?, ?>) s.get("unlocks")).get("slayer_helm"));
		assertEquals(false, ((Map<?, ?>) s.get("unlocks")).get("slayer_ring"));

		varbits.put(VarbitID.SLAYER_MASTER, SlayerInfo.KRYSTILIA);
		assertEquals(9, SlayerInfo.read(client).get("streak"));
	}

	@Test
	public void startingAmountTakesTheTaskLengthModifier()
	{
		varps.put(VarPlayerID.SLAYER_COUNT_ORIGINAL, 100);
		assertEquals(100, SlayerInfo.amountStart(client));
		varbits.put(VarbitID.SLAYER_MODIFIER_ID, SlayerInfo.TASK_LENGTH_MODIFIER);
		varbits.put(VarbitID.SLAYER_MODIFIER_VALUE, 15);
		assertEquals(115, SlayerInfo.amountStart(client));
		varbits.put(VarbitID.SLAYER_MODIFIER_NEGATIVE, 1);
		assertEquals(85, SlayerInfo.amountStart(client));
		varbits.put(VarbitID.SLAYER_MODIFIER_ID, 1);
		assertEquals(100, SlayerInfo.amountStart(client));
	}

	@Test
	public void bossTaskUsesTheBossTableAndNoTaskIsNull()
	{
		varps.put(VarPlayerID.SLAYER_COUNT, 5);
		varps.put(VarPlayerID.SLAYER_TARGET, SlayerInfo.BOSS_TASK);
		varbits.put(VarbitID.SLAYER_TARGET_BOSSID, 12);
		answers.put("getDBRowsByValue", (Function<Object[], Object>) a ->
			(Integer) a[0] == DBTableID.SlayerTaskSublist.ID && a[3].equals(12) ? Collections.singletonList(70) : Collections.emptyList());
		answers.put("getDBTableField", (Function<Object[], Object>) a ->
			(Integer) a[0] == 70 ? new Object[]{900} : (Integer) a[0] == 900 ? new Object[]{"Zulrah"} : null);
		Map<?, ?> task = (Map<?, ?>) SlayerInfo.read(client).get("task");
		assertEquals("Zulrah", task.get("name"));
		assertEquals(12, task.get("boss_id"));

		answers.put("getDBRowsByValue", (Function<Object[], Object>) a -> { throw new IllegalStateException("cache"); });
		assertNull(((Map<?, ?>) SlayerInfo.read(client).get("task")).get("name"));

		varps.put(VarPlayerID.SLAYER_COUNT, 0);
		Map<String, Object> s = SlayerInfo.read(client);
		assertTrue(s.containsKey("task"));
		assertNull(s.get("task"));
	}

	// ---- 3. Kill counts and personal bests ----

	@Test
	public void bossRecordsJoinCountsAndBestsAndDropBadEntries()
	{
		Map<String, String> kc = new LinkedHashMap<>();
		kc.put("zulrah", "120");
		kc.put("theatre of blood hard mode", "4");
		kc.put("bad<name>", "3");
		kc.put("vorkath", "nope");
		kc.put("obor", "0");
		Map<String, String> pb = new LinkedHashMap<>();
		pb.put("zulrah", "52.2000001");
		pb.put("hallowed sepulchre floor 5", "95.4");
		pb.put("vorkath", "-1");
		Map<String, Object> block = BossRecords.block(new ArrayList<>(kc.keySet()), kc::get, new ArrayList<>(pb.keySet()), pb::get);
		assertEquals(3, block.size());
		assertEquals(120, ((Map<?, ?>) block.get("zulrah")).get("kc"));
		assertEquals(52.2, ((Map<?, ?>) block.get("zulrah")).get("pb"));
		assertEquals(4, ((Map<?, ?>) block.get("theatre of blood hard mode")).get("kc"));
		assertEquals(95.4, ((Map<?, ?>) block.get("hallowed sepulchre floor 5")).get("pb"));
		assertNull(BossRecords.block(Collections.emptyList(), k -> null, Collections.emptyList(), k -> null));
	}

	@Test
	public void bossRecordsAreBounded()
	{
		List<String> keys = new ArrayList<>();
		for (int i = 0; i < 1000; i++)
		{
			keys.add("boss " + i);
		}
		Map<String, Object> block = BossRecords.block(keys, k -> "5", keys, k -> "60");
		assertEquals(BossRecords.MAX_ENTRIES, block.size());
	}

	@Test
	public void killCountEventOnlyForASmallRiseAfterAChatMessage()
	{
		Map<String, Object> ev = BossRecords.kcEvent("zulrah", "120", "121", true);
		assertEquals("kc", ev.get("type"));
		assertEquals("zulrah", ev.get("name"));
		assertEquals(121, ev.get("kc"));
		assertNull(BossRecords.kcEvent("zulrah", "120", "121", false));
		assertNull(BossRecords.kcEvent("zulrah", "120", "200", true));
		assertNull(BossRecords.kcEvent("zulrah", "121", "120", true));
		assertNull(BossRecords.kcEvent("zulrah", "121", null, true));
		assertEquals(1, BossRecords.kcEvent("vorkath", null, "1", true).get("kc"));
	}

	@Test
	public void storedCountChangeRecordsAKcEventForTheOwnProfileOnly()
	{
		List<Map<String, Object>> recorded = new ArrayList<>();
		int[] changes = {0};
		net.runelite.client.eventbus.EventBus bus = new net.runelite.client.eventbus.EventBus();
		List<net.runelite.client.events.PluginMessage> asked = new ArrayList<>();
		bus.register(new Object()
		{
			@net.runelite.client.eventbus.Subscribe
			public void onPluginMessage(net.runelite.client.events.PluginMessage m)
			{
				asked.add(m);
			}
		});
		AccountExtras extras = new AccountExtras(client, settings("me", new HashMap<>(), new HashMap<>(), false), bus,
			new SavedSetupsReader(new Gson()), () -> true, () -> changes[0]++, recorded::add, id -> false);
		tick = 100;
		// The count is written before this class sees the chat message.
		extras.onConfigChanged(kcChange("me", "zulrah", "10", "11"));
		extras.onConfigChanged(kcChange("someone-else", "zulrah", "11", "12"));
		extras.onChatMessage(chat("Your Zulrah kill count is: <col=ff0000>11</col>."));
		assertEquals(0, recorded.size());
		tick = 101;
		extras.onGameTick(new GameTick());
		assertEquals(1, recorded.size());
		assertEquals(11, recorded.get(0).get("kc"));
		// Opening the boss log rewrites counts with no chat message: no event.
		tick = 110;
		extras.onConfigChanged(kcChange("me", "vorkath", "11", "12"));
		tick = 111;
		extras.onGameTick(new GameTick());
		assertEquals(1, recorded.size());
		assertEquals(2, changes[0]);
		// The storage request went out once, on the first tick, and not again 10 ticks later.
		assertEquals(1, asked.size());
		assertEquals(StorageBridge.NAMESPACE, asked.get(0).getNamespace());
		assertEquals(StorageBridge.REQUEST, asked.get(0).getName());
		assertEquals(StorageBridge.SOURCE, asked.get(0).getData().get("source"));
	}

	private static ChatMessage chat(String text)
	{
		ChatMessage chat = new ChatMessage();
		chat.setType(ChatMessageType.GAMEMESSAGE);
		chat.setMessage(text);
		return chat;
	}

	private AccountExtras kcExtras(List<Map<String, Object>> recorded)
	{
		return new AccountExtras(client, settings("me", new HashMap<>(), new HashMap<>(), false), null,
			new SavedSetupsReader(new Gson()), () -> false, () -> { }, recorded::add, id -> false);
	}

	@Test
	public void bulkRewritesStreaksAndOtherMessagesGiveNoKcEvent()
	{
		List<Map<String, Object>> recorded = new ArrayList<>();
		AccountExtras extras = kcExtras(recorded);
		// A boss log opening in the same tick as a count message: three or more writes in one tick give none.
		tick = 200;
		extras.onChatMessage(chat("Your Vorkath kill count is: 105."));
		extras.onConfigChanged(kcChange("me", "vorkath", "100", "105"));
		extras.onConfigChanged(kcChange("me", "zulrah", null, "523"));
		extras.onConfigChanged(kcChange("me", "obor", "3", "4"));
		extras.onGameTick(new GameTick());
		assertEquals(0, recorded.size());
		// The floor message writes the floor; the coffin message, a tick later, writes the total. A streak never counts.
		tick = 210;
		extras.onChatMessage(chat("You have completed Floor 5 of the Hallowed Sepulchre! Total completions: <col=ff0000>12</col>."));
		extras.onConfigChanged(kcChange("me", "hallowed sepulchre floor 5", "11", "12"));
		extras.onGameTick(new GameTick());
		tick = 211;
		extras.onChatMessage(chat("You have opened the Grand Hallowed Coffin <col=ff0000>41</col> times!"));
		extras.onConfigChanged(kcChange("me", "hallowed sepulchre", "40", "41"));
		extras.onGameTick(new GameTick());
		assertEquals(2, recorded.size());
		assertEquals("hallowed sepulchre floor 5", recorded.get(0).get("name"));
		assertEquals("hallowed sepulchre", recorded.get(1).get("name"));
		tick = 220;
		extras.onChatMessage(chat("Your Duel Arena win count is: 7."));
		extras.onConfigChanged(kcChange("me", "duel arena win streak", "2", "3"));
		extras.onGameTick(new GameTick());
		assertEquals(2, recorded.size());
		// Any other game message, or a count message a tick earlier, is not a kill message for this write.
		tick = 230;
		extras.onChatMessage(chat("You feel refreshed."));
		extras.onConfigChanged(kcChange("me", "zulrah", "523", "524"));
		extras.onGameTick(new GameTick());
		tick = 240;
		extras.onChatMessage(chat("Your Zulrah kill count is: 524."));
		tick = 241;
		extras.onConfigChanged(kcChange("me", "zulrah", "524", "525"));
		extras.onGameTick(new GameTick());
		assertEquals(2, recorded.size());
		assertTrue(AccountExtras.countMessage("Your completed Tombs of Amascut count is: <col=ff0000>3</col>."));
		// The other count messages the client stores counts from.
		assertTrue(AccountExtras.countMessage("Amount of Rifts you have closed: <col=ff0000>123</col>."));
		assertTrue(AccountExtras.countMessage("You have completed @lre@5</col> rumours for the Hunter Guild."));
		assertTrue(AccountExtras.countMessage("You have completed @lre@1</col> rumour for the Hunter Guild."));
		assertTrue(AccountExtras.countMessage("You have made <col=ff0000>5</col> offerings."));
		assertTrue(AccountExtras.countMessage("You have made <col=ff0000>one</col> offering."));
		assertTrue(AccountExtras.countMessage("You have opened the crystal chest 1,204 times."));
		assertTrue(AccountExtras.countMessage("You have opened Larran's big chest once."));
		assertTrue(AccountExtras.countMessage("You have opened the Brimstone chest 12 times."));
		assertTrue(AccountExtras.countMessage("You have opened the Grand Hallowed Coffin <col=ff0000>1</col> time!"));
		assertFalse(AccountExtras.countMessage("You have opened the gate."));
		assertFalse(AccountExtras.countMessage("Welcome to Old School RuneScape."));
	}

	private static ConfigChanged kcChange(String profile, String key, String oldV, String newV)
	{
		ConfigChanged e = new ConfigChanged();
		e.setGroup(BossRecords.KC_GROUP);
		e.setProfile(profile);
		e.setKey(key);
		e.setOldValue(oldV);
		e.setNewValue(newV);
		return e;
	}

	// ---- 4. House costume room, group storage, storage-tracking plugin ----

	@Test
	public void houseAndGroupStorageReachTheSnapshot()
	{
		int[] changes = {0};
		AccountExtras extras = new AccountExtras(client, noSettings(), null, new SavedSetupsReader(new Gson()),
			() -> true, () -> changes[0]++, ev -> { }, id -> false);
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.POH_COSTUMES, container(new int[][]{{10551, 1}, {9813, 1}})));
		assertTrue(extras.houseSeen());
		assertEquals(1, changes[0]);
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.POH_COSTUMES, container(new int[][]{{10551, 1}, {9813, 1}})));
		assertEquals(1, changes[0]);

		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.INV_GROUP_TEMP, container(new int[][]{{4151, 1}})));
		loaderText = "Loading...";
		openGroups.add(InterfaceID.SHARED_BANK);
		extras.onGameTick(new GameTick());
		assertFalse(extras.groupSeen());
		loaderText = null;
		extras.onGameTick(new GameTick());
		assertTrue(extras.groupSeen());

		varbits.put(VarbitID.GIM_GROUPSIZE, 3);
		varbits.put(VarbitID.IRONMAN, 5);
		Map<String, Object> snap = new LinkedHashMap<>();
		extras.addTo(snap, id -> 100L);
		assertEquals(2, ((List<?>) ((Map<?, ?>) snap.get("poh_costume_room")).get("items")).size());
		assertEquals(100L, ((Map<?, ?>) snap.get("group_storage")).get("value_gp"));
		assertEquals(3, ((Map<?, ?>) snap.get("group_ironman")).get("group_size"));
		assertEquals(true, ((Map<?, ?>) snap.get("group_ironman")).get("hardcore"));
		assertNotNull(snap.get("unlocks"));
		assertNotNull(snap.get("slayer"));
		assertFalse(snap.containsKey("boss_records"));
		assertFalse(snap.containsKey("tracked_storages"));
		assertFalse(snap.containsKey("saved_setups"));
	}

	@Test
	public void houseAndGroupStorageAreDroppedOnAGameModeChange()
	{
		AccountExtras extras = new AccountExtras(client, noSettings(), null, new SavedSetupsReader(new Gson()),
			() -> true, () -> { }, ev -> { }, id -> false);
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.POH_COSTUMES, container(new int[][]{{10551, 1}})));
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.INV_GROUP_TEMP, container(new int[][]{{4151, 1}})));
		openGroups.add(InterfaceID.SHARED_BANK);
		extras.onGameTick(new GameTick());
		Map<String, Object> snap = new LinkedHashMap<>();
		extras.addTo(snap, id -> 0L);
		assertTrue(snap.containsKey("poh_costume_room"));
		assertTrue(snap.containsKey("group_storage"));
		// A hop to a seasonal world, no login screen in between.
		worldType = java.util.EnumSet.of(net.runelite.api.WorldType.SEASONAL);
		snap = new LinkedHashMap<>();
		extras.addTo(snap, id -> 0L);
		assertFalse(snap.containsKey("poh_costume_room"));
		assertFalse(snap.containsKey("group_storage"));
		assertFalse(extras.houseSeen());
		// The snapshot's own profile_type decides when it is there.
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.POH_COSTUMES, container(new int[][]{{10551, 1}})));
		snap = new LinkedHashMap<>();
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("profile_type", "STANDARD");
		snap.put("account", account);
		extras.addTo(snap, id -> 0L);
		assertFalse(snap.containsKey("poh_costume_room"));
	}

	@Test
	public void nothingIsReadWithoutALink()
	{
		AccountExtras extras = new AccountExtras(client, noSettings(), null, new SavedSetupsReader(new Gson()),
			() -> false, () -> { }, ev -> { }, id -> false);
		extras.onItemContainerChanged(new ItemContainerChanged(InventoryID.POH_COSTUMES, container(new int[][]{{10551, 1}})));
		assertFalse(extras.houseSeen());
	}

	@Test
	public void groupStorageReadsOnlyWhenLoaded()
	{
		assertFalse(AccountExtras.groupStorageReadable("Loading...", true));
		assertFalse(AccountExtras.groupStorageReadable(null, false));
		assertTrue(AccountExtras.groupStorageReadable(null, true));
		assertTrue(AccountExtras.groupStorageReadable("Saving...", false));
		assertNull(AccountExtras.groupIronman(0, 0, 0));
		Map<String, Object> gim = AccountExtras.groupIronman(0, 4, 1);
		assertEquals(false, gim.get("hardcore"));
		assertEquals(1, gim.get("hc_main_raw"));
	}

	private static Map<String, Object> storage(String category, String name, long updated, Object... idQty)
	{
		Map<String, Object> s = new HashMap<>();
		s.put("category", category);
		s.put("name", name);
		s.put("lastUpdated", updated);
		List<Map<String, Object>> items = new ArrayList<>();
		for (int i = 0; i < idQty.length; i += 2)
		{
			Map<String, Object> it = new HashMap<>();
			it.put("id", idQty[i]);
			it.put("quantity", idQty[i + 1]);
			items.add(it);
		}
		s.put("items", items);
		return s;
	}

	private static Map<String, Object> reply(String target, Object storages)
	{
		Map<String, Object> d = new HashMap<>();
		d.put("source", StorageBridge.PROVIDER);
		d.put("target", target);
		d.put("version", 1);
		d.put("storages", storages);
		return d;
	}

	@SuppressWarnings("unchecked")
	@Test
	public void storageReplyKeepsOnlyTheAskedStorages()
	{
		StorageBridge b = new StorageBridge();
		assertTrue(b.due(10, "me"));
		assertFalse(b.due(50, "me"));
		List<Object> storages = Arrays.asList(
			storage("stash", "Beginner STASH (Draynor Village)", 1_700_000_000_000L, 1005, 1L),
			storage("carryable", "Inventory", -1L, 4151, 1L),
			storage("carryable", "Herb Sack", -1L, 199, 30L),
			storage("world", "Tool Leprechaun", -1L, 5341, 1L),
			storage("world", "Bank", -1L, 995, 1000L),
			storage("world", "Potion Storage", -1L, 2434, 40L),
			storage("death", "Deathbank", -1L, 11832, 1L),
			storage("poh", "Armour Case", -1L, 10551, 1L),
			storage("coins", "Servant's Moneybag", -1L, 995, 500L));
		assertFalse(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply("Other plugin", storages), "me", 0));
		assertFalse(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply(StorageBridge.SOURCE, storages), "other", 0));
		assertTrue(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply(StorageBridge.SOURCE, storages), "me", 5_000));
		List<?> kept = (List<?>) b.block().get("storages");
		List<String> names = new ArrayList<>();
		for (Object o : kept)
		{
			names.add((String) ((Map<?, ?>) o).get("name"));
		}
		assertEquals(Arrays.asList("Beginner STASH (Draynor Village)", "Herb Sack", "Tool Leprechaun", "Potion Storage",
			"Deathbank"), names);
		assertEquals(1_700_000_000L, ((Map<?, ?>) kept.get(0)).get("updated_at"));
		assertEquals(5L, b.block().get("observed_at"));
		// The same reply a minute later changes nothing, so the snapshot is not resent.
		assertFalse(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply(StorageBridge.SOURCE, storages), "me", 65_000));
		assertEquals(5L, b.block().get("observed_at"));
		// Same items with a moved update time (the other plugin moves it on its own): still no change.
		List<Object> bumped = new ArrayList<>();
		for (Object o : storages)
		{
			Map<String, Object> copy = new HashMap<>((Map<String, Object>) o);
			copy.put("lastUpdated", 1_800_000_000_000L);
			bumped.add(copy);
		}
		assertFalse(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply(StorageBridge.SOURCE, bumped), "me", 125_000));
		assertEquals(5L, b.block().get("observed_at"));
		// A malformed reply is ignored.
		assertFalse(b.response(StorageBridge.NAMESPACE, StorageBridge.RESPONSE, reply(StorageBridge.SOURCE, "x"), "me", 0));
		assertNotNull(b.block());
	}

	@Test
	public void storageItemsAreBounded()
	{
		List<Object> storages = new ArrayList<>();
		for (int i = 0; i < 1000; i++)
		{
			Object[] items = new Object[20];
			for (int j = 0; j < 10; j++)
			{
				items[2 * j] = 1000 + j;
				items[2 * j + 1] = 1L;
			}
			storages.add(storage("stash", "Unit " + i, -1L, items));
		}
		List<Map<String, Object>> kept = StorageBridge.parse(storages);
		int count = 0;
		for (Map<String, Object> s : kept)
		{
			count += ((List<?>) s.get("items")).size();
		}
		assertTrue(kept.size() <= StorageBridge.MAX_STORAGES);
		assertEquals(StorageBridge.MAX_ITEMS, count);
	}

	// ---- 5. Saved gear setups ----

	static final String SETUP_JSON = "{\"inv\":[{\"id\":385,\"q\":5},null,{\"id\":2434}],"
		+ "\"eq\":[{\"id\":10828},null,null,{\"id\":4151},null,null,null,null,null,null,null,null,null,{\"id\":-1}],"
		+ "\"rp\":[{\"id\":560,\"q\":1000}],\"name\":\"Zulrah <col=ff0000>mage\",\"notes\":\"private words\","
		+ "\"hc\":{\"value\":-1},\"sb\":2,\"fv\":true}";

	@Test
	public void readsASavedSetupEntry()
	{
		SavedSetupsReader r = new SavedSetupsReader(new Gson());
		Map<String, Object> s = r.parse(SETUP_JSON);
		assertEquals("Zulrah mage", s.get("name"));
		assertEquals("lunar", s.get("spellbook"));
		assertEquals(true, s.get("favourite"));
		Map<?, ?> eq = (Map<?, ?>) s.get("equipment");
		assertEquals(2, eq.size());
		assertEquals(4151, ((Map<?, ?>) eq.get("weapon")).get("id"));
		assertEquals(10828, ((Map<?, ?>) eq.get("head")).get("id"));
		List<?> inv = (List<?>) s.get("inventory");
		assertEquals(2, inv.size());
		assertEquals(5, ((Map<?, ?>) inv.get(0)).get("qty"));
		assertEquals(1, ((Map<?, ?>) inv.get(1)).get("qty"));
		assertEquals(1000, ((Map<?, ?>) ((List<?>) s.get("rune_pouch")).get(0)).get("qty"));
		assertFalse(s.containsKey("notes"));
		assertFalse(new Gson().toJson(s).contains("private"));
		assertNull(r.parse("{not json"));
		assertNull(r.parse("{\"name\":\"empty\",\"inv\":[],\"eq\":[]}"));
	}

	@Test
	public void setupsBlockIsOptInSortedAndBounded()
	{
		Map<String, String> raw = new LinkedHashMap<>();
		for (int i = 0; i < 80; i++)
		{
			raw.put(SavedSetupsReader.PREFIX + i, "{\"inv\":[{\"id\":385}],\"eq\":[],\"name\":\"Setup " + (100 + i) + "\"}");
		}
		raw.put(SavedSetupsReader.PREFIX + "fav", SETUP_JSON);
		raw.put(SavedSetupsReader.PREFIX + "broken", "[1,2");
		AccountExtras off = new AccountExtras(client, settings(null, new HashMap<>(), raw, false), null,
			new SavedSetupsReader(new Gson()), () -> true, () -> { }, ev -> { }, id -> false);
		Map<String, Object> snap = new LinkedHashMap<>();
		off.addTo(snap, id -> 0L);
		assertFalse(snap.containsKey("saved_setups"));

		AccountExtras on = new AccountExtras(client, settings(null, new HashMap<>(), raw, true), null,
			new SavedSetupsReader(new Gson()), () -> true, () -> { }, ev -> { }, id -> false);
		on.addTo(snap, id -> 0L);
		Map<?, ?> block = (Map<?, ?>) snap.get("saved_setups");
		assertEquals(81, block.get("setup_count"));
		List<?> setups = (List<?>) block.get("setups");
		assertEquals(SavedSetupsReader.MAX_SETUPS, setups.size());
		assertEquals("Zulrah mage", ((Map<?, ?>) setups.get(0)).get("name"));
		assertEquals("Setup 100", ((Map<?, ?>) setups.get(1)).get("name"));
	}

	// ---- 7a. Sync status ----

	@Test
	public void syncStatusNamesTheNextThingToOpen()
	{
		SyncStatus s = new SyncStatus();
		assertNull(s.nextStep());
		s.built(new HashSet<>(Arrays.asList("account", "skills")));
		assertEquals("Open your bank once.", s.nextStep());
		assertEquals(3, s.rows().size());
		assertEquals(SyncStatus.MISSING, s.rows().get(0)[1]);
		assertEquals(SyncStatus.OPTIONAL, s.rows().get(2)[1]);
		s.built(new HashSet<>(Arrays.asList("bank")));
		assertEquals("Open your collection log.", s.nextStep());
		s.built(new HashSet<>(Arrays.asList("bank", "collection_log", "group_ironman")));
		assertEquals(4, s.rows().size());
		assertEquals("Open a costume room storage in your house.", s.nextStep());
		s.built(new HashSet<>(Arrays.asList("bank", "collection_log", "group_ironman", "poh_costume_room")));
		assertEquals("Open your group storage.", s.nextStep());
		s.built(new HashSet<>(Arrays.asList("bank", "collection_log", "poh_costume_room")));
		assertNull(s.nextStep());
		assertEquals(SyncStatus.READ, s.rows().get(0)[1]);
	}

	@Test
	public void syncStatusFooter()
	{
		assertEquals("Paste your Sync link in the Gearbox settings.", SyncStatus.footer(false, false, 0, 0, 0));
		assertEquals("The server refused this link. Check it in the settings.", SyncStatus.footer(true, true, 0, 0, 0));
		assertEquals("Not uploaded yet.", SyncStatus.footer(true, false, 0, 0, 0));
		assertEquals("Upload failed. It will retry.", SyncStatus.footer(true, false, 1_000, 2_000, 3_000));
		assertEquals("Last upload: just now", SyncStatus.footer(true, false, 1_000, 0, 30_000));
		assertEquals("Last upload: 5 min ago", SyncStatus.footer(true, false, 1_000, 0, 1_000 + 5 * 60_000));
		assertEquals("3 h ago", SyncStatus.ago(3 * 3_600_000L));
		assertEquals("3 days ago", SyncStatus.ago(72 * 3_600_000L));
	}

	// ---- 7b. Shop restock clock ----

	@Test
	public void shopClockLearnsTheRestockGridAndIgnoresOwnTrades()
	{
		ShopClock c = new ShopClock();
		int shop = InventoryID.GENERALSHOP1;
		c.opened();
		int t = 1000;
		int[][] stock = {{1925, 5}, {1931, 3}};
		c.containerChanged(shop, stock, t);
		assertNull(c.next(t));
		// The player buys one bucket at tick 1010 (inventory changes the next tick): not a restock.
		stock = new int[][]{{1925, 4}, {1931, 3}};
		c.containerChanged(shop, stock, 1010);
		c.inventoryChanged(1011);
		for (int k = 1; k <= 4; k++)
		{
			// The shop restocks every 50 ticks, on ticks 1050, 1100, 1150, 1200.
			int restock = 1000 + 50 * k;
			for (int tt = t + 1; tt < restock; tt++)
			{
				c.tick(tt);
			}
			stock = new int[][]{{1925, Math.min(5, 4 + k)}, {1931, 3 - (k % 2)}};
			c.containerChanged(shop, stock, restock);
			t = restock;
		}
		// Another player's buy off the grid.
		c.containerChanged(shop, new int[][]{{1925, 4}, {1931, 2}}, 1213);
		for (int tt = t + 1; tt <= 1220; tt++)
		{
			c.tick(tt);
		}
		int[] next = c.next(1220);
		assertNotNull(next);
		assertEquals(50, next[1]);
		assertEquals(30, next[0]);
		assertEquals("18s", ShopClock.text(next[0]));
		assertEquals("30s", ShopClock.text(next[1]));
		c.clear();
		assertNull(c.next(1220));
	}

	@Test
	public void shopClockStaysCheapOnTheClientThread()
	{
		java.util.Random r = new java.util.Random(7);
		List<List<Integer>> sets = new ArrayList<>();
		for (int k = 0; k < 200; k++)
		{
			java.util.TreeSet<Integer> ticks = new java.util.TreeSet<>();
			while (ticks.size() < ShopClock.KEEP)
			{
				ticks.add(r.nextInt(3000));
			}
			sets.add(new ArrayList<>(ticks));
		}
		for (List<Integer> t : sets)
		{
			ShopClock.grid(t);
		}
		long start = System.nanoTime();
		for (List<Integer> t : sets)
		{
			ShopClock.grid(t);
		}
		long perGridUs = (System.nanoTime() - start) / 1000 / sets.size();
		System.out.println("grid() microseconds per call: " + perGridUs);
		assertTrue("grid() " + perGridUs + " us", perGridUs < 1000);

		// A 40-item shop: half restock every 100 ticks, half bought by other players at random.
		ShopClock c = new ShopClock();
		c.opened();
		int[][] stock = new int[40][];
		for (int i = 0; i < 40; i++)
		{
			stock[i] = new int[]{1000 + i, 50};
		}
		c.containerChanged(InventoryID.GENERALSHOP1, copy(stock), 0);
		List<Long> times = new ArrayList<>();
		int mostFits = 0;
		for (int t = 1; t <= 6000; t++)
		{
			boolean change = false;
			for (int i = 0; i < 40; i++)
			{
				if (i < 20 && t % 100 == 0 || i >= 20 && r.nextInt(150) == 0)
				{
					stock[i][1] += i < 20 ? (t / 100 % 2 == 0 ? 1 : -1) : -1;
					change = true;
				}
			}
			if (change)
			{
				c.containerChanged(InventoryID.GENERALSHOP1, copy(stock), t);
			}
			long s0 = System.nanoTime();
			c.tick(t);
			times.add(System.nanoTime() - s0);
			mostFits = Math.max(mostFits, c.fitsLastTick);
		}
		// The work per tick is bounded by count; the time check uses the 99th percentile so one GC pause on a busy
		// build machine does not fail it.
		assertTrue(mostFits <= 1 + ShopClock.ITEM_FITS_PER_TICK);
		Collections.sort(times);
		long p99 = times.get(times.size() * 99 / 100);
		System.out.println("tick() p99 microseconds: " + p99 / 1000 + ", worst: " + times.get(times.size() - 1) / 1000);
		assertTrue("p99 tick " + p99 / 1000 + " us", p99 < 5_000_000L);
		int[] next = c.next(6050);
		assertNotNull(next);
		assertEquals(100, next[1]);
	}

	private static int[][] copy(int[][] stock)
	{
		int[][] out = new int[stock.length][];
		for (int i = 0; i < stock.length; i++)
		{
			out[i] = stock[i].clone();
		}
		return out;
	}

	@Test
	public void gridNeedsThreeTicksOnOnePeriod()
	{
		assertNull(ShopClock.grid(Arrays.asList(0, 50)));
		assertEquals(50, ShopClock.grid(Arrays.asList(0, 50, 100))[0]);
		assertEquals(100, ShopClock.grid(Arrays.asList(0, 50, 100))[1]);
		assertEquals(50, ShopClock.grid(Arrays.asList(0, 50, 100, 130, 150))[0]);
		assertNull(ShopClock.grid(Arrays.asList(0, 1, 2)));
		assertEquals("1m 30s", ShopClock.text(150));
	}

	// ---- Size ----

	@Test
	public void worstCaseBodyStaysWellUnderTheServerLimit()
	{
		Gson gson = new Gson();
		Map<String, Object> snap = new LinkedHashMap<>();
		int[][] bank = new int[1410][];
		for (int i = 0; i < bank.length; i++)
		{
			bank[i] = new int[]{20000 + i, 2_000_000_000};
		}
		snap.put("bank", SnapshotBuilder.storeBlock(bank, id -> 1_000_000_000L, 1_700_000_000_000L, true));
		List<Integer> clog = new ArrayList<>();
		for (int i = 0; i < CollectionLog.MAX_ITEMS; i++)
		{
			clog.add(20000 + i);
		}
		snap.put("collection_log", Collections.singletonMap("obtained", clog));
		List<String> bosses = new ArrayList<>();
		for (int i = 0; i < 400; i++)
		{
			bosses.add("theatre of blood hard mode " + i + " entry mode team size");
		}
		snap.put("boss_records", BossRecords.block(bosses, k -> "1000000", bosses, k -> "1234.56"));
		int[][] house = new int[AccountExtras.MAX_HOUSE_STACKS][];
		int[][] group = new int[AccountExtras.MAX_GROUP_STACKS][];
		for (int i = 0; i < house.length; i++)
		{
			house[i] = new int[]{20000 + i, 1};
		}
		for (int i = 0; i < group.length; i++)
		{
			group[i] = new int[]{20000 + i, 2_000_000_000};
		}
		snap.put("poh_costume_room", SnapshotBuilder.storeBlock(house, id -> 1_000_000L, 1L, false));
		snap.put("group_storage", SnapshotBuilder.storeBlock(group, id -> 1_000_000L, 1L, false));
		List<Object> storages = new ArrayList<>();
		for (int i = 0; i < 1000; i++)
		{
			storages.add(storage("stash", "Elite STASH unit with a long name number " + i, 1_700_000_000_000L,
				20000 + i, 2_000_000_000L, 20001 + i, 2_000_000_000L, 20002 + i, 2_000_000_000L));
		}
		snap.put("tracked_storages", Collections.singletonMap("storages", StorageBridge.parse(storages)));
		Map<String, String> raw = new LinkedHashMap<>();
		StringBuilder full = new StringBuilder("{\"inv\":[");
		for (int i = 0; i < 28; i++)
		{
			full.append(i == 0 ? "" : ",").append("{\"id\":2").append(i).append("000,\"q\":2000000000}");
		}
		full.append("],\"eq\":[");
		for (int i = 0; i < 14; i++)
		{
			full.append(i == 0 ? "" : ",").append("{\"id\":2").append(i).append("100}");
		}
		full.append("],\"rp\":[{\"id\":560,\"q\":16000},{\"id\":561,\"q\":16000},{\"id\":562,\"q\":16000},{\"id\":563,\"q\":16000}]");
		for (int i = 0; i < 80; i++)
		{
			raw.put(SavedSetupsReader.PREFIX + i, full + ",\"name\":\"A setup name that is very long indeed " + i + "\"}");
		}
		snap.put("saved_setups", new SavedSetupsReader(gson).block(raw));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("token", "0123456789abcdef0123456789abcdef");
		body.put("snapshot", snap);
		List<Map<String, Object>> events = new ArrayList<>();
		for (int i = 0; i < SnapshotUploader.MAX_EVENTS; i++)
		{
			int[][] loot = new int[20][];
			for (int j = 0; j < loot.length; j++)
			{
				loot[j] = new int[]{20000 + j, 1000};
			}
			events.add(GameEvents.stamp(GameEvents.loot("NPC", "Theatre of Blood", loot, id -> 1000L), "123456789", 1L));
		}
		body.put("events", events);
		int bytes = gson.toJson(body).getBytes(StandardCharsets.UTF_8).length;
		// The server takes 524,288 bytes; keep a quarter free for the blocks of earlier rounds.
		System.out.println("worst-case body bytes: " + bytes);
		assertTrue("body " + bytes + " bytes", bytes < 400_000);
	}

	// ---- Overlays draw and hide ----

	@Test
	public void overlaysDrawOnlyWhenOn()
	{
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(400, 300, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = img.createGraphics();
		SyncStatus status = new SyncStatus();
		status.built(new HashSet<>(Arrays.asList("bank")));
		boolean[] on = {false};
		SyncStatusOverlay box = new SyncStatusOverlay(new GearboxPlugin(), status, () -> on[0], () -> "Not uploaded yet.");
		assertNull(box.render(g));
		on[0] = true;
		java.awt.Dimension d = box.render(g);
		assertNotNull(d);
		assertTrue(d.width > 0 && d.height > 0);

		ShopClockOverlay clock = new ShopClockOverlay(new GearboxPlugin(), client, () -> on[0]);
		assertNull(clock.render(g));
		clock.onWidgetLoaded(widgetLoaded(InterfaceID.SHOPMAIN));
		assertNotNull(clock.render(g));
		on[0] = false;
		assertNull(clock.render(g));
		g.dispose();
	}

	private static net.runelite.api.events.WidgetLoaded widgetLoaded(int group)
	{
		net.runelite.api.events.WidgetLoaded e = new net.runelite.api.events.WidgetLoaded();
		e.setGroupId(group);
		return e;
	}
}
