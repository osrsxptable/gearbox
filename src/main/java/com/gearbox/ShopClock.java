package com.gearbox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A countdown to an open shop's next stock change, learned only from what the game shows: the shop's stock
 * container changing on ticks when the player's own inventory did not change (so the player's own buys and sells
 * are not counted). A shop moves each item one step toward its normal stock every fixed number of ticks, so those
 * ticks fall on a regular grid; other players' buys fall off it. Local only; it sends nothing.
 */
final class ShopClock
{
	static final int MIN_PERIOD = 5;
	static final int MAX_PERIOD = 1000;
	static final int MIN_HITS = 3;
	static final int KEEP = 20;
	/** The player's own trade can reach the inventory a tick before or after the shop's stock. */
	static final int OWN_WINDOW = 1;

	private boolean open;
	private Integer shopId;
	private Map<Integer, Integer> stock;
	/** Per shop: item id to the ticks its stock changed with no own trade near. Kept until a hop or logout. */
	private final Map<Integer, Map<Integer, ArrayDeque<Integer>>> seen = new HashMap<>();
	/** Per shop: every such tick, any item, for a shop-wide guess before any one item has enough. */
	private final Map<Integer, ArrayDeque<Integer>> seenAny = new HashMap<>();
	/** The fitted {period, anchor} for each list above. */
	private final Map<ArrayDeque<Integer>, int[]> fits = new IdentityHashMap<>();
	/** Lists with a tick added since their last fit; a few are refitted each game tick, the shop-wide one first. */
	private final Set<ArrayDeque<Integer>> dirty = new LinkedHashSet<>();
	/** Item lists refitted per game tick on top of the shop-wide list, so a big restock never stalls a frame. */
	static final int ITEM_FITS_PER_TICK = 3;
	/** Fits done in the last game tick, for the cost check. */
	int fitsLastTick;
	private final List<int[]> pending = new ArrayList<>();
	private final ArrayDeque<Integer> ownTicks = new ArrayDeque<>();

	void opened()
	{
		open = true;
		shopId = null;
		stock = null;
		pending.clear();
	}

	void closed()
	{
		open = false;
		shopId = null;
		stock = null;
		pending.clear();
	}

	/** World hop or logout: the world's tick grid is a different one. */
	void clear()
	{
		closed();
		seen.clear();
		seenAny.clear();
		fits.clear();
		dirty.clear();
		ownTicks.clear();
	}

	boolean isOpen()
	{
		return open;
	}

	void inventoryChanged(int tick)
	{
		ownTicks.addLast(tick);
		while (ownTicks.size() > 10)
		{
			ownTicks.removeFirst();
		}
	}

	/**
	 * A container changed while the shop is open. The first one other than the player's own is taken as the shop's
	 * stock; its first contents are the starting point, not a change.
	 */
	void containerChanged(int containerId, int[][] items, int tick)
	{
		if (!open)
		{
			return;
		}
		if (shopId == null)
		{
			shopId = containerId;
			stock = counts(items);
			return;
		}
		if (containerId != shopId)
		{
			return;
		}
		Map<Integer, Integer> now = counts(items);
		// An item at 0 is not in the container, so a missing item counts as 0.
		Set<Integer> ids = new HashSet<>(now.keySet());
		ids.addAll(stock.keySet());
		for (int id : ids)
		{
			if (!now.getOrDefault(id, 0).equals(stock.getOrDefault(id, 0)))
			{
				pending.add(new int[]{id, tick});
			}
		}
		stock = now;
	}

	private static Map<Integer, Integer> counts(int[][] items)
	{
		Map<Integer, Integer> out = new HashMap<>();
		for (Map.Entry<Integer, Long> e : ItemReader.counts(items).entrySet())
		{
			out.put(e.getKey(), (int) Math.min(Integer.MAX_VALUE, e.getValue()));
		}
		return out;
	}

	/** Once a tick: a stock change is kept once it is clear no own trade came with it. */
	void tick(int tick)
	{
		if (shopId == null)
		{
			return;
		}
		pending.removeIf(p ->
		{
			if (tick < p[1] + OWN_WINDOW + 1)
			{
				return false;
			}
			if (!ownNear(p[1]))
			{
				keep(seen.computeIfAbsent(shopId, k -> new HashMap<>()).computeIfAbsent(p[0], k -> new ArrayDeque<>()), p[1]);
				keep(seenAny.computeIfAbsent(shopId, k -> new ArrayDeque<>()), p[1]);
			}
			return true;
		});
		refit();
	}

