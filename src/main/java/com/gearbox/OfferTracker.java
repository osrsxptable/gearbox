package com.gearbox;

import java.util.LinkedHashMap;
import java.util.Map;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;

class OfferTracker
{
	static final int SLOTS = 8;

	private final long[][] saved = new long[SLOTS][];

	void reset()
	{
		for (int i = 0; i < SLOTS; i++)
		{
			saved[i] = null;
		}
	}

	static boolean buySide(GrandExchangeOfferState state)
	{
		return state == GrandExchangeOfferState.BUYING || state == GrandExchangeOfferState.BOUGHT
			|| state == GrandExchangeOfferState.CANCELLED_BUY;
	}

	Map<String, Object> changed(int slot, GrandExchangeOffer offer)
	{
		if (slot < 0 || slot >= SLOTS || offer == null)
		{
			return null;
		}
		GrandExchangeOfferState state = offer.getState();
		long[] before = saved[slot];
		if (state == null || state == GrandExchangeOfferState.EMPTY)
		{
			saved[slot] = null;
			return null;
		}
		long[] now = {offer.getItemId(), offer.getPrice(), offer.getTotalQuantity(), offer.getQuantitySold(), offer.getSpent()};
		saved[slot] = now;
		if (before == null || before[0] != now[0] || before[1] != now[1] || before[2] != now[2])
		{
			return null;
		}
		long qty = now[3] - before[3];
		long gp = now[4] - before[4];
		if (qty <= 0 || gp < 0)
		{
			return null;
		}
		boolean buy = buySide(state);
		Map<String, Object> ev = new LinkedHashMap<>();
		ev.put("type", buy ? "ge_buy" : "ge_sell");
		ev.put("item", offer.getItemId());
		ev.put("qty", qty);
		ev.put("qty_total", offer.getTotalQuantity());
		ev.put("price", offer.getPrice());
		ev.put("gp", gp);
		ev.put("slot", slot);
		ev.put("state", state.name());
		ev.put("side", buy ? "buy" : "sell");
		return ev;
	}

	static Map<String, Object> offerRow(int slot, GrandExchangeOffer o)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("slot", slot);
		m.put("item_id", o.getItemId());
		m.put("state", o.getState().name());
		m.put("total_qty", o.getTotalQuantity());
		m.put("transferred_qty", o.getQuantitySold());
		m.put("price_per_item", o.getPrice());
		m.put("spent", o.getSpent());
		return m;
	}
}
