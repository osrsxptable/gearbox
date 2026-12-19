package com.gearbox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What the "Sync status" box shows: which parts of the account have been read, the first thing the player can open
 * to fill a gap, and when the last upload was accepted. Local only; it sends nothing.
 */
final class SyncStatus
{
	static final String READ = "Read";
	static final String MISSING = "Missing";
	static final String OPTIONAL = "Not seen";

	/** Snapshot key, row label, next-step hint, and whether every account has it. */
	static final Object[][] PARTS = {
		{"bank", "Bank", "Open your bank once.", true},
		{"collection_log", "Collection log", "Open your collection log.", true},
		{"poh_costume_room", "House costume room", "Open a costume room storage in your house.", false},
		{"group_storage", "Group storage", "Open your group storage.", false},
	};

	private Set<String> keys = Collections.emptySet();
	private boolean built;
	private boolean groupIronman;

	/** The last snapshot's top-level keys. */
	void built(Set<String> snapshotKeys)
	{
		keys = new HashSet<>(snapshotKeys);
		built = true;
		groupIronman = keys.contains("group_ironman");
	}

	void reset()
	{
		keys = Collections.emptySet();
		built = false;
		groupIronman = false;
	}

	/** Rows of {label, state}. Group storage is listed only for Group Ironman accounts. */
	List<String[]> rows()
	{
		List<String[]> out = new ArrayList<>();
		for (Object[] p : PARTS)
		{
			String key = (String) p[0];
			if ("group_storage".equals(key) && !groupIronman)
			{
				continue;
			}
			String state = keys.contains(key) ? READ : (boolean) p[3] ? MISSING : OPTIONAL;
			out.add(new String[]{(String) p[1], state});
		}
		return out;
	}

	/** The first thing to open, needed parts first; null when nothing is left. */
	String nextStep()
	{
		if (!built)
		{
			return null;
		}
		for (boolean needed : new boolean[]{true, false})
		{
			for (Object[] p : PARTS)
			{
				String key = (String) p[0];
				if ((boolean) p[3] == needed && !keys.contains(key) && !("group_storage".equals(key) && !groupIronman))
				{
					return (String) p[2];
				}
			}
		}
		return null;
	}

	/**
	 * The footer line.
	 *
	 * @param linked     a Sync link is set
	 * @param refused    the server refused the link (403)
	 * @param lastOkMs   when the last upload was accepted, 0 for never
	 * @param lastFailMs when the last upload failed, 0 for never
	 */
	static String footer(boolean linked, boolean refused, long lastOkMs, long lastFailMs, long nowMs)
	{
		if (!linked)
		{
			return "Paste your Sync link in the Gearbox settings.";
		}
		if (refused)
		{
			return "The server refused this link. Check it in the settings.";
		}
		if (lastFailMs > lastOkMs)
		{
			return "Upload failed. It will retry.";
		}
		if (lastOkMs <= 0)
		{
			return "Not uploaded yet.";
		}
		return "Last upload: " + ago(nowMs - lastOkMs);
	}

	static String ago(long ms)
	{
		long s = Math.max(0, ms / 1000);
		if (s < 60)
		{
			return "just now";
		}
		long m = s / 60;
		if (m < 60)
		{
			return m + " min ago";
		}
		long h = m / 60;
		return h < 48 ? h + " h ago" : h / 24 + " days ago";
	}
}
