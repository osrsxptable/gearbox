package com.gearbox;

/** The words the side panel shows. Local only; it sends nothing. */
final class SyncStatus
{
	private SyncStatus()
	{
	}

	/** The next thing to open so the sync is complete, or null when nothing is left. */
	static String nextStep(boolean logSeen)
	{
		if (!logSeen)
		{
			return "Open your collection log.";
		}
		return null;
	}

	/**
	 * The last-sync line.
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
			return "Last sync failed. Press Sync now to try again.";
		}
		if (lastOkMs <= 0)
		{
			return "Not synced yet.";
		}
		return "Last sync: " + ago(nowMs - lastOkMs);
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
