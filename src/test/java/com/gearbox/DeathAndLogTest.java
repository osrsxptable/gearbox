package com.gearbox;

import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DeathAndLogTest
{
	private static final int[][] HELD = {{4151, 1}, {385, 5}};

	private static Map<String, Object> run(DeathTracker d, int[][][] heldPerTick, int grave)
	{
		Map<String, Object> out = null;
		for (int i = 0; i < DeathTracker.SETTLE_TICKS; i++)
		{
			int[][] now = heldPerTick[Math.min(i, heldPerTick.length - 1)];
			if (i > 0 && heldPerTick[Math.min(i - 1, heldPerTick.length - 1)] != now)
			{
				d.containerChanged();
			}
			Map<String, Object> ev = d.tick(() -> now, grave, id -> 1000L);
			if (ev != null)
			{
				out = ev;
			}
		}
		return out;
	}

	@Test
	public void eatingAfterTheRespawnIsNotCountedAsLost()
	{
		DeathTracker d = new DeathTracker();
		d.died(HELD, 0);
		int[][] respawn = {{385, 5}};
		int[][] ate = {{385, 2}};
		Map<String, Object> ev = run(d, new int[][][]{HELD, respawn, respawn, ate}, 0);
		List<?> lost = (List<?>) ev.get("items_lost");
		assertEquals(1, lost.size());
		assertEquals(4151, ((Map<?, ?>) lost.get(0)).get("id"));
		assertEquals(1000L, ((Number) ev.get("value")).longValue());
		assertFalse(d.active());
	}

	@Test
	public void safeDeathSendsNothing()
	{
		DeathTracker d = new DeathTracker();
		d.died(HELD, 0);
		assertNull(run(d, new int[][][]{HELD}, 0));
	}

	@Test
	public void gravestoneDeathListsNoItemsAsLost()
	{
		DeathTracker d = new DeathTracker();
		d.died(HELD, 0);
		Map<String, Object> ev = run(d, new int[][][]{HELD, {}}, 1500);
		assertEquals(true, ev.get("gravestone"));
		assertTrue(((List<?>) ev.get("items_lost")).isEmpty());
		assertEquals(0L, ((Number) ev.get("value")).longValue());
	}

	@Test
	public void deathWithoutAGravestoneListsTheItems()
	{
		DeathTracker d = new DeathTracker();
		d.died(HELD, 300);
		Map<String, Object> ev = run(d, new int[][][]{HELD, {}}, 290);
		assertFalse(ev.containsKey("gravestone"));
		assertEquals(2, ((List<?>) ev.get("items_lost")).size());
	}

	private static void draw(CollectionLog log, int id)
	{
		log.slot(false, new Object[]{0, id, 1});
	}

	@Test
	public void logIsCompleteOnlyWhenTheCountMatchesExactly()
	{
		CollectionLog log = new CollectionLog();
		draw(log, 1);
		draw(log, 2);
		draw(log, 3);
		assertEquals("observed", log.block(false, 2, 1500, 5L).get("scan_status"));
		assertFalse(log.block(false, 2, 1500, 5L).containsKey("complete"));
		assertEquals(true, log.block(false, 3, 1500, 5L).get("complete"));
	}

	@Test
	public void clearingSeenItemsDropsAStaleSlot()
	{
		CollectionLog log = new CollectionLog();
		draw(log, 1);
		draw(log, 99);
		log.reset();
		assertFalse(log.seen());
		draw(log, 1);
		assertEquals(1, log.block(false, 1, 1500, 5L).get("obtained_count"));
	}
}
