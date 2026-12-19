package com.gearbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Player-to-player trades, own side only. At the second trade screen the plugin reads what the player offered (their
 * own offer container) and their own inventory. After "Accepted trade." it reads the inventory again: what it gained
 * is what the player received. The other player's name, their offer container and the trade screens' text are not
 * read as data. With Screenshots on, one picture of the second trade screen is taken per trade; it shows both offers
 * and the other player's name.
 */
final class TradeTracker
{
	static final String ACCEPTED = "Accepted trade.";
	static final int SETTLE_TICKS = 2;

	private int[][] given;
	private Map<Integer, Long> invAtConfirm;
	private int acceptedTick = -1;
	private boolean shotDue;

	void confirmOpened(int[][] offered, int[][] inventory)
	{
		// A second load of the same open screen is the same trade, so it gets no second picture.
		shotDue = shotDue || given == null;
		given = offered;
		invAtConfirm = ItemReader.counts(inventory);
		acceptedTick = -1;
	}

	void accepted(int tick)
	{
		if (given != null)
		{
			acceptedTick = tick;
		}
	}

	/** True once per trade, the first time it is asked after the second trade screen opened. */
	boolean shotDue()
	{
		boolean due = shotDue;
		shotDue = false;
		return due;
	}

	/** The confirm screen closed: a trade not accepted is forgotten. */
	void closed()
	{
		if (acceptedTick < 0)
		{
			reset();
		}
	}

	/** The trade event once the inventory settled after an accept, or null; the inventory is read only then. */
	Map<String, Object> tick(int tick, Supplier<int[][]> inventory)
	{
		if (acceptedTick < 0 || tick - acceptedTick < SETTLE_TICKS)
		{
			return null;
		}
		Map<Integer, Long> d = ItemReader.delta(invAtConfirm, ItemReader.counts(inventory.get()));
		List<int[]> received = new ArrayList<>();
		for (Map.Entry<Integer, Long> e : d.entrySet())
		{
			if (e.getValue() > 0)
			{
				received.add(new int[]{e.getKey(), (int) Math.min(Integer.MAX_VALUE, e.getValue())});
			}
		}
		int[][] gave = given;
		reset();
		if (gave.length == 0 && received.isEmpty())
		{
			return null;
		}
		Map<String, Object> ev = GameEvents.of("trade");
		ev.put("given", SnapshotBuilder.itemList(gave));
		ev.put("received", SnapshotBuilder.itemList(received.toArray(new int[0][])));
		return ev;
	}

	void reset()
	{
		given = null;
		invAtConfirm = null;
		acceptedTick = -1;
		shotDue = false;
	}
}
