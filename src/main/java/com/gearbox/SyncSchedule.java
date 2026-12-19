package com.gearbox;

/**
 * When a snapshot may be sent, per account: "Sync now" at most once a minute, and an automatic check at most once an
 * hour, only after some play in the current login. The last times are kept in the RuneLite settings, so editing the
 * link or turning the plugin off and on does not reset them. Client thread only.
 */
final class SyncSchedule
{
	/** Saved numbers by key. */
	interface Store
	{
		long get(String key);

		void set(String key, long value);
	}

	static final long MANUAL_GAP_MS = 60_000L;
	static final long AUTO_GAP_MS = 60 * 60_000L;
	/** Play in the current login before an automatic check, so logging in never sends by itself. */
	static final long MIN_PLAY_MS = 10 * 60_000L;
	static final String MANUAL_KEY = "lastManual.";
	static final String CHECK_KEY = "lastCheck.";

	private final Store store;
	private long playedMs;

	SyncSchedule(Store store)
	{
		this.store = store;
	}

	/** Milliseconds until "Sync now" works again for this account; 0 when it works now. */
	long manualWaitMs(long accountHash, long nowMs)
	{
		long last = store.get(MANUAL_KEY + accountHash);
		return last <= 0 ? 0 : Math.max(0, Math.min(MANUAL_GAP_MS, last + MANUAL_GAP_MS - nowMs));
	}

	/** "Sync now" was used: it also counts as this hour's check. */
	void manualUsed(long accountHash, long nowMs)
	{
		store.set(MANUAL_KEY + accountHash, nowMs);
		store.set(CHECK_KEY + accountHash, nowMs);
	}

	/** Adds logged-in time in the current login. */
	void played(long ms)
	{
		playedMs = Math.min(AUTO_GAP_MS, playedMs + Math.max(0, ms));
	}

	boolean autoDue(long accountHash, long nowMs)
	{
		return autoLeftMs(accountHash, nowMs) == 0;
	}

	/** The automatic check ran (sent, unchanged or failed): the next one is an hour away. */
	void checked(long accountHash, long nowMs)
	{
		store.set(CHECK_KEY + accountHash, nowMs);
	}

	long autoLeftMs(long accountHash, long nowMs)
	{
		long last = store.get(CHECK_KEY + accountHash);
		long fromCheck = last <= 0 ? 0 : Math.max(0, Math.min(AUTO_GAP_MS, last + AUTO_GAP_MS - nowMs));
		return Math.max(fromCheck, Math.max(0, MIN_PLAY_MS - playedMs));
	}

	/** Logout or account change: play time starts again; the saved times stay with their account. */
	void loggedOut()
	{
		playedMs = 0;
	}
}
