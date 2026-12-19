package com.gearbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Asks a storage-tracking plugin, when one is installed and on, for the storages it tracks, through the plugin
 * message it publishes for other plugins ("storages-request" answered by "storages-response", version 1). No code
 * of that plugin is used; without it nothing comes back and the block is absent.
 */
final class StorageBridge
{
	static final String NAMESPACE = "dudewheresmystuff";
	static final String REQUEST = "storages-request";
	static final String RESPONSE = "storages-response";
	static final String SOURCE = "Gearbox";
	static final String PROVIDER = "Dude, Where's My Stuff?";
	/** About a minute between requests, the snapshot's own pace. */
	static final int REQUEST_TICKS = 100;
	static final int MAX_STORAGES = 400;
	static final int MAX_ITEMS = 2500;
	static final int MAX_NAME = 60;

	/** Carried things Gearbox already sends itself, or that are not storage. */
	private static final Set<String> CARRYABLE_SKIP = new HashSet<>(Arrays.asList("Inventory", "Equipment",
		"Looting Bag", "Rune Pouch", "Dizana's Quiver"));
	private static final Set<String> WORLD_KEEP = new HashSet<>(Arrays.asList("Tool Leprechaun", "Potion Storage"));

	private int nextRequestTick = -1;
	private String requestedProfile;
	private Map<String, Object> block;

	void reset()
	{
		nextRequestTick = -1;
		requestedProfile = null;
		block = null;
	}

	/** True when a request should go out now; the caller posts it. */
	boolean due(int tick, String profile)
	{
		if (profile == null)
		{
			return false;
		}
		if (!profile.equals(requestedProfile))
		{
			block = null;
		}
		if (nextRequestTick >= 0 && tick < nextRequestTick && profile.equals(requestedProfile))
		{
			return false;
		}
		nextRequestTick = tick + REQUEST_TICKS;
		requestedProfile = profile;
		return true;
	}

	static Map<String, Object> requestData()
	{
		return Collections.singletonMap("source", SOURCE);
	}

	/** Reads a reply meant for us, for the profile we asked about. True when the stored block changed. */
	boolean response(String namespace, String name, Map<String, Object> data, String profile, long nowMs)
	{
		if (!NAMESPACE.equals(namespace) || !RESPONSE.equals(name) || data == null || requestedProfile == null
			|| !requestedProfile.equals(profile) || !SOURCE.equals(data.get("target"))
			|| !PROVIDER.equals(data.get("source")) || !Integer.valueOf(1).equals(data.get("version")))
		{
			return false;
		}
		List<Map<String, Object>> storages = parse(data.get("storages"));
		if (storages == null)
		{
			return false;
		}
		// The other plugin moves its own update times without any item changing, so only the contents count.
		boolean changed = block == null ? !storages.isEmpty() : !contents(block.get("storages")).equals(contents(storages));
		if (!changed)
		{
			// Same storages: keep the old block and its time, so an unchanged snapshot is not sent again.
			return false;
		}
		block = null;
		if (!storages.isEmpty())
		{
			block = new LinkedHashMap<>();
			block.put("source", "storage_plugin");
			block.put("observed_at", nowMs / 1000L);
			block.put("storages", storages);
		}
		return true;
	}

	/** Category, name and items of each storage, without the update time. */
	static List<Object> contents(Object storages)
	{
		List<Object> out = new ArrayList<>();
		for (Object o : (List<?>) storages)
		{
			Map<?, ?> s = (Map<?, ?>) o;
			out.add(Arrays.asList(s.get("category"), s.get("name"), s.get("items")));
		}
		return out;
	}

	Map<String, Object> block()
	{
		return block;
	}

	static boolean wanted(String category, String name)
	{
		switch (category)
		{
			case "stash":
			case "death":
				return true;
			case "carryable":
				return !CARRYABLE_SKIP.contains(name);
			case "world":
				return WORLD_KEEP.contains(name);
			default:
				return false;
		}
	}

	/** Null when the reply is not in the version 1 shape; otherwise the kept storages, bounded. */
	static List<Map<String, Object>> parse(Object payload)
	{
		if (!(payload instanceof List))
		{
			return null;
		}
		List<Map<String, Object>> out = new ArrayList<>();
		int itemCount = 0;
		for (Object entry : (List<?>) payload)
		{
			if (!(entry instanceof Map))
			{
				return null;
			}
			Map<?, ?> s = (Map<?, ?>) entry;
			Object category = s.get("category");
			Object name = s.get("name");
			Object items = s.get("items");
			if (!(category instanceof String) || !(name instanceof String) || !(items instanceof List))
			{
				return null;
			}
			if (!wanted((String) category, (String) name) || out.size() >= MAX_STORAGES)
			{
				continue;
			}
			List<Map<String, Object>> kept = new ArrayList<>();
			for (Object it : (List<?>) items)
			{
				if (!(it instanceof Map))
				{
					return null;
				}
				Object id = ((Map<?, ?>) it).get("id");
				Object qty = ((Map<?, ?>) it).get("quantity");
				if (!(id instanceof Number) || !(qty instanceof Number))
				{
					return null;
				}
				long q = ((Number) qty).longValue();
				if (((Number) id).intValue() > 0 && q > 0 && itemCount < MAX_ITEMS)
				{
					kept.add(SnapshotBuilder.item(((Number) id).intValue(), (int) Math.min(Integer.MAX_VALUE, q)));
					itemCount++;
				}
			}
			if (kept.isEmpty())
			{
				continue;
			}
			Map<String, Object> storage = new LinkedHashMap<>();
			storage.put("category", category);
			storage.put("name", label((String) name));
			Object updated = s.get("lastUpdated");
			if (updated instanceof Number && ((Number) updated).longValue() > 0)
			{
				storage.put("updated_at", ((Number) updated).longValue() / 1000L);
			}
			storage.put("items", kept);
			out.add(storage);
		}
		return out;
	}

	static String label(String raw)
	{
		String s = raw.replaceAll("<[^>]*>", "").replaceAll("[^A-Za-z0-9 .,'()&:/+-]", "").trim();
		return s.length() > MAX_NAME ? s.substring(0, MAX_NAME).trim() : s;
	}
}
