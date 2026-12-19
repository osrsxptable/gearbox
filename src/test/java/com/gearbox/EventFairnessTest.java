package com.gearbox;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** No account or game mode waits behind a busy one, and client close sends every account's events. */
public class EventFairnessTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	private MockWebServer server;
	private final AtomicLong now = new AtomicLong(1_000_000L);
	private SnapshotUploader up;
	private SyncLink link;

	@Before
	public void setUp() throws Exception
	{
		server = new MockWebServer();
		server.start();
		up = new SnapshotUploader(new OkHttpClient(), new Gson(), now::get);
		link = new SyncLink(server.url("/ingest"), TOKEN);
	}

	@After
	public void tearDown() throws Exception
	{
		server.shutdown();
	}

	private static Map<String, Object> snap(String hash, String profile)
	{
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("schema_v", 1);
		s.put("captured_at", 1L);
		Map<String, Object> a = new LinkedHashMap<>();
		a.put("account_hash", hash);
		a.put("profile_type", profile);
		s.put("account", a);
		return s;
	}

	private static Map<String, Object> ev(String type, String hash, String profile, long ts)
	{
		return GameEvents.stamp(GameEvents.of(type), hash, profile, ts);
	}

	private void settle() throws InterruptedException
	{
		long end = System.currentTimeMillis() + 5000;
		while (!up.idle() && System.currentTimeMillis() < end)
		{
			Thread.sleep(5);
		}
		assertTrue(up.idle());
	}

	private static String profileOf(RecordedRequest r)
	{
		JsonObject b = new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
		return b.getAsJsonObject("snapshot").getAsJsonObject("account").get("profile_type").getAsString();
	}

	private int queued(String profile)
	{
		int n = 0;
		for (Map<String, Object> e : up.queued())
		{
			if (profile.equals(e.get("profile_type")))
			{
				n++;
			}
		}
		return n;
	}

	/** The review's probe: a main logout inside the gap, then 30 active Leagues minutes with an event each. */
	@Test
	public void previousModeEventsGoOutDuringAnActiveSession() throws Exception
	{
		for (int i = 0; i < 50; i++)
		{
			server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		}
		up.offer(link, snap("1", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		up.event(ev("xp_gain", "1", "STANDARD", 7));
		up.event(ev("logout", "1", "STANDARD", 8));
		up.flush(false);
		up.event(ev("login", "1", "LEAGUE", 9));
		up.offer(link, snap("1", "LEAGUE"), true);
		List<String> bodies = new ArrayList<>();
		for (int minute = 0; minute < 30; minute++)
		{
			now.addAndGet(SnapshotUploader.MIN_GAP_MS);
			up.event(ev("loot", "1", "LEAGUE", 10 + minute));
			up.offer(link, snap("1", "LEAGUE"), false);
			up.tick();
			RecordedRequest r = server.takeRequest(2, TimeUnit.SECONDS);
			settle();
			bodies.add(r == null ? "none" : profileOf(r));
		}
		assertTrue("main events go out within 2 slots: " + bodies, bodies.subList(0, 2).contains("STANDARD"));
		assertEquals(0, queued("STANDARD"));
		assertTrue("Leagues keeps sending: " + bodies, bodies.subList(2, 30).stream().allMatch("LEAGUE"::equals));
	}

	@Test
	public void clientCloseSendsEveryAccountsEvents() throws Exception
	{
		for (int i = 0; i < 3; i++)
		{
			server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		}
		up.offer(link, snap("1", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		up.event(ev("logout", "1", "STANDARD", 8));
		up.flush(false);
		up.event(ev("login", "1", "LEAGUE", 9));
		up.offer(link, snap("1", "LEAGUE"), false);
		up.event(ev("logout", "1", "LEAGUE", 10));
		up.flush(true).get(5, TimeUnit.SECONDS);
		List<String> sent = new ArrayList<>();
		for (int i = 0; i < 2; i++)
		{
			RecordedRequest r = server.takeRequest(1, TimeUnit.SECONDS);
			sent.add(r == null ? "none" : profileOf(r));
		}
		assertEquals(List.of("STANDARD", "LEAGUE"), sent);
		assertEquals(0, up.eventCount());
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
	}

	@Test
	public void clientCloseGoesOnPastAFirst409() throws Exception
	{
		for (int i = 0; i < 2; i++)
		{
			server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		}
		server.enqueue(new MockResponse().setResponseCode(409).setHeader("Retry-After", "3600"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		up.offer(link, snap("1", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		up.offer(link, snap("2", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		up.event(ev("logout", "1", "STANDARD", 8));
		up.event(ev("logout", "2", "STANDARD", 9));
		up.flush(true).get(5, TimeUnit.SECONDS);
		assertEquals("one 409 for account 1, then account 2 still goes", 4, server.getRequestCount());
		assertEquals(1, up.eventCount());
		assertEquals("1", up.queued().get(0).get("account_hash"));
	}

	@Test
	public void clientCloseStopsAtAFailureAndSkipsAHeldAccount() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(409).setHeader("Retry-After", "3600"));
		server.enqueue(new MockResponse().setResponseCode(500));
		up.event(ev("logout", "1", "STANDARD", 8));
		up.offer(link, snap("1", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		up.event(ev("logout", "2", "STANDARD", 9));
		up.offer(link, snap("2", "STANDARD"), false);
		up.event(ev("logout", "3", "STANDARD", 10));
		up.offer(link, snap("3", "STANDARD"), false);
		up.flush(true).get(5, TimeUnit.SECONDS);
		assertEquals("held account skipped, then one failed body and stop", 2, server.getRequestCount());
		assertEquals(3, up.eventCount());
	}
}
