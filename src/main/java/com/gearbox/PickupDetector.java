package com.gearbox;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Own floor pickups only: a Take (or Telekinetic Grab) click on a ground item, a pile of that item shrinking or
 * vanishing, and the player's own inventory gaining that item in the same or the next tick. Who else may have
 * taken from a pile is never read.
 */
final class PickupDetector
{
	static final int INTENT_TICKS = 20;
	static final int MATCH_TICKS = 1;
	private static final int MAX = 64;

	private final List<int[]> intents = new ArrayList<>();
	private final List<int[]> removals = new ArrayList<>();
	private final Map<Integer, Long> gains = new LinkedHashMap<>();

	void clicked(int itemId, int tick)
	{
		if (itemId > 0 && intents.size() < MAX)
		{
			intents.add(new int[]{itemId, tick});
		}
	}

	/** A ground pile of {@code itemId} lost {@code quantity} (despawn or smaller stack). */
	void removed(int itemId, int quantity, int tick)
	{
		if (quantity > 0 && removals.size() < MAX && hasIntent(itemId, tick))
		{
			removals.add(new int[]{itemId, quantity, tick});
		}
	}

	/** The player's inventory gained {@code quantity} of {@code itemId} this tick. */
	void gained(int itemId, long quantity)
	{
		if (quantity > 0)
		{
			gains.merge(itemId, quantity, Long::sum);
		}
	}

	/** Confirmed pickups as {item, qty}; called once a tick. */
	List<int[]> confirm(int tick)
	{
		List<int[]> out = new ArrayList<>();
		for (Map.Entry<Integer, Long> g : gains.entrySet())
		{
			int item = g.getKey();
			long left = g.getValue();
			long taken = 0;
			for (Iterator<int[]> it = removals.iterator(); it.hasNext() && left > 0; )
			{
				int[] r = it.next();
				if (r[0] == item && tick - r[2] <= MATCH_TICKS)
				{
					long used = Math.min(left, r[1]);
					taken += used;
					left -= used;
					r[1] -= used;
					if (r[1] <= 0)
					{
						it.remove();
					}
				}
			}
			if (taken > 0)
			{
				out.add(new int[]{item, (int) Math.min(Integer.MAX_VALUE, taken)});
				useIntent(item);
			}
		}
		gains.clear();
		removals.removeIf(r -> tick - r[2] >= MATCH_TICKS);
		intents.removeIf(i -> tick - i[1] > INTENT_TICKS);
		return out;
	}

	void clear()
	{
		intents.clear();
		removals.clear();
		gains.clear();
	}

	private boolean hasIntent(int itemId, int tick)
	{
		for (int[] i : intents)
		{
			if (i[0] == itemId && tick - i[1] <= INTENT_TICKS)
			{
				return true;
			}
		}
		return false;
	}

	private void useIntent(int itemId)
	{
		for (Iterator<int[]> it = intents.iterator(); it.hasNext(); )
		{
			if (it.next()[0] == itemId)
			{
				it.remove();
				return;
			}
		}
	}
}
