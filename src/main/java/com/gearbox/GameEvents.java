package com.gearbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntToLongFunction;
import java.util.regex.Pattern;

class GameEvents
{
	private static final Pattern LABEL = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 .,'():_-]{0,119}$");

	static Map<String, Object> stamp(Map<String, Object> ev, String accountHash, long nowMs)
	{
		return stamp(ev, accountHash, null, nowMs);
	}

	/** Stamps an event with its account and game mode (the snapshot's profile_type), so it rides only with that mode. */
	static Map<String, Object> stamp(Map<String, Object> ev, String accountHash, String profileType, long nowMs)
	{
		ev.put("ts", nowMs);
		ev.put("event_id", UUID.randomUUID().toString().replace("-", ""));
		ev.put("account_hash", accountHash);
		if (profileType != null)
		{
			ev.put("profile_type", profileType);
		}
		return ev;
	}

	static Map<String, Object> of(String type)
	{
		Map<String, Object> ev = new LinkedHashMap<>();
		ev.put("type", type);
		return ev;
	}

	static Map<String, Object> loot(String recordType, String sourceName, int[][] items, IntToLongFunction price)
	{
		Map<String, Object> ev = of("loot");
		String type = "NPC".equals(recordType) ? "npc" : "PLAYER".equals(recordType) ? "player" : "event";
		if (!"player".equals(type) && sourceName != null && LABEL.matcher(sourceName).matches())
		{
			ev.put("source_name", sourceName);
		}
		ev.put("source_type", type);
		ev.put("items", SnapshotBuilder.itemList(items));
		ev.put("value", ContainerValue.of(items, price));
		return ev;
	}

	static int[][] lost(int[][] before, int[][] after)
	{
		Map<Integer, Long> left = new LinkedHashMap<>();
		for (int[] it : before)
		{
			left.merge(it[0], (long) it[1], Long::sum);
		}
		for (int[] it : after)
		{
			left.merge(it[0], (long) -it[1], Long::sum);
		}
		List<int[]> out = new ArrayList<>();
		for (Map.Entry<Integer, Long> e : left.entrySet())
		{
			if (e.getValue() > 0)
			{
				out.add(new int[]{e.getKey(), (int) Math.min(Integer.MAX_VALUE, e.getValue())});
			}
		}
		return out.toArray(new int[0][]);
	}

	static Map<String, Object> death(int[][] lost, IntToLongFunction price)
	{
		Map<String, Object> ev = of("death");
		ev.put("items_lost", SnapshotBuilder.itemList(lost));
		ev.put("value", ContainerValue.of(lost, price));
		return ev;
	}

	/**
	 * Null for a death that left nothing behind. With a gravestone the items can be picked up again, so none are
	 * listed as lost and the event only says a gravestone holds them.
	 */
	static Map<String, Object> death(int[][] lost, IntToLongFunction price, boolean gravestone)
	{
		if (lost.length == 0)
		{
			return null;
		}
		if (!gravestone)
		{
			return death(lost, price);
		}
		Map<String, Object> ev = death(new int[0][], price);
		ev.put("gravestone", true);
		return ev;
	}

	static Map<String, Object> logout(long sessionMs, String reason)
	{
		Map<String, Object> ev = of("logout");
		ev.put("session_ms", Math.max(0, sessionMs));
		ev.put("reason", reason);
		return ev;
	}

	static Map<String, Object> xpGain(String[] skills, int[] start, int[] end)
	{
		List<Map<String, Object>> gains = new ArrayList<>();
		long total = 0;
		for (int i = 0; i < skills.length; i++)
		{
			int gained = end[i] - start[i];
			if (gained > 0)
			{
				Map<String, Object> g = new LinkedHashMap<>();
				g.put("skill", skills[i]);
				g.put("xp", gained);
				gains.add(g);
				total += gained;
			}
		}
		if (gains.isEmpty())
		{
			return null;
		}
		Map<String, Object> ev = of("xp_gain");
		ev.put("gains", gains);
		ev.put("total", total);
		return ev;
	}
	static Map<String, Object> worldHop(int from, int to)
	{
		if (from <= 0 || to <= 0 || from == to)
		{
			return null;
		}
		Map<String, Object> ev = of("world_hop");
		ev.put("from", from);
		ev.put("to", to);
		return ev;
	}

	static Map<String, Object> move(String type, int item, int qty)
	{
		Map<String, Object> ev = of(type);
		ev.put("item", item);
		ev.put("qty", qty);
		return ev;
	}
}
