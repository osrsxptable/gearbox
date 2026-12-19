package com.gearbox;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EventBatchTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	private MockWebServer server;
	private final AtomicLong now = new AtomicLong(1_000_000L);
	private SnapshotUploader uploader;
	private SyncLink link;

	@Before
	public void setUp() throws Exception
	{
		server = new MockWebServer();
		server.start();
		uploader = new SnapshotUploader(new OkHttpClient(), new Gson(), now::get);
		link = new SyncLink(server.url("/ingest"), TOKEN);
	}

	@After
	public void tearDown() throws Exception
	{
		server.shutdown();
	}

	private static Map<String, Object> snapshot(String hash)
	{
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("schema_v", 1);
		s.put("captured_at", 1L);
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("account_hash", hash);
		s.put("account", account);
		return s;
	}

	private static Map<String, Object> snapshot(String hash, String profile)
	{
		Map<String, Object> s = snapshot(hash);
		@SuppressWarnings("unchecked")
		Map<String, Object> account = (Map<String, Object>) s.get("account");
		account.put("profile_type", profile);
		return s;
	}

	private static Map<String, Object> ev(String type, String hash, long ts)
	{
		return GameEvents.stamp(GameEvents.of(type), hash, ts);
	}

	private static Map<String, Object> ev(String type, String hash, String profile, long ts)
	{
		return GameEvents.stamp(GameEvents.of(type), hash, profile, ts);
	}

	private static String profileOf(JsonObject body)
	{
		return body.getAsJsonObject("snapshot").getAsJsonObject("account").get("profile_type").getAsString();
	}

	private void settle() throws InterruptedException
	{
		long end = System.currentTimeMillis() + 5000;
		while (!uploader.idle() && System.currentTimeMillis() < end)
		{
			Thread.sleep(5);
		}
		assertTrue(uploader.idle());
	}

	private JsonObject body(RecordedRequest r)
	{
		return new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
	}

	@Test
	public void eventsRideWithTheSnapshotInOneRequest() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.event(ev("login", "1", 5));
		uploader.event(ev("loot", "1", 6));
		uploader.offer(link, snapshot("1"), true);
		RecordedRequest r = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		JsonObject b = body(r);
		assertEquals(TOKEN, b.get("token").getAsString());
		assertTrue(b.has("snapshot"));
		JsonArray events = b.getAsJsonArray("events");
		assertEquals(2, events.size());
		assertEquals("login", events.get(0).getAsJsonObject().get("type").getAsString());
		assertEquals(32, events.get(0).getAsJsonObject().get("event_id").getAsString().length());
		assertEquals(1, server.getRequestCount());
		assertEquals(0, uploader.eventCount());
	}

	@Test
	public void eventsAloneResendTheLastSnapshotAfterTheGap() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot("1"), true);
		RecordedRequest first = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		assertFalse(body(first).has("events"));
		uploader.event(ev("logout", "1", 7));
		uploader.tick();
		assertEquals(1, server.getRequestCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		assertEquals("logout", body(second).getAsJsonArray("events").get(0).getAsJsonObject().get("type").getAsString());
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void eventListIsBoundedAndDropsTheOldest()
	{
		for (int i = 0; i < SnapshotUploader.MAX_EVENTS + 25; i++)
		{
			uploader.event(ev("loot", "1", i));
		}
		assertEquals(SnapshotUploader.MAX_EVENTS, uploader.eventCount());
	}

	@Test
	public void bigBatchIsStillOneRequest() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		for (int i = 0; i < SnapshotUploader.MAX_EVENTS + 25; i++)
		{
			uploader.event(ev("loot", "1", i));
		}
		uploader.offer(link, snapshot("1"), true);
		RecordedRequest r = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		JsonArray events = body(r).getAsJsonArray("events");
		assertEquals(SnapshotUploader.MAX_EVENTS, events.size());
		assertEquals(25, events.get(0).getAsJsonObject().get("ts").getAsLong());
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void eventsAreKeptWhenTheServerFails() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.event(ev("death", "1", 5));
		uploader.offer(link, snapshot("1"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		assertEquals(1, uploader.eventCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		RecordedRequest retry = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		JsonObject sent = body(retry).getAsJsonArray("events").get(0).getAsJsonObject();
		assertEquals("death", sent.get("type").getAsString());
		assertEquals(0, uploader.eventCount());
	}

	@Test
	public void anotherAccountsEventsAreNeverSentWithThisSnapshot() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.event(ev("logout", "1", 5));
		uploader.event(ev("login", "2", 6));
		uploader.offer(link, snapshot("2"), true);
		RecordedRequest r = server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		JsonArray events = body(r).getAsJsonArray("events");
		assertEquals(1, events.size());
		assertEquals("2", events.get(0).getAsJsonObject().get("account_hash").getAsString());
	}

	@Test
	public void accountSwitchInsideTheGapKeepsTheFirstAccountsEvents() throws Exception
	{
		for (int i = 0; i < 3; i++)
		{
			server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		}
		uploader.offer(link, snapshot("1"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		uploader.event(ev("xp_gain", "1", 7));
		uploader.event(ev("logout", "1", 8));
		uploader.flush(false);
		uploader.event(ev("login", "2", 9));
		uploader.offer(link, snapshot("2"), true);
		assertEquals(1, server.getRequestCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject first = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("1", first.getAsJsonObject("snapshot").getAsJsonObject("account").get("account_hash").getAsString());
		JsonArray a = first.getAsJsonArray("events");
		assertEquals(2, a.size());
		assertEquals("logout", a.get(1).getAsJsonObject().get("type").getAsString());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject second = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("2", second.getAsJsonObject("snapshot").getAsJsonObject("account").get("account_hash").getAsString());
		JsonArray b = second.getAsJsonArray("events");
		assertEquals(1, b.size());
		assertEquals("2", b.get(0).getAsJsonObject().get("account_hash").getAsString());
		assertEquals(0, uploader.eventCount());
		assertEquals(3, server.getRequestCount());
	}

	@Test
	public void eventsGoOutWithAStandbySnapshotWithinAMinute() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot("1"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		uploader.offer(link, snapshot("1"), false);
		uploader.event(ev("loot", "1", 7));
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject b = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("loot", b.getAsJsonArray("events").get(0).getAsJsonObject().get("type").getAsString());
		assertEquals(0, uploader.eventCount());
	}

	@Test
	public void gameModesOfOneAccountNeverShareABody() throws Exception
	{
		for (int i = 0; i < 3; i++)
		{
			server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		}
		uploader.offer(link, snapshot("1", "STANDARD"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		uploader.event(ev("xp_gain", "1", "STANDARD", 7));
		uploader.event(ev("logout", "1", "STANDARD", 8));
		uploader.flush(false);
		uploader.event(ev("login", "1", "DEMONIC_PACTS_LEAGUE", 9));
		uploader.offer(link, snapshot("1", "DEMONIC_PACTS_LEAGUE"), true);
		assertEquals(1, server.getRequestCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject main = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("STANDARD", profileOf(main));
		JsonArray b = main.getAsJsonArray("events");
		assertEquals(2, b.size());
		for (int i = 0; i < 2; i++)
		{
			assertEquals("STANDARD", b.get(i).getAsJsonObject().get("profile_type").getAsString());
		}
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject league = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("DEMONIC_PACTS_LEAGUE", profileOf(league));
		JsonArray a = league.getAsJsonArray("events");
		assertEquals(1, a.size());
		assertEquals("login", a.get(0).getAsJsonObject().get("type").getAsString());
		assertEquals("DEMONIC_PACTS_LEAGUE", a.get(0).getAsJsonObject().get("profile_type").getAsString());
		assertEquals(0, uploader.eventCount());
		assertEquals(3, server.getRequestCount());
	}

	@Test
	public void heldAccountWaitsAloneAndTheCurrentAccountGoesFirst() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(409).setHeader("Retry-After", "3600"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.event(ev("logout", "1", 5));
		uploader.offer(link, snapshot("1"), true);
		server.takeRequest(5, TimeUnit.SECONDS);
		settle();
		assertEquals(1, uploader.eventCount());
		uploader.event(ev("login", "2", 6));
		uploader.offer(link, snapshot("2"), true);
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		JsonObject second = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("2", second.getAsJsonObject("snapshot").getAsJsonObject("account").get("account_hash").getAsString());
		assertEquals(1, second.getAsJsonArray("events").size());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		assertNull("the held account still waits", server.takeRequest(300, TimeUnit.MILLISECONDS));
		settle();
		now.addAndGet(3_600_000L);
		uploader.tick();
		JsonObject third = body(server.takeRequest(5, TimeUnit.SECONDS));
		settle();
		assertEquals("1", third.getAsJsonObject("snapshot").getAsJsonObject("account").get("account_hash").getAsString());
		assertEquals(0, uploader.eventCount());
	}

	@Test
	public void changingTheLinkDropsEvents()
	{
		uploader.event(ev("loot", "1", 5));
		uploader.clear();
		assertEquals(0, uploader.eventCount());
	}
}
