package com.gearbox;

import com.google.gson.Gson;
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

public class SnapshotUploaderTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";
	private SyncLink link;

	private MockWebServer server;
	private final AtomicLong now = new AtomicLong(1_000_000L);
	private SnapshotUploader uploader;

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

	private static Map<String, Object> snapshot(int xp, long capturedAt)
	{
		Map<String, Object> s = new LinkedHashMap<>();
		s.put("schema_v", 1);
		s.put("captured_at", capturedAt);
		s.put("xp", xp);
		return s;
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

	private RecordedRequest next() throws InterruptedException
	{
		return server.takeRequest(5, TimeUnit.SECONDS);
	}

	@Test
	public void sendsTokenAndSnapshotInOneBody() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		RecordedRequest r = next();
		settle();
		assertEquals("POST", r.getMethod());
		JsonObject body = new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
		assertEquals(TOKEN, body.get("token").getAsString());
		assertEquals(10, body.getAsJsonObject("snapshot").get("xp").getAsInt());
		assertFalse(uploader.hasPending());
	}

	@Test
	public void standbySnapshotWaitsForATrigger() throws Exception
	{
		uploader.offer(link, snapshot(10, 1), false);
		uploader.tick();
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.flush(false);
		next();
		settle();
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void unchangedSnapshotIsNotSentAgain() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.offer(link, snapshot(10, 99), true);
		assertFalse(uploader.hasPending());
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void keepsAtMostOneUploadAMinuteAndSendsTheNewest() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		uploader.offer(link, snapshot(11, 2), true);
		uploader.offer(link, snapshot(12, 3), true);
		uploader.tick();
		assertEquals(1, server.getRequestCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		RecordedRequest r = next();
		settle();
		assertTrue(r.getBody().readUtf8().contains("\"xp\":12"));
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void retriesAfterServerErrorWithGrowingBackoff() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(503));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		assertTrue(uploader.hasPending());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		next();
		settle();
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		assertEquals(2, server.getRequestCount());
		now.addAndGet(SnapshotUploader.MIN_GAP_MS);
		uploader.tick();
		next();
		settle();
		assertEquals(3, server.getRequestCount());
		assertFalse(uploader.hasPending());
	}

	@Test
	public void honoursRetryAfterOnTooManyRequests() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(429).setHeader("Retry-After", "300"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		now.addAndGet(299_000L);
		uploader.tick();
		assertEquals(1, server.getRequestCount());
		now.addAndGet(1_000L);
		uploader.tick();
		next();
		settle();
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void dropsSnapshotTheServerRefuses() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(400));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		assertFalse(uploader.hasPending());
	}

	@Test
	public void sendsNothingWithoutALink() throws Exception
	{
		uploader.offer(null, snapshot(10, 1), true);
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
		assertFalse(uploader.hasPending());
	}

	@Test
	public void honoursRetryAfterOnAnyStatusAndKeepsContendedSnapshot() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(409).setHeader("Retry-After", "10"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		assertTrue(uploader.hasPending());
		now.addAndGet(10_000L);
		uploader.tick();
		next();
		settle();
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void stopsSendingAfterRevokedTokenUntilItChanges() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		assertTrue(uploader.refused(link));
		now.addAndGet(SnapshotUploader.MAX_BACKOFF_MS);
		uploader.offer(link, snapshot(11, 2), true);
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
		uploader.offer(new SyncLink(server.url("/ingest"), "fedcba9876543210fedcba9876543210"), snapshot(11, 2), true);
		next();
		settle();
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void savingTheRefusedLinkAgainClearsTheBlock() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		assertTrue(uploader.refused(link));
		uploader.clear();
		assertFalse(uploader.refused(link));
		now.addAndGet(SnapshotUploader.MAX_BACKOFF_MS);
		uploader.offer(link, snapshot(11, 2), true);
		next();
		settle();
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void shutdownFlushSkipsTheGapAndCompletesOnAnswer() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(link, snapshot(10, 1), true);
		next();
		settle();
		uploader.offer(link, snapshot(11, 2), false);
		uploader.flush(true).get(5, TimeUnit.SECONDS);
		assertEquals(2, server.getRequestCount());
		assertFalse(uploader.hasPending());
		assertTrue(uploader.flush(true).isDone());
	}

	@Test
	public void postsToTheLinkWithoutItsTokenParameter() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		uploader.offer(new SyncLink(server.url("/ingest?a=1"), null), snapshot(10, 1), true);
		RecordedRequest r = next();
		settle();
		assertEquals("/ingest?a=1", r.getPath());
		JsonObject body = new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
		assertFalse(body.has("token"));
		assertTrue(body.has("snapshot"));
	}
}
