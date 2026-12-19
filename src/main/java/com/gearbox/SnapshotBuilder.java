package com.gearbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.config.RuneScapeProfileType;

class SnapshotBuilder
{
	static final int SCHEMA_V = 1;
	static final String PLUGIN_VERSION = "1.0.0";

	static final List<String> ACCOUNT_TYPES = Arrays.asList("NORMAL", "IRONMAN", "ULTIMATE_IRONMAN",
		"HARDCORE_IRONMAN", "GROUP_IRONMAN", "HARDCORE_GROUP_IRONMAN", "UNRANKED_GROUP_IRONMAN");

	static final int[][] RUNE_POUCH = {
		{VarbitID.RUNE_POUCH_TYPE_1, VarbitID.RUNE_POUCH_QUANTITY_1},
		{VarbitID.RUNE_POUCH_TYPE_2, VarbitID.RUNE_POUCH_QUANTITY_2},
		{VarbitID.RUNE_POUCH_TYPE_3, VarbitID.RUNE_POUCH_QUANTITY_3},
		{VarbitID.RUNE_POUCH_TYPE_4, VarbitID.RUNE_POUCH_QUANTITY_4},
		{VarbitID.RUNE_POUCH_TYPE_5, VarbitID.RUNE_POUCH_QUANTITY_5},
		{VarbitID.RUNE_POUCH_TYPE_6, VarbitID.RUNE_POUCH_QUANTITY_6},
	};

	static final Object[][] DIARIES = {
		{"ardougne", VarbitID.ARDOUGNE_DIARY_EASY_COMPLETE, VarbitID.ARDOUGNE_DIARY_MEDIUM_COMPLETE, VarbitID.ARDOUGNE_DIARY_HARD_COMPLETE, VarbitID.ARDOUGNE_DIARY_ELITE_COMPLETE},
		{"desert", VarbitID.DESERT_DIARY_EASY_COMPLETE, VarbitID.DESERT_DIARY_MEDIUM_COMPLETE, VarbitID.DESERT_DIARY_HARD_COMPLETE, VarbitID.DESERT_DIARY_ELITE_COMPLETE},
		{"falador", VarbitID.FALADOR_DIARY_EASY_COMPLETE, VarbitID.FALADOR_DIARY_MEDIUM_COMPLETE, VarbitID.FALADOR_DIARY_HARD_COMPLETE, VarbitID.FALADOR_DIARY_ELITE_COMPLETE},
		{"fremennik", VarbitID.FREMENNIK_DIARY_EASY_COMPLETE, VarbitID.FREMENNIK_DIARY_MEDIUM_COMPLETE, VarbitID.FREMENNIK_DIARY_HARD_COMPLETE, VarbitID.FREMENNIK_DIARY_ELITE_COMPLETE},
		{"kandarin", VarbitID.KANDARIN_DIARY_EASY_COMPLETE, VarbitID.KANDARIN_DIARY_MEDIUM_COMPLETE, VarbitID.KANDARIN_DIARY_HARD_COMPLETE, VarbitID.KANDARIN_DIARY_ELITE_COMPLETE},
		{"karamja", VarbitID.ATJUN_EASY_DONE, VarbitID.ATJUN_MED_DONE, VarbitID.ATJUN_HARD_DONE, VarbitID.KARAMJA_DIARY_ELITE_COMPLETE},
		{"kourend", VarbitID.KOUREND_DIARY_EASY_COMPLETE, VarbitID.KOUREND_DIARY_MEDIUM_COMPLETE, VarbitID.KOUREND_DIARY_HARD_COMPLETE, VarbitID.KOUREND_DIARY_ELITE_COMPLETE},
		{"lumbridge", VarbitID.LUMBRIDGE_DIARY_EASY_COMPLETE, VarbitID.LUMBRIDGE_DIARY_MEDIUM_COMPLETE, VarbitID.LUMBRIDGE_DIARY_HARD_COMPLETE, VarbitID.LUMBRIDGE_DIARY_ELITE_COMPLETE},
		{"morytania", VarbitID.MORYTANIA_DIARY_EASY_COMPLETE, VarbitID.MORYTANIA_DIARY_MEDIUM_COMPLETE, VarbitID.MORYTANIA_DIARY_HARD_COMPLETE, VarbitID.MORYTANIA_DIARY_ELITE_COMPLETE},
		{"varrock", VarbitID.VARROCK_DIARY_EASY_COMPLETE, VarbitID.VARROCK_DIARY_MEDIUM_COMPLETE, VarbitID.VARROCK_DIARY_HARD_COMPLETE, VarbitID.VARROCK_DIARY_ELITE_COMPLETE},
		{"western", VarbitID.WESTERN_DIARY_EASY_COMPLETE, VarbitID.WESTERN_DIARY_MEDIUM_COMPLETE, VarbitID.WESTERN_DIARY_HARD_COMPLETE, VarbitID.WESTERN_DIARY_ELITE_COMPLETE},
		{"wilderness", VarbitID.WILDERNESS_DIARY_EASY_COMPLETE, VarbitID.WILDERNESS_DIARY_MEDIUM_COMPLETE, VarbitID.WILDERNESS_DIARY_HARD_COMPLETE, VarbitID.WILDERNESS_DIARY_ELITE_COMPLETE},
	};

