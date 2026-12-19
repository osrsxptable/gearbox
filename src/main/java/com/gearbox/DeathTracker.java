package com.gearbox;

import java.util.Map;
import java.util.function.IntToLongFunction;
import java.util.function.Supplier;

/**
 * Items lost on the player's own death: what was held when the player died against what is held right after the
 * respawn takes the items, so eating or dropping later in the window is not counted. A death that started a
 * gravestone sends no items, since they can be picked up again; a death that left nothing behind sends nothing.
 */
class DeathTracker
{
	static final int SETTLE_TICKS = 10;

	private int[][] before;
	private int graveBefore;
	private int ticks;
	private boolean changed;
	private int[][] lost;

	void died(int[][] held, int graveTimer)
	{
		before = held;
		graveBefore = graveTimer;
		ticks = SETTLE_TICKS;
		changed = false;
		lost = null;
	}

	boolean active()
	{
		return ticks > 0;
	}

	/** The inventory or worn items changed. */
	void containerChanged()
	{
		if (ticks > 0)
		{
			changed = true;
		}
	}

	/** Once a tick while active; the death event when the window ends, else null. */
	Map<String, Object> tick(Supplier<int[][]> held, int graveTimer, IntToLongFunction price)
	{
		if (ticks <= 0)
		{
			return null;
		}
		if (changed && lost == null)
		{
			// First tick after the respawn change: all of that tick's container updates have landed.
			lost = GameEvents.lost(before, held.get());
		}
		if (--ticks > 0)
		{
			return null;
		}
		int[][] gone = lost == null ? new int[0][] : lost;
		boolean gravestone = graveTimer > 0 && graveTimer > graveBefore;
		before = null;
		lost = null;
		return GameEvents.death(gone, price, gravestone);
	}

	void reset()
	{
		before = null;
		lost = null;
		ticks = 0;
		changed = false;
	}
}
