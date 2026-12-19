package com.gearbox;

import java.util.function.IntPredicate;
import net.runelite.api.Item;

final class ItemReader
{
	private ItemReader()
	{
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
}
