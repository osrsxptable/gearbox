package com.gearbox;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/** Current slayer task, points, streak and the unlocks that decide slayer gear. Client thread only. */
final class SlayerInfo
{
	/** The task id the game uses for "kill a boss"; the boss itself is in a varbit. */
	static final int BOSS_TASK = 98;
	static final int KRYSTILIA = 7;
	static final int MORTIMER = 10;
	static final int TASK_LENGTH_MODIFIER = 2;
	static final Object[] UNLOCKS = {
		"slayer_helm", VarbitID.SLAYER_HELM_UNLOCKED,
		"slayer_ring", VarbitID.SLAYER_RING_UNLOCKED,
		"broad_ammo", VarbitID.SLAYER_AMMO_UNLOCKED,
		"superiors", VarbitID.SLAYER_UNLOCK_SUPERIORMOBS,
		"boss_tasks", VarbitID.SLAYER_UNLOCK_BOSSES,
	};
	static final int MAX_NAME = 64;

	private SlayerInfo()
	{
	}

	static Map<String, Object> read(Client client)
	{
		Map<String, Object> block = new LinkedHashMap<>();
		int amount = client.getVarpValue(VarPlayerID.SLAYER_COUNT);
		Map<String, Object> task = null;
		if (amount > 0)
		{
			task = new LinkedHashMap<>();
			int taskId = client.getVarpValue(VarPlayerID.SLAYER_TARGET);
			int bossId = taskId == BOSS_TASK ? client.getVarbitValue(VarbitID.SLAYER_TARGET_BOSSID) : 0;
			int areaId = client.getVarpValue(VarPlayerID.SLAYER_AREA);
			task.put("name", taskName(client, taskId, bossId));
			task.put("task_id", taskId);
			if (taskId == BOSS_TASK)
			{
				task.put("boss_id", bossId);
			}
			task.put("amount_left", amount);
			task.put("amount_start", amountStart(client));
			if (areaId > 0)
			{
				task.put("area", areaName(client, areaId));
				task.put("area_id", areaId);
			}
		}
		block.put("task", task);
		block.put("points", client.getVarbitValue(VarbitID.SLAYER_POINTS));
		int master = client.getVarbitValue(VarbitID.SLAYER_MASTER);
		block.put("master_raw", master);
		block.put("streak", streak(client, master));
		Map<String, Object> unlocks = new LinkedHashMap<>();
		for (int i = 0; i < UNLOCKS.length; i += 2)
		{
			unlocks.put((String) UNLOCKS[i], client.getVarbitValue((int) UNLOCKS[i + 1]) == 1);
		}
		block.put("unlocks", unlocks);
		return block;
	}

	/** The amount given, with a task-length modifier (modifier type 2) added or taken off, as the game shows it. */
	static int amountStart(Client client)
	{
		int start = client.getVarpValue(VarPlayerID.SLAYER_COUNT_ORIGINAL);
		if (client.getVarbitValue(VarbitID.SLAYER_MODIFIER_ID) == TASK_LENGTH_MODIFIER)
		{
			int value = client.getVarbitValue(VarbitID.SLAYER_MODIFIER_VALUE);
			start += client.getVarbitValue(VarbitID.SLAYER_MODIFIER_NEGATIVE) == 1 ? -value : value;
		}
		return start;
	}

	/** The streak the slayer helper shows: Krystilia and Mortimer keep their own. */
	static int streak(Client client, int master)
	{
		switch (master)
		{
			case KRYSTILIA:
				return client.getVarbitValue(VarbitID.SLAYER_WILDERNESS_TASKS_COMPLETED);
			case MORTIMER:
				return client.getVarpValue(VarPlayerID.SLAYER_MORTIMER_TASKS_COMPLETED);
			default:
				return client.getVarbitValue(VarbitID.SLAYER_TASKS_COMPLETED);
		}
	}

	/** The task's name from the game's slayer task table, or null when the table has no row for it. */
	static String taskName(Client client, int taskId, int bossId)
	{
		try
		{
			int row;
			if (taskId == BOSS_TASK)
			{
				List<Integer> rows = client.getDBRowsByValue(DBTableID.SlayerTaskSublist.ID,
					DBTableID.SlayerTaskSublist.COL_TASK_SUBTABLE_ID, 0, bossId);
				if (rows == null || rows.isEmpty())
				{
					return null;
				}
				row = (Integer) client.getDBTableField(rows.get(0), DBTableID.SlayerTaskSublist.COL_TASK, 0)[0];
			}
			else
			{
				List<Integer> rows = client.getDBRowsByValue(DBTableID.SlayerTask.ID, DBTableID.SlayerTask.COL_ID, 0, taskId);
				if (rows == null || rows.isEmpty())
				{
					return null;
				}
				row = rows.get(0);
			}
			return text(client.getDBTableField(row, DBTableID.SlayerTask.COL_NAME_UPPERCASE, 0));
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	static String areaName(Client client, int areaId)
	{
		try
		{
			List<Integer> rows = client.getDBRowsByValue(DBTableID.SlayerArea.ID, DBTableID.SlayerArea.COL_AREA_ID, 0, areaId);
			if (rows == null || rows.isEmpty())
			{
				return null;
			}
			return text(client.getDBTableField(rows.get(0), DBTableID.SlayerArea.COL_AREA_NAME_IN_HELPER, 0));
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	private static String text(Object[] field)
	{
		if (field == null || field.length == 0 || !(field[0] instanceof String))
		{
			return null;
		}
		String s = ((String) field[0]).trim();
		return s.isEmpty() ? null : s.length() > MAX_NAME ? s.substring(0, MAX_NAME) : s;
	}
}
