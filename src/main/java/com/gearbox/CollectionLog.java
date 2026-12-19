package com.gearbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

class CollectionLog
{
	static final int DRAW_SCRIPT = 4100;
	static final int SETUP_SCRIPT = 7797;
	static final int MAX_ITEMS = 4096;

	private final TreeSet<Integer> obtained = new TreeSet<>();
	private long verifiedAtMs;
	private int verifiedCount = -1;
	private int verifiedTotal;

	void reset()
	{
		obtained.clear();
		verifiedAtMs = 0;
		verifiedCount = -1;
		verifiedTotal = 0;
	}

	boolean slot(boolean otherPlayersLog, Object[] args)
	{
		if (otherPlayersLog || args == null || args.length < 3 || !(args[1] instanceof Integer) || !(args[2] instanceof Integer))
		{
			return false;
		}
		int id = (Integer) args[1];
		int qty = (Integer) args[2];
		if (id <= 0 || qty <= 0 || obtained.size() >= MAX_ITEMS && !obtained.contains(id))
		{
			return false;
		}
		return obtained.add(id);
	}

	boolean seen()
	{
		return !obtained.isEmpty();
	}

	Map<String, Object> block(boolean otherPlayersLog, int gameCount, int gameTotal, long nowMs)
	{
		if (!otherPlayersLog)
		{
			boolean counted = gameTotal > 0 && gameCount > 0 && gameCount <= gameTotal && obtained.size() == gameCount;
			if (!counted)
			{
				verifiedCount = -1;
			}
			else if (verifiedCount != gameCount || verifiedTotal != gameTotal)
			{
				verifiedCount = gameCount;
				verifiedTotal = gameTotal;
				verifiedAtMs = nowMs;
			}
		}
		boolean complete = verifiedCount >= 0;
		List<Integer> ids = new ArrayList<>(obtained);
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("synced", true);
		m.put("scan_status", complete ? "count_verified" : "observed");
		m.put("obtained_count", ids.size());
		m.put("obtained_item_ids", ids);
		if (complete)
		{
			m.put("complete", true);
			m.put("game_obtained_count", verifiedCount);
			m.put("game_total_count", verifiedTotal);
			m.put("verified_at_ms", verifiedAtMs);
		}
		return m;
	}
}