	/** At most one shop-wide fit and ITEM_FITS_PER_TICK item fits per game tick. */
	private void refit()
	{
		fitsLastTick = 0;
		ArrayDeque<Integer> any = seenAny.get(shopId);
		if (any != null && dirty.remove(any))
		{
			fits.put(any, grid(new ArrayList<>(any)));
			fitsLastTick++;
		}
		int done = 0;
		for (Iterator<ArrayDeque<Integer>> it = dirty.iterator(); it.hasNext() && done < ITEM_FITS_PER_TICK; done++)
		{
			ArrayDeque<Integer> ticks = it.next();
			it.remove();
			fits.put(ticks, grid(new ArrayList<>(ticks)));
			fitsLastTick++;
		}
	}

	private boolean ownNear(int tick)
	{
		for (int t : ownTicks)
		{
			if (Math.abs(t - tick) <= OWN_WINDOW)
			{
				return true;
			}
		}
		return false;
	}

	private void keep(ArrayDeque<Integer> ticks, int tick)
	{
		if (!ticks.isEmpty() && ticks.peekLast() == tick)
		{
			return;
		}
		ticks.addLast(tick);
		while (ticks.size() > KEEP)
		{
			ticks.removeFirst();
		}
		dirty.add(ticks);
	}

	/** {ticks to the next change, period}; null while not enough changes have been seen. */
	int[] next(int now)
	{
		if (shopId == null)
		{
			return null;
		}
		int[] best = null;
		Map<Integer, ArrayDeque<Integer>> items = seen.getOrDefault(shopId, new HashMap<>());
		for (ArrayDeque<Integer> ticks : items.values())
		{
			int[] grid = fits.get(ticks);
			if (grid != null)
			{
				int left = left(grid, now);
				if (best == null || left < best[0])
				{
					best = new int[]{left, grid[0]};
				}
			}
		}
		if (best == null)
		{
			ArrayDeque<Integer> any = seenAny.get(shopId);
			int[] grid = any == null ? null : fits.get(any);
			best = grid == null ? null : new int[]{left(grid, now), grid[0]};
		}
		return best;
	}

	/** Stock changes seen at this shop so far, for the "learning" line. */
	int changesSeen()
	{
		ArrayDeque<Integer> any = shopId == null ? null : seenAny.get(shopId);
		return any == null ? 0 : any.size();
	}

	private static int left(int[] grid, int now)
	{
		int period = grid[0];
		int since = Math.floorMod(now - grid[1], period);
		return since == 0 ? period : period - since;
	}

	/**
	 * {period, anchor}: the longest period on whose grid at least MIN_HITS and 60% of the ticks fall, and the
	 * latest tick on that grid. Null when no period fits.
	 */
	static int[] grid(List<Integer> ticks)
	{
		int n = ticks.size();
		int need = Math.max(MIN_HITS, (int) Math.ceil(n * 0.6));
		if (n < need)
		{
			return null;
		}
		int[] t = new int[n];
		for (int i = 0; i < n; i++)
		{
			t[i] = ticks.get(i);
		}
		// Two ticks on one grid differ by a multiple of its period, so only divisors of the gaps can fit.
		boolean[] candidate = new boolean[MAX_PERIOD + 1];
		for (int i = 0; i < n; i++)
		{
			for (int j = i + 1; j < n; j++)
			{
				int d = Math.abs(t[j] - t[i]);
				for (int k = 1; k * k <= d; k++)
				{
					if (d % k == 0)
					{
						mark(candidate, k);
						mark(candidate, d / k);
					}
				}
			}
		}
		int[] residue = new int[n];
		for (int p = MAX_PERIOD; p >= MIN_PERIOD; p--)
		{
			if (!candidate[p])
			{
				continue;
			}
			for (int i = 0; i < n; i++)
			{
				residue[i] = Math.floorMod(t[i], p);
			}
			for (int i = 0; i < n; i++)
			{
				int count = 0;
				int latest = t[i];
				for (int j = 0; j < n; j++)
				{
					if (residue[j] == residue[i])
					{
						count++;
						latest = Math.max(latest, t[j]);
					}
				}
				if (count >= need)
				{
					return new int[]{p, latest};
				}
			}
		}
		return null;
	}

	private static void mark(boolean[] candidate, int p)
	{
		if (p >= MIN_PERIOD && p <= MAX_PERIOD)
		{
			candidate[p] = true;
		}
	}

	static String text(int ticks)
	{
		long s = (long) Math.ceil(ticks * 0.6);
		return s >= 60 ? s / 60 + "m " + s % 60 + "s" : s + "s";
	}
}
