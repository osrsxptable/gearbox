package com.gearbox;

import java.util.Map;
import net.runelite.api.gameval.ItemID;

/**
 * Buys and sells at a coin shop, from the player's own inventory while the shop window is open: coins lost and one
 * item gained is a buy, coins gained and one item lost is a sell, and the coin change is the price. Anything else
 * (other currencies, several items in one change, eating or equipping with the shop open) is left out.
 */
final class StoreTracker
{
	private StoreTracker()
	{
	}

	/** A store_buy or store_sell event for one inventory change while a shop is open, or null. */
	static Map<String, Object> fromChange(Map<Integer, Long> delta)
	{
		long coins = delta.getOrDefault(ItemID.COINS, 0L);
		if (coins == 0)
		{
			return null;
		}
		int item = -1;
		long qty = 0;
		for (Map.Entry<Integer, Long> e : delta.entrySet())
		{
			if (e.getKey() == ItemID.COINS)
			{
				continue;
			}
			if (item != -1)
			{
				return null;
			}
			item = e.getKey();
			qty = e.getValue();
		}
		boolean buy = coins < 0 && qty > 0;
		boolean sell = coins > 0 && qty < 0;
		if (item <= 0 || !buy && !sell)
		{
			return null;
		}
		Map<String, Object> ev = GameEvents.of(buy ? "store_buy" : "store_sell");
		ev.put("item", item);
		ev.put("qty", Math.abs(qty));
		ev.put("qty_executed", Math.abs(qty));
		ev.put("gp_total", Math.abs(coins));
		return ev;
	}
}
