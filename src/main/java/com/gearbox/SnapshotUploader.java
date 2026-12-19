package com.gearbox;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/**
 * Posts one snapshot when asked, once, with no retry of any kind: a failed upload waits for the next press or the
 * next hourly check. A snapshot equal to the last one the server accepted is not sent.
 */
@Slf4j
class SnapshotUploader
{
	enum Result
	{
		/** The upload started. */
		SENT,
		/** Same as the last accepted snapshot: nothing to send. */
		UNCHANGED,
		/** An upload is still waiting for its answer. */
		BUSY,
		/** No link, or the server refused this link. */
		REFUSED,
	}

	private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

	private final OkHttpClient http;
	private final Gson gson;
	private final LongSupplier clock;

	static final int MAX_ACCOUNTS = 8;

	/** Per account: the last accepted snapshot's digest and the last results. */
	private static final class AccountState
	{
		String lastAccepted;
		long lastOkMs;
		long lastFailMs;
	}

	private final Map<Long, AccountState> accounts = new LinkedHashMap<Long, AccountState>(8, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<Long, AccountState> eldest)
		{
			return size() > MAX_ACCOUNTS;
		}
	};
	private Call inFlight;
	/** Bumped by {@link #cancel()}: answers and requests of an older generation change nothing and never leave. */
	private int generation;
	private SyncLink refusedLink;
	private Runnable listener = () -> { };

	/**
	 * @param allowed asked on the HTTP thread just before the request goes out; false cancels it (for example the
	 *                player has entered the Wilderness or logged out since the send was started). When it goes out,
	 *                the send's "leaving" action runs there, so cooldowns start when the request really leaves.
	 */
	SnapshotUploader(OkHttpClient http, Gson gson, LongSupplier clock, BooleanSupplier allowed)
	{
		this.http = http.newBuilder()
			.retryOnConnectionFailure(false)
			.addInterceptor(chain ->
			{
				Request request = chain.request();
				Ticket ticket = request.tag(Ticket.class);
				if (ticket == null || !current(ticket.generation) || !allowed.getAsBoolean())
				{
					throw new IOException("Sync cancelled: not allowed here");
				}
				ticket.leaving.run();
				return chain.proceed(request);
			})
			.build();
		this.gson = gson;
		this.clock = clock;
	}

	/** Called on the HTTP thread after each answer. */
	synchronized void setListener(Runnable listener)
	{
		this.listener = listener;
	}

	/** What a request carries to the interceptor. */
	private static final class Ticket
	{
		final int generation;
		final Runnable leaving;

		Ticket(int generation, Runnable leaving)
		{
			this.generation = generation;
			this.leaving = leaving;
		}
	}

	private synchronized boolean current(int gen)
	{
		return gen == generation;
	}

	private AccountState state(long account)
	{
		return accounts.computeIfAbsent(account, k -> new AccountState());
	}

	/**
	 * Starts one upload of this account's snapshot, unless it is unchanged or one is still running.
	 *
	 * @param leaving runs on the HTTP thread at the moment the request leaves, never if it is cancelled first
	 */
	synchronized Result send(long account, SyncLink link, Map<String, Object> snapshot, Runnable leaving)
	{
		if (link == null || link.equals(refusedLink))
		{
			return Result.REFUSED;
		}
		final String digest = digest(link, snapshot);
		if (digest.equals(state(account).lastAccepted))
		{
			return Result.UNCHANGED;
		}
		if (inFlight != null)
		{
			return Result.BUSY;
		}
		Map<String, Object> body = new LinkedHashMap<>();
		if (link.token != null)
		{
			body.put("token", link.token);
		}
		body.put("snapshot", snapshot);
		Request request = new Request.Builder()
			.url(link.target)
			.header("Accept", "application/json")
			.post(new OneShotBody(gson.toJson(body).getBytes(StandardCharsets.UTF_8)))
			.tag(Ticket.class, new Ticket(generation, leaving))
			.build();
		final int gen = generation;
		Call call = http.newCall(request);
		inFlight = call;
		call.enqueue(new Callback()
		{
			@Override
			public void onFailure(Call c, IOException e)
			{
				log.debug("Account sync upload failed", e);
				answered(c, gen, account, link, digest, -1);
			}

			@Override
			public void onResponse(Call c, Response response)
			{
				try (Response r = response)
				{
					answered(c, gen, account, link, digest, r.code());
				}
			}
		});
		return Result.SENT;
	}

	/**
	 * Cancels a running upload (logout, account change, link edit, entering an excluded area, shutdown). Its answer,
	 * if one still comes, changes nothing.
	 */
	synchronized void cancel()
	{
		generation++;
		if (inFlight != null)
		{
			inFlight.cancel();
			inFlight = null;
		}
	}

	/** Forgets the last accepted snapshot and a refused link (the link was changed). */
	synchronized void clear()
	{
		cancel();
		accounts.clear();
		refusedLink = null;
	}

	/** True when the server refused this link (403); nothing more is sent to it until {@link #clear()}. */
	synchronized boolean refused(SyncLink link)
	{
		return link != null && link.equals(refusedLink);
	}

	synchronized boolean idle()
	{
		return inFlight == null;
	}

	/** This account's {last accepted upload, last failed upload}, epoch ms, 0 for never. */
	synchronized long[] lastResults(long account)
	{
		AccountState st = accounts.get(account);
		return st == null ? new long[]{0, 0} : new long[]{st.lastOkMs, st.lastFailMs};
	}

	private void answered(Call call, int gen, long account, SyncLink link, String digest, int code)
	{
		Runnable after;
		synchronized (this)
		{
			if (inFlight == call)
			{
				inFlight = null;
			}
			if (gen != generation)
			{
				// Cancelled since: a stale answer restores no result and no refusal.
				return;
			}
			AccountState st = state(account);
			long now = clock.getAsLong();
			if (code >= 200 && code < 300)
			{
				st.lastOkMs = now;
				st.lastAccepted = digest;
			}
			else
			{
				st.lastFailMs = now;
				if (code == 403)
				{
					refusedLink = link;
				}
				log.debug("Account sync upload answered {}", code);
			}
			after = listener;
		}
		after.run();
	}

	/**
	 * What decides "changed": the snapshot without its capture time and without the time the collection log count
	 * was last confirmed, which can move while the log stays the same.
	 */
	private String digest(SyncLink link, Map<String, Object> snapshot)
	{
		Map<String, Object> copy = new LinkedHashMap<>(snapshot);
		copy.remove("captured_at");
		Object log = copy.get("collection_log");
		if (log instanceof Map)
		{
			Map<Object, Object> logCopy = new LinkedHashMap<>((Map<?, ?>) log);
			logCopy.remove("verified_at_ms");
			copy.put("collection_log", logCopy);
		}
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

	/** A body OkHttp may write only once, so it never sends the same upload twice on its own. */
	static final class OneShotBody extends RequestBody
	{
		private final byte[] bytes;

		OneShotBody(byte[] bytes)
		{
			this.bytes = bytes;
		}

		@Override
		public MediaType contentType()
		{
			return JSON;
		}

		@Override
		public long contentLength()
		{
			return bytes.length;
		}

		@Override
		public boolean isOneShot()
		{
			return true;
		}

		@Override
		public void writeTo(BufferedSink sink) throws IOException
		{
			sink.write(bytes);
		}
	}
}
