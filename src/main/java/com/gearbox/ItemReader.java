package com.gearbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import net.runelite.api.Item;

final class ItemReader
{
	private ItemReader()
	{
	}

	static int[][] read(Item[] contents, IntPredicate placeholder)
	{
		List<int[]> items = new ArrayList<>();
		if (contents == null)
		{
			return new int[0][];
		}
		for (Item item : contents)
		{
			if (isValid(item, placeholder))
			{
				items.add(new int[]{item.getId(), item.getQuantity()});
			}
		}
		return items.toArray(new int[0][]);
	}

	static boolean isValid(Item item, IntPredicate placeholder)
	{
		if (item == null)
		{
			return false;
		}
		final int id = item.getId();
		final int quantity = item.getQuantity();
		return id > 0 && quantity > 0 && !placeholder.test(id);
	}
	/** Total quantity per item id. */
	static Map<Integer, Long> counts(int[][] items)
	{
		Map<Integer, Long> out = new LinkedHashMap<>();
		for (int[] it : items)
		{
			out.merge(it[0], (long) it[1], Long::sum);
		}
		return out;
	}

	/** after minus before, per item id, zero changes left out. */
	static Map<Integer, Long> delta(Map<Integer, Long> before, Map<Integer, Long> after)
	{
		Map<Integer, Long> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Long> e : after.entrySet())
		{
			out.put(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0L));
		}
		for (Map.Entry<Integer, Long> e : before.entrySet())
		{
			out.putIfAbsent(e.getKey(), -e.getValue());
		}
		out.values().removeIf(v -> v == 0);
		return out;
	}
}
