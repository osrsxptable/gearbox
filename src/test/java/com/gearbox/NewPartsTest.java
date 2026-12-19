package com.gearbox;

import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.runelite.api.Client;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NewPartsTest
{
	private final Map<Integer, Integer> varps = new HashMap<>();
	private final Map<Integer, Integer> varbits = new HashMap<>();
	private GrandExchangeOffer[] geSlots;
	private Client client;

	@SuppressWarnings("unchecked")
	private static <T> T fake(Class<T> type, Map<String, Object> answers)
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

	private static GrandExchangeOffer offer(GrandExchangeOfferState state, int item, long price, int total, int sold, long spent)
	{
		return new GrandExchangeOffer()
		{
			public int getQuantitySold()
			{
				return sold;
			}

			public int getItemId()
			{
				return item;
			}

			public int getTotalQuantity()
			{
				return total;
			}

			public long getPrice()
			{
				return price;
			}

			public long getSpent()
			{
				return spent;
			}

			public GrandExchangeOfferState getState()
			{
				return state;
			}
		};
	}

	@Before
	public void setUp()
	{
		Map<String, Object> player = new HashMap<>();
		player.put("getName", "Player One");
		player.put("getCombatLevel", 3);
		Map<String, Object> c = new HashMap<>();
		c.put("getLocalPlayer", fake(Player.class, player));
		c.put("getWorldType", EnumSet.noneOf(WorldType.class));
		c.put("getVarpValue", (Function<Object[], Object>) a -> varps.getOrDefault((Integer) a[0], 0));
		c.put("getVarbitValue", (Function<Object[], Object>) a -> varbits.getOrDefault((Integer) a[0], 0));
		c.put("getGrandExchangeOffers", (Function<Object[], Object>) a -> geSlots);
		client = fake(Client.class, c);
	}

	private Map<String, Object> build(SnapshotBuilder b, long nowMs)
	{
		return b.build(client, id -> false, id -> 100L, nowMs);
	}

	@Test
	public void combatAchievementsUseTheShapeTheSiteReads()
	{
		varbits.put(VarbitID.CA_TIER_STATUS_EASY, 2);
		varbits.put(VarbitID.CA_TIER_STATUS_MEDIUM, 1);
		varbits.put(VarbitID.CA_POINTS, 312);
		varps.put(VarPlayerID.CA_TASK_COMPLETED_0, 5);
		varps.put(VarPlayerID.CA_TASK_COMPLETED_20, 1 << 30);
		Map<?, ?> ca = (Map<?, ?>) build(new SnapshotBuilder(), 1_000L).get("combat_achievements_raw");
		assertEquals(2, ca.get("easy"));
		assertEquals(1, ca.get("medium"));
		assertEquals(0, ca.get("grandmaster"));
		assertEquals(312, ca.get("points"));
		List<?> words = (List<?>) ca.get("task_words");
		assertEquals(21, words.size());
		assertEquals(5, words.get(0));
		assertEquals(1 << 30, words.get(20));
	}

	@Test
	public void openOffersListEveryNonEmptySlot()
	{
		geSlots = new GrandExchangeOffer[8];
		geSlots[0] = offer(GrandExchangeOfferState.EMPTY, 0, 0, 0, 0, 0);
		geSlots[3] = offer(GrandExchangeOfferState.BUYING, ItemID.ABYSSAL_WHIP, 1_500_000L, 2, 1, 1_490_000L);
		List<?> rows = (List<?>) build(new SnapshotBuilder(), 1_000L).get("ge_offers");
		assertEquals(1, rows.size());
		Map<?, ?> row = (Map<?, ?>) rows.get(0);
		assertEquals(3, row.get("slot"));
		assertEquals(ItemID.ABYSSAL_WHIP, row.get("item_id"));
		assertEquals("BUYING", row.get("state"));
		assertEquals(2, row.get("total_qty"));
		assertEquals(1, row.get("transferred_qty"));
		assertEquals(1_500_000L, row.get("price_per_item"));
		assertEquals(1_490_000L, row.get("spent"));
	}

	@Test
	public void finishedTradesAreTheDifferenceBetweenTwoReadsOfTheSameOffer()
	{
		OfferTracker t = new OfferTracker();
		assertNull(t.changed(2, offer(GrandExchangeOfferState.SELLING, 4151, 1_500_000L, 3, 1, 1_480_000L)));
		Map<String, Object> ev = t.changed(2, offer(GrandExchangeOfferState.SOLD, 4151, 1_500_000L, 3, 3, 4_450_000L));
		assertEquals("ge_sell", ev.get("type"));
		assertEquals(4151, ev.get("item"));
		assertEquals(2L, ev.get("qty"));
		assertEquals(3, ev.get("qty_total"));
		assertEquals(1_500_000L, ev.get("price"));
		assertEquals(2_970_000L, ev.get("gp"));
		assertEquals(2, ev.get("slot"));
		assertEquals("SOLD", ev.get("state"));
		assertEquals("sell", ev.get("side"));
		assertNull(t.changed(2, offer(GrandExchangeOfferState.SOLD, 4151, 1_500_000L, 3, 3, 4_450_000L)));
	}

	@Test
	public void aNewOfferInTheSameSlotStartsFromItsOwnBaseline()
	{
		OfferTracker t = new OfferTracker();
		t.changed(0, offer(GrandExchangeOfferState.BUYING, 4151, 10, 5, 4, 40));
		assertNull(t.changed(0, offer(GrandExchangeOfferState.EMPTY, 0, 0, 0, 0, 0)));
		assertNull(t.changed(0, offer(GrandExchangeOfferState.BUYING, 561, 200, 1000, 0, 0)));
		Map<String, Object> ev = t.changed(0, offer(GrandExchangeOfferState.BUYING, 561, 200, 1000, 300, 59_000));
		assertEquals("ge_buy", ev.get("type"));
		assertEquals(300L, ev.get("qty"));
		assertEquals(59_000L, ev.get("gp"));
		t.reset();
		assertNull(t.changed(0, offer(GrandExchangeOfferState.BUYING, 561, 200, 1000, 400, 79_000)));
	}

	@Test
	public void anotherPlayersCollectionLogIsNeverRecorded()
	{
		SnapshotBuilder b = new SnapshotBuilder();
		assertFalse(b.collectionLog.slot(true, new Object[]{0, 4151, 1}));
		assertFalse(build(b, 1_000L).containsKey("collection_log"));
		varbits.put(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN, 1);
		assertTrue(SnapshotBuilder.otherPlayersLog(client));
		varbits.put(VarbitID.COLLECTION_POH_HOST_BOOK_OPEN, 0);
		assertFalse(SnapshotBuilder.otherPlayersLog(client));
	}

	@Test
	public void collectionLogSendsObtainedIdsAndIsVerifiedWhenItReachesTheGameCount()
	{
		SnapshotBuilder b = new SnapshotBuilder();
		assertTrue(b.collectionLog.slot(false, new Object[]{0, 12934, 200}));
		assertFalse(b.collectionLog.slot(false, new Object[]{0, 11286, 0}));
		assertFalse(b.collectionLog.slot(false, new Object[]{0, 12934, 201}));
		varps.put(VarPlayerID.COLLECTION_COUNT, 2);
		varps.put(VarPlayerID.COLLECTION_COUNT_MAX, 1699);
		Map<String, Object> snap = build(b, 5_000L);
		Map<?, ?> cl = (Map<?, ?>) snap.get("collection_log");
		assertEquals("observed", cl.get("scan_status"));
		assertEquals(1, cl.get("obtained_count"));
		assertFalse(cl.containsKey("complete"));
		assertEquals(true, ((Map<?, ?>) snap.get("capture_flags")).get("collog_synced"));
		b.collectionLog.slot(false, new Object[]{0, 4151, 1});
		cl = (Map<?, ?>) build(b, 6_000L).get("collection_log");
		assertEquals("count_verified", cl.get("scan_status"));
		assertEquals(true, cl.get("complete"));
		assertEquals(2, cl.get("game_obtained_count"));
		assertEquals(1699, cl.get("game_total_count"));
		assertEquals(6_000L, cl.get("verified_at_ms"));
		assertEquals(java.util.Arrays.asList(4151, 12934), cl.get("obtained_item_ids"));
		cl = (Map<?, ?>) build(b, 9_000L).get("collection_log");
		assertEquals(6_000L, cl.get("verified_at_ms"));
	}

	@Test
	public void collectionLogIsDroppedWhenTheGameProfileChanges()
	{
		SnapshotBuilder b = new SnapshotBuilder();
		build(b, 1_000L);
		b.collectionLog.slot(false, new Object[]{0, 4151, 1});
		b.profileSeen("SEASONAL");
		assertFalse(b.collectionLog.seen());
	}

	@Test
	public void lootNeverNamesAnotherPlayer()
	{
		int[][] items = {{ItemID.COINS, 5000}, {4151, 1}};
		Map<String, Object> npc = GameEvents.loot("NPC", "Zulrah", items, id -> 2_000_000L);
		assertEquals("Zulrah", npc.get("source_name"));
		assertEquals("npc", npc.get("source_type"));
		assertEquals(2_005_000L, npc.get("value"));
		assertEquals(2, ((List<?>) npc.get("items")).size());
		Map<String, Object> pk = GameEvents.loot("PLAYER", "Someone Else", items, id -> 0L);
		assertEquals("player", pk.get("source_type"));
		assertFalse(pk.containsKey("source_name"));
		Map<String, Object> clue = GameEvents.loot("EVENT", "Clue Scroll (Elite)", items, id -> 0L);
		assertEquals("event", clue.get("source_type"));
		assertEquals("Clue Scroll (Elite)", clue.get("source_name"));
		assertFalse(GameEvents.loot("PICKPOCKET", "<col=ff>Odd</col>", items, id -> 0L).containsKey("source_name"));
	}

	@Test
	public void deathSendsWhatWasHeldBeforeAndNotAfter()
	{
		int[][] before = {{4151, 1}, {ItemID.COINS, 100}, {385, 3}, {385, 2}};
		int[][] after = {{4151, 1}, {385, 1}};
		int[][] lost = GameEvents.lost(before, after);
		assertEquals(2, lost.length);
		assertArrayEquals(new int[]{ItemID.COINS, 100}, lost[0]);
		assertArrayEquals(new int[]{385, 4}, lost[1]);
		Map<String, Object> ev = GameEvents.death(lost, id -> 200L);
		assertEquals("death", ev.get("type"));
		assertEquals(2, ((List<?>) ev.get("items_lost")).size());
		assertEquals(900L, ev.get("value"));
		assertFalse(ev.containsKey("killer"));
		assertEquals(0, GameEvents.lost(after, after).length);
	}

	@Test
	public void sessionSendsXpGainedAndLength()
	{
		String[] names = {"Attack", "Magic", "Slayer"};
		Map<String, Object> xp = GameEvents.xpGain(names, new int[]{100, 500, 0}, new int[]{100, 1700, 300});
		List<?> gains = (List<?>) xp.get("gains");
		assertEquals(2, gains.size());
		assertEquals("Magic", ((Map<?, ?>) gains.get(0)).get("skill"));
		assertEquals(1200, ((Map<?, ?>) gains.get(0)).get("xp"));
		assertEquals(1500L, xp.get("total"));
		assertNull(GameEvents.xpGain(names, new int[]{1, 2, 3}, new int[]{1, 2, 3}));
		Map<String, Object> out = GameEvents.stamp(GameEvents.logout(3_600_000L, "logout"), "42", 9_000L);
		assertEquals("logout", out.get("type"));
		assertEquals(3_600_000L, out.get("session_ms"));
		assertEquals(9_000L, out.get("ts"));
		assertEquals("42", out.get("account_hash"));
		assertTrue(((String) out.get("event_id")).matches("[0-9a-f]{32}"));
	}
}
