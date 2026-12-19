package com.gearbox;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Kill counts and personal bests the client already stores for the logged-in profile (whole kills and seconds).
 * Gearbox only reads them.
 */
final class BossRecords
{
	static final String KC_GROUP = "killcount";
	static final String PB_GROUP = "personalbest";
	static final int MAX_ENTRIES = 300;
	/** Activity names as the client stores them: lower case, from the game's own kill count messages. */
	private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9 .,'():&+-]{0,63}$");
	/** A kill count message raises a count by one, rarely by a few (several chests at once). */
	static final int MAX_STEP = 10;

	private BossRecords()
	{
	}

	static boolean validName(String name)
	{
		return name != null && NAME.matcher(name).matches();
	}

	/**
	 * Name to {kc, pb}; either part is left out when unknown. Null when nothing is stored, so the block is absent.
	 *
	 * @param kcKeys the profile's keys in the kill count group
	 * @param kc     stored value for a kill count key
	 * @param pbKeys the profile's keys in the personal best group
	 * @param pb     stored value for a personal best key
	 */
	static Map<String, Object> block(List<String> kcKeys, Function<String, String> kc, List<String> pbKeys,
		Function<String, String> pb)
	{
		TreeMap<String, Map<String, Object>> out = new TreeMap<>();
		for (String key : kcKeys)
		{
			Integer n = parseInt(kc.apply(key));
			if (validName(key) && n != null && n > 0 && room(out, key))
			{
				out.computeIfAbsent(key, k -> new TreeMap<>()).put("kc", n);
			}
		}
		for (String key : pbKeys)
		{
			Double s = parseDouble(pb.apply(key));
			if (validName(key) && s != null && s > 0 && room(out, key))
			{
				out.computeIfAbsent(key, k -> new TreeMap<>()).put("pb", Math.round(s * 100) / 100.0);
			}
		}
		return out.isEmpty() ? null : new TreeMap<String, Object>(out);
	}

	private static boolean room(Map<String, ?> out, String key)
	{
		return out.size() < MAX_ENTRIES || out.containsKey(key);
	}

	/**
	 * A "kc" event when a stored kill count rose by a small step right after a game chat message, which is how
	 * the client records a kill. Opening the boss log or the adventure log rewrites many counts at once with no
	 * such message, and gives no event.
	 */
	static Map<String, Object> kcEvent(String key, String oldValue, String newValue, boolean afterChatMessage)
	{
		if (!afterChatMessage || !validName(key) || key.contains("streak") || key.contains("losses"))
		{
			// Streaks and losses are counts, not kills.
			return null;
		}
		Integer now = parseInt(newValue);
		Integer before = oldValue == null ? Integer.valueOf(0) : parseInt(oldValue);
		if (now == null || before == null || now <= before || now - before > MAX_STEP && oldValue != null)
		{
			return null;
		}
		Map<String, Object> ev = GameEvents.of("kc");
		ev.put("name", key);
		ev.put("kc", now);
		return ev;
	}

	static String normal(String key)
	{
		return key == null ? null : key.toLowerCase(Locale.ROOT);
	}

	static Integer parseInt(String s)
	{
		try
		{
			return s == null ? null : Integer.valueOf(s.trim());
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	static Double parseDouble(String s)
	{
		try
		{
			double d = s == null ? Double.NaN : Double.parseDouble(s.trim());
			return Double.isNaN(d) || Double.isInfinite(d) ? null : d;
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}
}