	static final Object[] CA_TIERS = {"easy", VarbitID.CA_TIER_STATUS_EASY, "medium", VarbitID.CA_TIER_STATUS_MEDIUM,
		"hard", VarbitID.CA_TIER_STATUS_HARD, "elite", VarbitID.CA_TIER_STATUS_ELITE, "master", VarbitID.CA_TIER_STATUS_MASTER,
		"grandmaster", VarbitID.CA_TIER_STATUS_GRANDMASTER};

	static final int[] CA_TASK_VARPS = {
		VarPlayerID.CA_TASK_COMPLETED_0, VarPlayerID.CA_TASK_COMPLETED_1, VarPlayerID.CA_TASK_COMPLETED_2,
		VarPlayerID.CA_TASK_COMPLETED_3, VarPlayerID.CA_TASK_COMPLETED_4, VarPlayerID.CA_TASK_COMPLETED_5,
		VarPlayerID.CA_TASK_COMPLETED_6, VarPlayerID.CA_TASK_COMPLETED_7, VarPlayerID.CA_TASK_COMPLETED_8,
		VarPlayerID.CA_TASK_COMPLETED_9, VarPlayerID.CA_TASK_COMPLETED_10, VarPlayerID.CA_TASK_COMPLETED_11,
		VarPlayerID.CA_TASK_COMPLETED_12, VarPlayerID.CA_TASK_COMPLETED_13, VarPlayerID.CA_TASK_COMPLETED_14,
		VarPlayerID.CA_TASK_COMPLETED_15, VarPlayerID.CA_TASK_COMPLETED_16, VarPlayerID.CA_TASK_COMPLETED_17,
		VarPlayerID.CA_TASK_COMPLETED_18, VarPlayerID.CA_TASK_COMPLETED_19, VarPlayerID.CA_TASK_COMPLETED_20,
	};

	static final Object[][] STORES = {
		{"bank", InventoryID.BANK},
		{"looting_bag", InventoryID.LOOTING_BAG},
		{"seed_vault", InventoryID.SEED_VAULT},
	};

	private final Map<Integer, int[][]> stored = new HashMap<>();
	private final Map<Integer, Long> storedAtMs = new HashMap<>();
	private int quiverId = -1;
	private int quiverQty = -1;
	private long quiverReadAtMs;
	private String profile;
	final CollectionLog collectionLog = new CollectionLog();

	static boolean tracked(int containerId)
	{
		for (Object[] s : STORES)
		{
			if ((int) s[1] == containerId)
			{
				return true;
			}
		}
		return false;
	}

	void containerChanged(int containerId, int[][] items, long nowMs)
	{
		if (Arrays.deepEquals(stored.get(containerId), items))
		{
			return;
		}
		stored.put(containerId, items);
		storedAtMs.put(containerId, nowMs);
	}

