package com.gearbox;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.EquipmentInventorySlot;

/**
 * The player's saved gear setups, read from a setup plugin's own saved settings (one key per setup holding JSON).
 * Only item ids, quantities, the setup's name, its spellbook and its favourite mark are kept; notes, colours and
 * layouts are not read.
 */
final class SavedSetupsReader
{
	static final String GROUP = "inventorysetups";
	static final String PREFIX = "setupsV3_";
	static final int MAX_SETUPS = 50;
	static final int MAX_NAME = 50;
	private static final int MAX_INV = 28;
	private static final int MAX_POUCH = 6;

	private final Gson gson;
	/** Parsed setups by key, kept while the stored text is unchanged, so a minute's rebuild does not reparse. */
	private final Map<String, Object[]> cache = new HashMap<>();

	SavedSetupsReader(Gson gson)
	{
		this.gson = gson;
	}

	void clear()
	{
		cache.clear();
	}

	/** Null when there are no readable setups, so the block is absent. */
	Map<String, Object> block(Map<String, String> rawByKey)
	{
		List<Map<String, Object>> setups = new ArrayList<>();
		cache.keySet().retainAll(rawByKey.keySet());
		for (Map.Entry<String, String> e : rawByKey.entrySet())
		{
			Object[] hit = cache.get(e.getKey());
			Map<String, Object> setup;
			if (hit != null && e.getValue() != null && e.getValue().equals(hit[0]))
			{
				@SuppressWarnings("unchecked")
				Map<String, Object> cached = (Map<String, Object>) hit[1];
				setup = cached;
			}
			else
			{
				setup = parse(e.getValue());
				cache.put(e.getKey(), new Object[]{e.getValue(), setup});
			}
			if (setup != null)
			{
				setups.add(setup);
			}
		}
		if (setups.isEmpty())
		{
			return null;
		}
		// Favourites first, then by name, so the cut and the order stay the same between uploads.
		setups.sort((a, b) ->
		{
			int f = Boolean.compare(Boolean.TRUE.equals(b.get("favourite")), Boolean.TRUE.equals(a.get("favourite")));
			return f != 0 ? f : String.valueOf(a.get("name")).compareTo(String.valueOf(b.get("name")));
		});
		Map<String, Object> block = new LinkedHashMap<>();
		block.put("setup_count", setups.size());
		block.put("setups", new ArrayList<>(setups.subList(0, Math.min(MAX_SETUPS, setups.size()))));
		return block;
	}

	Map<String, Object> parse(String json)
	{
		if (json == null || json.isEmpty())
		{
			return null;
		}
		JsonObject o;
		try
		{
			o = gson.fromJson(json, JsonObject.class);
		}
		catch (JsonParseException | IllegalStateException | ClassCastException e)
		{
			return null;
		}
		if (o == null)
		{
			return null;
		}
		Map<String, Object> equipment = new LinkedHashMap<>();
		JsonArray eq = array(o, "eq");
		for (int i = 0; eq != null && i < eq.size(); i++)
		{
			int[] item = item(eq.get(i));
			EquipmentInventorySlot slot = slot(i);
			if (item != null && slot != null)
			{
				equipment.put(slot.name().toLowerCase(), SnapshotBuilder.item(item[0], item[1]));
			}
		}
		List<Map<String, Object>> inventory = items(array(o, "inv"), MAX_INV);
		if (equipment.isEmpty() && inventory.isEmpty())
		{
			return null;
		}
		Map<String, Object> setup = new LinkedHashMap<>();
		setup.put("name", name(string(o, "name")));
		JsonElement sb = o.get("sb");
		int book = sb != null && sb.isJsonPrimitive() && sb.getAsJsonPrimitive().isNumber() ? sb.getAsInt() : 0;
		setup.put("spellbook", AccountUnlocks.spellbook(book));
		JsonElement fv = o.get("fv");
		if (fv != null && fv.isJsonPrimitive() && fv.getAsJsonPrimitive().isBoolean() && fv.getAsBoolean())
		{
			setup.put("favourite", true);
		}
		setup.put("equipment", equipment);
		setup.put("inventory", inventory);
		putIfAny(setup, "rune_pouch", items(array(o, "rp"), MAX_POUCH));
		putIfAny(setup, "bolt_pouch", items(array(o, "bp"), MAX_POUCH));
		putIfAny(setup, "quiver", items(array(o, "qv"), 1));
		return setup;
	}

	private static void putIfAny(Map<String, Object> setup, String key, List<Map<String, Object>> items)
	{
		if (!items.isEmpty())
		{
			setup.put(key, items);
		}
	}

	private static EquipmentInventorySlot slot(int index)
	{
		for (EquipmentInventorySlot s : EquipmentInventorySlot.values())
		{
			if (s.getSlotIdx() == index)
			{
				return s;
			}
		}
		return null;
	}

	private static List<Map<String, Object>> items(JsonArray arr, int max)
	{
		List<Map<String, Object>> out = new ArrayList<>();
		for (int i = 0; arr != null && i < arr.size() && i < max; i++)
		{
			int[] item = item(arr.get(i));
			if (item != null)
			{
				out.add(SnapshotBuilder.item(item[0], item[1]));
			}
		}
		return out;
	}

	/** {id, qty} of one stored slot; null for an empty slot. A slot without a quantity holds one. */
	private static int[] item(JsonElement e)
	{
		if (e == null || !e.isJsonObject())
		{
			return null;
		}
		JsonObject o = e.getAsJsonObject();
		Integer id = number(o.get("id"));
		Integer q = number(o.get("q"));
		if (id == null || id <= 0)
		{
			return null;
		}
		return new int[]{id, q == null || q <= 0 ? 1 : q};
	}

	private static Integer number(JsonElement e)
	{
		try
		{
			return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsInt() : null;
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	private static JsonArray array(JsonObject o, String key)
	{
		JsonElement e = o.get(key);
		return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
	}

	private static String string(JsonObject o, String key)
	{
		JsonElement e = o.get(key);
		return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
	}

	/** The player's own label for the setup, trimmed to plain printable text. */
	static String name(String raw)
	{
		if (raw == null)
		{
			return "Setup";
		}
		String s = raw.replaceAll("<[^>]*>", "").replaceAll("[^\\p{L}\\p{N} .,'()&+:#/_-]", "").trim();
		if (s.length() > MAX_NAME)
		{
			s = s.substring(0, MAX_NAME).trim();
		}
		return s.isEmpty() ? "Setup" : s;
	}
}
