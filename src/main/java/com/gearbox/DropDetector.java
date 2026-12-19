package com.gearbox;

import java.util.ArrayList;
import java.util.List;

/**
 * Own drops only: a Drop click on an inventory slot, the item leaving that slot, and a pile of the same item
 * owned by this player appearing on the player's own tile within a few ticks. Loot on the floor also counts as
 * owned by this player, so the click is required.
 */
final class DropDetector
{
	static final int WINDOW = 4;
	private static final int MAX_INTENTS = 28;
	private static final int MAX_CANDIDATES = 56;
	private final List<Intent> intents = new ArrayList<>();
	private final List<Candidate> candidates = new ArrayList<>();

	void clicked(int slot, int itemId, int quantity, int tick)
	{
		for (Intent i : intents)
		{
			if (i.slot == slot)
			{
				return;
			}
		}
		if (intents.size() < MAX_INTENTS)
		{
			intents.add(new Intent(slot, itemId, quantity, tick));
		}
	}

	void inventory(int slot, int itemId, int quantity)
	{
		for (Intent intent : intents)
		{
			if (intent.slot == slot)
			{
				intent.lost = itemId == intent.itemId ? Math.max(0, intent.quantity - quantity) : intent.quantity;
			}
		}
	}

	/** A self-owned pile on the player's tile gained {@code quantity}. */
	void ground(int itemId, int quantity, int tick)
	{
		if (quantity <= 0 || candidates.size() >= MAX_CANDIDATES)
		{
			return;
		}
		for (Intent i : intents)
		{
			if (i.itemId == itemId && tick - i.tick <= WINDOW)
			{
				candidates.add(new Candidate(itemId, quantity, tick));
				return;
			}
		}
	}

	/** Confirmed drops as {item, qty}. */
	List<int[]> confirm(int tick)
	{
		List<int[]> confirmed = new ArrayList<>();
		intents.removeIf(i -> tick - i.tick > WINDOW);
		candidates.removeIf(c -> tick - c.tick > WINDOW);
		for (Intent intent : new ArrayList<>(intents))
		{
			if (intent.lost <= 0)
			{
				continue;
			}
			Candidate match = null;
			for (Candidate c : candidates)
			{
				if (c.itemId == intent.itemId && c.quantity == intent.lost && c.tick >= intent.tick)
				{
					match = c;
					break;
				}
			}
			if (match != null)
			{
				confirmed.add(new int[]{match.itemId, match.quantity});
				candidates.remove(match);
				intents.remove(intent);
			}
		}
		return confirmed;
	}

	void clear()
	{
		intents.clear();
		candidates.clear();
	}

	private static final class Intent
	{
		final int slot;
		final int itemId;
		final int quantity;
		final int tick;
		int lost;

		Intent(int slot, int itemId, int quantity, int tick)
		{
			this.slot = slot;
			this.itemId = itemId;
			this.quantity = quantity;
			this.tick = tick;
		}
	}

	private static final class Candidate
	{
		final int itemId;
		final int quantity;
		final int tick;

		Candidate(int itemId, int quantity, int tick)
		{
			this.itemId = itemId;
			this.quantity = quantity;
			this.tick = tick;
		}
	}
}
