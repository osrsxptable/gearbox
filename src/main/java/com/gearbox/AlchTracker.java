package com.gearbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * High and low alchemy casts: the Cast click names the spell and the item, and the next Magic XP rise within a few
 * ticks confirms it. Coins per cast come from the game's own item value. Casts of the same item and spell are summed
 * until {@link #drain()} so a long alching session sends one event a minute, not one per cast.
 */
final class AlchTracker
{
	static final int MAX_PENDING_TICKS = 5;

	private int pendingItem = -1;
	private int pendingGp;
	private String pendingSpell;
	private int pendingTick = -1;
	private int lastMagicXp = -1;
	private final Map<String, long[]> casts = new LinkedHashMap<>();

	/** "high", "low" or null for the option and target of a menu click. */
	static String spell(String option, String target)
	{
		if (option == null || !option.startsWith("Cast"))
		{
			return null;
		}
		String all = option + " " + (target == null ? "" : target);
		if (all.contains("High Level Alchemy"))
		{
			return "high";
		}
		if (all.contains("Low Level Alchemy"))
		{
			return "low";
		}
		return null;
	}

	/** Coins a cast gives from the item's store value. */
	static int coins(String spell, int storePrice, int haPrice)
	{
		return "high".equals(spell) ? haPrice : (int) (storePrice * 0.4);
	}

	void baseline(int magicXp)
	{
		lastMagicXp = magicXp;
	}

	void prepare(int itemId, String spell, int gp, int tick)
	{
		if (itemId <= 0 || gp < 0 || spell == null)
		{
			return;
		}
		pendingItem = itemId;
		pendingSpell = spell;
		pendingGp = gp;
		pendingTick = tick;
	}

	/** True when this XP change confirmed a cast. */
	boolean magicXp(int xp, int tick)
	{
		int before = lastMagicXp;
		lastMagicXp = xp;
		if (pendingItem <= 0 || before < 0 || before >= xp || tick < pendingTick || tick - pendingTick > MAX_PENDING_TICKS)
		{
			return false;
		}
		casts.computeIfAbsent(pendingItem + ":" + pendingSpell, k -> new long[]{0, 0})[0]++;
		casts.get(pendingItem + ":" + pendingSpell)[1] += pendingGp;
		pendingItem = -1;
		return true;
	}

	/** One alch event per item and spell since the last drain. */
	List<Map<String, Object>> drain()
	{
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map.Entry<String, long[]> e : casts.entrySet())
		{
			String[] key = e.getKey().split(":");
			Map<String, Object> ev = GameEvents.of("alch");
			ev.put("item", Integer.parseInt(key[0]));
			ev.put("qty", e.getValue()[0]);
			ev.put("spell", key[1]);
			ev.put("gp", e.getValue()[1]);
			out.add(ev);
		}
		casts.clear();
		return out;
	}

	void reset()
	{
		pendingItem = -1;
		lastMagicXp = -1;
		casts.clear();
	}
}