	void reset()
	{
		stored.clear();
		storedAtMs.clear();
		quiverId = -1;
		quiverQty = -1;
		profile = null;
		collectionLog.reset();
	}

	static boolean otherPlayersLog(Client client)
	{
		return client.getVarbitValue(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN) != 0;
	}

	void profileSeen(String current)
	{
		if (profile != null && !profile.equals(current))
		{
			reset();
		}
		profile = current;
	}

	static Map<String, Object> combatAchievements(Client client)
	{
		Map<String, Object> ca = new LinkedHashMap<>();
		for (int i = 0; i < CA_TIERS.length; i += 2)
		{
			ca.put((String) CA_TIERS[i], client.getVarbitValue((int) CA_TIERS[i + 1]));
		}
		List<Integer> words = new ArrayList<>(CA_TASK_VARPS.length);
		for (int varp : CA_TASK_VARPS)
		{
			words.add(client.getVarpValue(varp));
		}
		ca.put("task_words", words);
		ca.put("points", client.getVarbitValue(VarbitID.CA_POINTS));
		return ca;
	}

	static List<Map<String, Object>> geOffers(GrandExchangeOffer[] offers)
	{
		List<Map<String, Object>> out = new ArrayList<>();
		for (int i = 0; offers != null && i < offers.length; i++)
		{
			GrandExchangeOffer o = offers[i];
			if (o != null && o.getState() != null && o.getState() != GrandExchangeOfferState.EMPTY)
			{
				out.add(OfferTracker.offerRow(i, o));
			}
		}
		return out;
	}

	static String accountTypeName(int varbit)
	{
		return varbit >= 0 && varbit < ACCOUNT_TYPES.size() ? ACCOUNT_TYPES.get(varbit) : "UNKNOWN_" + varbit;
	}

	static List<Map<String, Object>> itemList(int[][] items)
	{
		List<Map<String, Object>> out = new ArrayList<>(items.length);
		for (int[] item : items)
		{
			out.add(item(item[0], item[1]));
		}
		return out;
	}

