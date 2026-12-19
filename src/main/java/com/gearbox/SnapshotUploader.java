package com.gearbox;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

@Slf4j
class SnapshotUploader
{
	static final long MIN_GAP_MS = 60_000L;
	static final long MAX_BACKOFF_MS = 30 * 60_000L;
	static final int MAX_EVENTS = 100;
	static final int MAX_ACCOUNTS = 4;
	private static final long MAX_RETRY_AFTER_MS = 60 * 60_000L;
	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	private final OkHttpClient http;
	private final Gson gson;
	private final LongSupplier clock;

	private SyncLink pendingLink;
	private Map<String, Object> pending;
	/**
	 * Last snapshot and link per account (account hash plus game mode), so an account's events always ride with its
	 * own snapshot. One character has the same hash in the main game, Leagues, Deadman and other modes.
	 */
	private final LinkedHashMap<Object, Object[]> lastByAccount = new LinkedHashMap<Object, Object[]>(8, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<Object, Object[]> eldest)
		{
			return size() > MAX_ACCOUNTS;
		}
	};
	private final ArrayDeque<Map<String, Object>> events = new ArrayDeque<>();
	private boolean due;
	private boolean inFlight;
	private long nextAllowedMs;
	private long backoffMs = MIN_GAP_MS;
	/** Per-account wait after a 409 (a held account), so it does not hold back other accounts. */
	private final Map<Object, Long> heldUntil = new HashMap<>();
	private String lastAccepted;
	private SyncLink refusedLink;
	private long lastOkMs;
	private long lastFailMs;
	private CompletableFuture<Void> answer = CompletableFuture.completedFuture(null);
	/** Client close: the bodies still to send in turn, and the future that completes after the last one. */
	private CompletableFuture<Void> drain;
	private int drainLeft;

	SnapshotUploader(OkHttpClient http, Gson gson, LongSupplier clock)
	{
		this.http = http;
		this.gson = gson;
		this.clock = clock;
	}

	synchronized void offer(SyncLink link, Map<String, Object> snapshot, boolean send)
	{
		pendingLink = link;
		pending = snapshot;
		Object key = keyOf(snapshot);
		if (key != null)
		{
			lastByAccount.put(key, new Object[]{link, snapshot});
		}
		due = due || send;
		trySend(false);
	}

	synchronized void event(Map<String, Object> ev)
	{
		if (events.size() >= MAX_EVENTS)
		{
			events.removeFirst();
		}
		events.addLast(ev);
	}

	synchronized int eventCount()
	{
		return events.size();
	}

	synchronized List<Map<String, Object>> queued()
	{
		return new ArrayList<>(events);
	}

	/**
	 * Sends what is due. With ignoreGap (client close) it skips the one-minute gap and sends one body per account
	 * and game mode in turn, up to {@link #MAX_ACCOUNTS} + 1 bodies, stopping at the first failure; held accounts
	 * (409) still wait. The future completes when the last answer arrives.
	 */
	synchronized CompletableFuture<Void> flush(boolean ignoreGap)
	{
		due = pending != null || !events.isEmpty();
		if (!ignoreGap)
		{
			trySend(false);
			return inFlight ? answer : CompletableFuture.completedFuture(null);
		}
		CompletableFuture<Void> f = drain != null ? drain : new CompletableFuture<>();
		drain = f;
		drainLeft = MAX_ACCOUNTS + 1;
		continueDrain();
		if (!inFlight)
		{
			drain = null;
			f.complete(null);
		}
		return f;
	}

	private void continueDrain()
	{
		while (drainLeft > 0 && !inFlight)
		{
			drainLeft--;
			trySend(true);
		}
	}

	synchronized void tick()
	{
		trySend(false);
	}

	synchronized void clear()
	{
		pending = null;
		pendingLink = null;
		due = false;
		lastAccepted = null;
		lastByAccount.clear();
		events.clear();
		heldUntil.clear();
		// A link saved again (or a new one) gets a fresh try after a 403.
		refusedLink = null;
		lastOkMs = 0;
		lastFailMs = 0;
	}

	/** True when the server refused this link (403); nothing more is sent to it until {@link #clear()}. */
	synchronized boolean refused(SyncLink link)
	{
		return link != null && link.equals(refusedLink);
	}

		synchronized boolean idle()
	{
		return !inFlight;
	}

	/** {last accepted upload, last failed upload}, epoch ms, 0 for never; for the status box. */
	synchronized long[] lastResults()
	{
		return new long[]{lastOkMs, lastFailMs};
	}

	synchronized boolean hasPending()
	{
		return pending != null && due;
	}

	private void trySend(boolean ignoreGap)
	{
		long now = clock.getAsLong();
		if (inFlight || !ignoreGap && now < nextAllowedMs)
		{
			return;
		}
		events.removeIf(ev -> ev.get("account_hash") == null);
		heldUntil.values().removeIf(until -> until <= now);
		// The account with the oldest queued event goes first, so no account or game mode waits behind a busy one
		// (an account switch inside the gap, then an active session). With no events, a due pending snapshot goes.
		// One body never mixes accounts, and an account held by a 409 waits on its own.
		Object pendingKey = pending == null ? null : keyOf(pending);
		Object pick = null;
		boolean sendPending = false;
		for (Map<String, Object> ev : events)
		{
			Object k = eventKey(ev);
			if (!heldUntil.containsKey(k) && (k.equals(pendingKey) || lastByAccount.containsKey(k)))
			{
				pick = k;
				sendPending = k.equals(pendingKey);
				break;
			}
		}
		if (pick == null)
		{
			if (pending == null || !due || pendingKey != null && heldUntil.containsKey(pendingKey))
			{
				return;
			}
			sendPending = true;
		}
		final SyncLink link;
		final Map<String, Object> sent;
		if (sendPending)
		{
			link = pendingLink;
			sent = pending;
		}
		else
		{
			Object[] carrier = lastByAccount.get(pick);
			link = (SyncLink) carrier[0];
			@SuppressWarnings("unchecked")
			Map<String, Object> snap = (Map<String, Object>) carrier[1];
			sent = snap;
		}
		Object sentKey = keyOf(sent);
		if (link == null || link.equals(refusedLink))
		{
			if (sent == pending)
			{
				pending = null;
				due = false;
			}
			if (sentKey != null)
			{
				lastByAccount.remove(sentKey);
				events.removeIf(ev -> sentKey.equals(eventKey(ev)));
			}
			return;
		}
		final String digest = digest(link, sent);
		final List<Map<String, Object>> carried = eventsFor(sent);
		if (digest.equals(lastAccepted) && carried.isEmpty())
		{
			pending = null;
			due = false;
			return;
		}
		Map<String, Object> body = new LinkedHashMap<>();
		if (link.token != null)
		{
			body.put("token", link.token);
		}
		body.put("snapshot", sent);
		if (!carried.isEmpty())
		{
			body.put("events", carried);
		}
		Request request = new Request.Builder()
			.url(link.target)
			.header("Accept", "application/json")
			.post(RequestBody.create(JSON, gson.toJson(body)))
			.build();
		inFlight = true;
		answer = new CompletableFuture<>();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Account sync upload failed", e);
				answered(sent, carried, link, digest, -1, null);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					answered(sent, carried, link, digest, r.code(), r.header("Retry-After"));
				}
			}
		});
	}

	/** The account key of a snapshot: account hash plus game mode (profile_type), or null without a hash. */
	private static Object keyOf(Map<String, Object> snapshot)
	{
		Object account = snapshot.get("account");
		if (!(account instanceof Map))
		{
			return null;
		}
		Object hash = ((Map<?, ?>) account).get("account_hash");
		return hash == null ? null : hash + "|" + ((Map<?, ?>) account).get("profile_type");
	}

	/** The account key of an event, matching {@link #keyOf} for a snapshot of the same account and game mode. */
	private static Object eventKey(Map<String, Object> ev)
	{
		Object hash = ev.get("account_hash");
		return hash == null ? null : hash + "|" + ev.get("profile_type");
	}

	private boolean hasEventsFor(Object key)
	{
		return key != null && events.stream().anyMatch(ev -> key.equals(eventKey(ev)));
	}

	/** This snapshot's account's events, oldest first; other accounts' events stay queued. */
	private List<Map<String, Object>> eventsFor(Map<String, Object> snapshot)
	{
		Object key = keyOf(snapshot);
		List<Map<String, Object>> out = new ArrayList<>();
		for (Map<String, Object> ev : events)
		{
			if (key != null && key.equals(eventKey(ev)))
			{
				out.add(ev);
			}
		}
		return out;
	}

	private void answered(Map<String, Object> sent, List<Map<String, Object>> carried, SyncLink link, String digest,
		int code, String retryAfter)
	{
		CompletableFuture<Void> done;
		CompletableFuture<Void> drained = null;
		synchronized (this)
		{
			done = answer;
			if (code >= 200 && code < 300 || code == 403 || code >= 400 && code < 500 && code != 409 && code != 429)
			{
				events.removeAll(carried);
			}
			settle(sent, link, digest, code, retryAfter);
			if (drain != null)
			{
				if ((code < 200 || code >= 300) && code != 409)
				{
					drainLeft = 0;
				}
				continueDrain();
				if (!inFlight)
				{
					drained = drain;
					drain = null;
				}
			}
		}
		done.complete(null);
		if (drained != null)
		{
			drained.complete(null);
		}
	}

	private void settle(Map<String, Object> sent, SyncLink link, String digest, int code, String retryAfter)
	{
		inFlight = false;
		long now = clock.getAsLong();
		if (code >= 200 && code < 300)
		{
			lastOkMs = now;
			lastAccepted = digest;
			heldUntil.remove(keyOf(sent));
			backoffMs = MIN_GAP_MS;
			nextAllowedMs = now + MIN_GAP_MS;
			if (pending == sent)
			{
				pending = null;
				due = false;
			}
			return;
		}
		lastFailMs = now;
		if (code == 403)
		{
			refusedLink = link;
		}
		if (code >= 400 && code < 500 && code != 409 && code != 429 && pending == sent)
		{
			pending = null;
			due = false;
		}
		Long ra = retryAfterMs(retryAfter);
		Object key = keyOf(sent);
		if (code == 409 && key != null)
		{
			// A held account waits on its own; other accounts may send after the normal gap.
			long wait = ra != null ? ra : backoffMs;
			heldUntil.put(key, now + wait);
			nextAllowedMs = now + Math.min(wait, MIN_GAP_MS);
			log.debug("Account sync upload answered 409");
			return;
		}
		nextAllowedMs = now + (ra != null ? ra : backoffMs);
		backoffMs = Math.min(backoffMs * 2, MAX_BACKOFF_MS);
		log.debug("Account sync upload answered {}", code);
	}

	static Long retryAfterMs(String header)
	{
		if (header == null)
		{
			return null;
		}
		try
		{
			long s = Long.parseLong(header.trim());
			return Math.max(1_000L, Math.min(s * 1000L, MAX_RETRY_AFTER_MS));
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	private String digest(SyncLink link, Map<String, Object> snapshot)
	{
		Map<String, Object> copy = new LinkedHashMap<>(snapshot);
		copy.remove("captured_at");
		copy.put("link", link.key());
		try
		{
			byte[] d = MessageDigest.getInstance("SHA-256").digest(gson.toJson(copy).getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (byte b : d)
			{
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		}
		catch (NoSuchAlgorithmException e)
		{
			throw new IllegalStateException(e);
		}
	}
}
