package com.gearbox;

import java.util.function.IntToLongFunction;
import net.runelite.api.gameval.ItemID;

final class ContainerValue
{
	private ContainerValue()
	{
	}

	static long of(int[][] items, IntToLongFunction price)
	{
		long ge = 0;
		for (int[] item : items)
		{
			final int id = item[0];
			final int qty = item[1];
			if (id <= 0 || qty == 0)
			{
				continue;
			}
			switch (id)
			{
				case ItemID.COINS:
					ge += qty;
					break;
				case ItemID.PLATINUM:
					ge += qty * 1000L;
					break;
				default:
					ge += price.applyAsLong(id) * qty;
					break;
			}
		}
		return ge;
	}
}