	static Map<String, Object> item(int id, int qty)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", id);
		m.put("qty", qty);
		return m;
	}

	static Map<String, Object> storeBlock(int[][] items, IntToLongFunction price, long observedAtMs, boolean counted)
	{
		Map<String, Object> block = new LinkedHashMap<>();
		block.put("items", itemList(items));
		block.put("value_gp", ContainerValue.of(items, price));
		if (counted)
		{
			block.put("item_stacks", items.length);
		}
		block.put("observed_at", observedAtMs / 1000L);
		return block;
	}

	Map<String, Object> build(Client client, IntPredicate placeholder, IntToLongFunction price, long nowMs)
	{
		String profileType = RuneScapeProfileType.getCurrent(client).name();
		profileSeen(profileType);
		Map<String, Object> snap = new LinkedHashMap<>();
		snap.put("schema_v", SCHEMA_V);
		snap.put("captured_at", nowMs / 1000L);

		Map<String, Object> source = new LinkedHashMap<>();
		source.put("plugin", "gearbox");
		source.put("plugin_version", PLUGIN_VERSION);
		source.put("client", "runelite");
		snap.put("source", source);

		Map<String, Object> account = new LinkedHashMap<>();
		account.put("rsn", client.getLocalPlayer().getName());
		account.put("account_hash", Long.toString(client.getAccountHash()));
		account.put("account_type", accountTypeName(client.getVarbitValue(VarbitID.IRONMAN)));
		account.put("profile_type", profileType);
		account.put("current_world_members", client.getWorldType().contains(WorldType.MEMBERS));
		snap.put("account", account);

		ItemContainer worn = client.getItemContainer(InventoryID.WORN);
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		Map<String, Object> flags = new LinkedHashMap<>();
		flags.put("equipment_synced", true);
		flags.put("inventory_synced", true);
		flags.put("bank_synced", stored.containsKey(InventoryID.BANK));
		if (collectionLog.seen())
		{
			flags.put("collog_synced", true);
		}
		snap.put("capture_flags", flags);

		Map<String, Object> skills = new LinkedHashMap<>();
		for (Skill s : Skill.values())
		{
			if ("Overall".equals(s.getName()))
			{
				continue;
			}
			Map<String, Object> sk = new LinkedHashMap<>();
			sk.put("xp", client.getSkillExperience(s));
			sk.put("level", client.getRealSkillLevel(s));
			sk.put("boosted", client.getBoostedSkillLevel(s));
			skills.put(s.getName().toLowerCase(), sk);
		}
		snap.put("skills", skills);
		snap.put("total_level", client.getTotalLevel());
		snap.put("combat_level", client.getLocalPlayer().getCombatLevel());

		Map<String, Object> states = new LinkedHashMap<>();
		for (Quest q : Quest.values())
		{
			try
			{
				states.put(q.name(), q.getState(client).name());
			}
			catch (RuntimeException e)
			{
				states.remove(q.name());
			}
		}
		Map<String, Object> quests = new LinkedHashMap<>();
		quests.put("states", states);
		quests.put("read_count", states.size());
		quests.put("known_count", Quest.values().length);
		quests.put("quest_points", client.getVarpValue(VarPlayerID.QP));
		snap.put("quests", quests);

		Map<String, Object> diaries = new LinkedHashMap<>();
		for (Object[] d : DIARIES)
		{
			Map<String, Object> tiers = new LinkedHashMap<>();
			tiers.put("easy", client.getVarbitValue((int) d[1]));
			tiers.put("medium", client.getVarbitValue((int) d[2]));
			tiers.put("hard", client.getVarbitValue((int) d[3]));
			tiers.put("elite", client.getVarbitValue((int) d[4]));
			diaries.put((String) d[0], tiers);
		}
		snap.put("diaries_raw", diaries);
		snap.put("combat_achievements_raw", combatAchievements(client));

		List<Map<String, Object>> pouch = new ArrayList<>();
		for (int[] slot : RUNE_POUCH)
		{
			int type = client.getVarbitValue(slot[0]);
			int amount = client.getVarbitValue(slot[1]);
			if (type > 0 && amount > 0)
			{
				Map<String, Object> rune = new LinkedHashMap<>();
				rune.put("type_raw", type);
				rune.put("amount", amount);
				pouch.add(rune);
			}
		}
		snap.put("rune_pouch_raw", pouch);

		Map<String, Object> equipment = new LinkedHashMap<>();
		if (worn != null)
		{
			for (EquipmentInventorySlot slot : EquipmentInventorySlot.values())
			{
				Item item = worn.getItem(slot.getSlotIdx());
				if (ItemReader.isValid(item, placeholder))
				{
					equipment.put(slot.name().toLowerCase(), item(item.getId(), item.getQuantity()));
				}
			}
		}
		snap.put("equipment", equipment);
		snap.put("inventory", itemList(ItemReader.read(inv == null ? null : inv.getItems(), placeholder)));
		snap.put("ge_offers", geOffers(client.getGrandExchangeOffers()));

		int qId = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO);
		int qQty = client.getVarpValue(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT);
		if (qId != quiverId || qQty != quiverQty)
		{
			quiverId = qId;
			quiverQty = qQty;
			quiverReadAtMs = nowMs;
		}
		int[][] quiver = qId > 0 && qQty > 0 ? new int[][]{{qId, qQty}} : new int[0][];
		snap.put("quiver_ammo", storeBlock(quiver, price, quiverReadAtMs, false));

		for (Object[] s : STORES)
		{
			int id = (int) s[1];
			int[][] items = stored.get(id);
			if (items != null)
			{
				snap.put((String) s[0], storeBlock(items, price, storedAtMs.get(id), id == InventoryID.BANK));
			}
		}
		if (collectionLog.seen())
		{
			snap.put("collection_log", collectionLog.block(otherPlayersLog(client),
				client.getVarpValue(VarPlayerID.COLLECTION_COUNT), client.getVarpValue(VarPlayerID.COLLECTION_COUNT_MAX), nowMs));
		}
		return snap;
	}
}
