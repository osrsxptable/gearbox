package com.gearbox;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MovesTest
{
	private static Map<Integer, Long> delta(long... pairs)
	{
		Map<Integer, Long> m = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2)
		{
			m.put((int) pairs[i], pairs[i + 1]);
		}
		return m;
	}

	@Test
	public void dropNeedsClickLossAndOwnPile()
	{
		DropDetector d = new DropDetector();
		d.clicked(3, 1513, 1, 100);
		d.inventory(3, -1, 0);
		d.ground(1513, 1, 101);
		List<int[]> out = d.confirm(101);
		assertEquals(1, out.size());
		assertEquals(1513, out.get(0)[0]);
		assertEquals(1, out.get(0)[1]);
		assertTrue(d.confirm(102).isEmpty());
	}

	@Test
	public void ownedPileWithoutDropClickIsNotADrop()
	{
		DropDetector d = new DropDetector();
		d.ground(526, 1, 50);
		assertTrue(d.confirm(50).isEmpty());
	}

	@Test
	public void dropClickWithoutPileExpires()
	{
		DropDetector d = new DropDetector();
		d.clicked(0, 1513, 1, 10);
		d.inventory(0, -1, 0);
		assertTrue(d.confirm(10 + DropDetector.WINDOW + 1).isEmpty());
		d.ground(1513, 1, 10 + DropDetector.WINDOW + 2);
		assertTrue(d.confirm(10 + DropDetector.WINDOW + 2).isEmpty());
	}

	@Test
	public void pickupNeedsTakePileAndOwnGain()
	{
		PickupDetector p = new PickupDetector();
		p.clicked(995, 10);
		p.removed(995, 500, 12);
		p.gained(995, 500);
		List<int[]> out = p.confirm(12);
		assertEquals(1, out.size());
		assertEquals(995, out.get(0)[0]);
		assertEquals(500, out.get(0)[1]);
	}

	@Test
	public void pickupMatchesAGainOneTickLater()
	{
		PickupDetector p = new PickupDetector();
		p.clicked(1511, 10);
		p.removed(1511, 1, 11);
		assertTrue(p.confirm(11).isEmpty());
		p.gained(1511, 1);
		assertEquals(1, p.confirm(12).size());
	}

	@Test
	public void gainWithoutPileOrPileWithoutTakeIsNoPickup()
	{
		PickupDetector p = new PickupDetector();
		p.gained(995, 100);
		assertTrue(p.confirm(5).isEmpty());
		p.removed(995, 100, 6);
		p.gained(995, 100);
		assertTrue(p.confirm(6).isEmpty());
	}

	@Test
	public void alchSpellsAndCoins()
	{
		assertEquals("high", AlchTracker.spell("Cast", "High Level Alchemy -> Rune platebody"));
		assertEquals("low", AlchTracker.spell("Cast", "Low Level Alchemy -> Bow"));
		assertNull(AlchTracker.spell("Cast", "Wind Strike"));
		assertNull(AlchTracker.spell("Drop", "High Level Alchemy"));
		assertEquals(39000, AlchTracker.coins("high", 65000, 39000));
		assertEquals(26000, AlchTracker.coins("low", 65000, 39000));
	}

	@Test
	public void alchCastsConfirmedByMagicXpAreSummed()
	{
		AlchTracker a = new AlchTracker();
		a.baseline(1000);
		a.prepare(1127, "high", 39000, 10);
		assertTrue(a.magicXp(1065, 12));
		a.prepare(1127, "high", 39000, 15);
		assertTrue(a.magicXp(1130, 16));
		List<Map<String, Object>> out = a.drain();
		assertEquals(1, out.size());
		Map<String, Object> ev = out.get(0);
		assertEquals("alch", ev.get("type"));
		assertEquals(1127, ev.get("item"));
		assertEquals(2L, ev.get("qty"));
		assertEquals("high", ev.get("spell"));
		assertEquals(78000L, ev.get("gp"));
		assertTrue(a.drain().isEmpty());
	}

	@Test
	public void alchWithoutXpOrTooLateIsDropped()
	{
		AlchTracker a = new AlchTracker();
		a.baseline(1000);
		a.prepare(1127, "high", 39000, 10);
		assertEquals(false, a.magicXp(1065, 10 + AlchTracker.MAX_PENDING_TICKS + 1));
		a.magicXp(1100, 30);
		assertTrue(a.drain().isEmpty());
	}

	@Test
	public void storeBuyAndSell()
	{
		Map<String, Object> buy = StoreTracker.fromChange(delta(ItemID.COINS, -120, 1925, 5));
		assertEquals("store_buy", buy.get("type"));
		assertEquals(1925, buy.get("item"));
		assertEquals(5L, buy.get("qty"));
		assertEquals(120L, buy.get("gp_total"));
		Map<String, Object> sell = StoreTracker.fromChange(delta(1925, -2, ItemID.COINS, 4));
		assertEquals("store_sell", sell.get("type"));
		assertEquals(2L, sell.get("qty"));
		assertEquals(4L, sell.get("gp_total"));
	}

	@Test
	public void storeIgnoresMixedAndCoinlessChanges()
	{
		assertNull(StoreTracker.fromChange(delta(1925, 5)));
		assertNull(StoreTracker.fromChange(delta(ItemID.COINS, -100, 1925, 5, 1931, 1)));
		assertNull(StoreTracker.fromChange(delta(ItemID.COINS, -100, 1925, -1)));
		assertNull(StoreTracker.fromChange(delta(ItemID.COINS, 100)));
	}

	@Test
	public void tradeSendsOwnSideOnly()
	{
		TradeTracker t = new TradeTracker();
		t.confirmOpened(new int[][]{{4151, 1}}, new int[][]{{995, 100}});
		t.accepted(50);
		assertNull(t.tick(50, () -> new int[][]{{995, 100}}));
		Map<String, Object> ev = t.tick(50 + TradeTracker.SETTLE_TICKS, () -> new int[][]{{995, 1_600_100}});
		assertEquals("trade", ev.get("type"));
		assertEquals(3, ev.size());
		assertTrue(ev.containsKey("given") && ev.containsKey("received"));
		assertEquals("[{id=4151, qty=1}]", ev.get("given").toString());
		assertEquals("[{id=995, qty=1600000}]", ev.get("received").toString());
	}

	@Test
	public void declinedTradeSendsNothing()
	{
		TradeTracker t = new TradeTracker();
		t.confirmOpened(new int[][]{{4151, 1}}, new int[0][]);
		t.closed();
		t.accepted(10);
		assertNull(t.tick(20, () -> new int[0][]));
	}

	@Test
	public void inventoryIsNotReadWithoutAnAcceptedTrade()
	{
		TradeTracker t = new TradeTracker();
		int[] reads = {0};
		java.util.function.Supplier<int[][]> inv = () ->
		{
			reads[0]++;
			return new int[0][];
		};
		for (int tick = 0; tick < 20; tick++)
		{
			assertNull(t.tick(tick, inv));
		}
		t.confirmOpened(new int[][]{{4151, 1}}, new int[0][]);
		t.accepted(30);
		assertNull(t.tick(30, inv));
		assertEquals(0, reads[0]);
		t.tick(30 + TradeTracker.SETTLE_TICKS, inv);
		assertEquals(1, reads[0]);
	}

	@Test
	public void worldHopShape()
	{
		Map<String, Object> ev = GameEvents.worldHop(301, 420);
		assertEquals("world_hop", ev.get("type"));
		assertEquals(301, ev.get("from"));
		assertEquals(420, ev.get("to"));
		assertNull(GameEvents.worldHop(301, 301));
		assertNull(GameEvents.worldHop(0, 301));
	}

	@Test
	public void dropAndPickupShape()
	{
		Map<String, Object> ev = GameEvents.move("drop", 1513, 3);
		assertEquals("{type=drop, item=1513, qty=3}", ev.toString());
	}
}
