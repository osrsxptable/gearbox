package com.gearbox;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
	private static final long A = 111L;
	private static final long B = 222L;
	private static final Runnable NOOP = () -> { };
	private static final MockResponse OK = new MockResponse().setBody("{\"ok\":true}");

	private SyncLink link;
	private MockWebServer server;
	private final AtomicLong now = new AtomicLong(1_000_000L);
	private final AtomicBoolean allowed = new AtomicBoolean(true);
	private SnapshotUploader uploader;

	@Before
	public void setUp() throws Exception
	{
		server = new MockWebServer();
		server.start();
		uploader = new SnapshotUploader(new OkHttpClient(), new Gson(), now::get, allowed::get);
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
		server.enqueue(OK);
		assertEquals(SnapshotUploader.Result.SENT, uploader.send(A, link, snapshot(10, 1), NOOP));
		RecordedRequest r = next();
		settle();
		assertEquals("POST", r.getMethod());
		JsonObject body = new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
		assertEquals(TOKEN, body.get("token").getAsString());
		assertEquals(10, body.getAsJsonObject("snapshot").get("xp").getAsInt());
	}

	@Test
	public void unchangedSnapshotIsNotSentAgain() throws Exception
	{
		server.enqueue(OK);
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		assertEquals(SnapshotUploader.Result.UNCHANGED, uploader.send(A, link, snapshot(10, 99), NOOP));
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void collectionLogConfirmTimeAloneIsNotAChange() throws Exception
	{
		server.enqueue(OK);
		Map<String, Object> a = snapshot(10, 1);
		Map<String, Object> logA = new LinkedHashMap<>();
		logA.put("obtained_item_ids", java.util.Arrays.asList(1, 2));
		logA.put("verified_at_ms", 5L);
		a.put("collection_log", logA);
		uploader.send(A, link, a, NOOP);
		next();
		settle();
		Map<String, Object> b = snapshot(10, 2);
		Map<String, Object> logB = new LinkedHashMap<>(logA);
		logB.put("verified_at_ms", 9L);
		b.put("collection_log", logB);
		assertEquals(SnapshotUploader.Result.UNCHANGED, uploader.send(A, link, b, NOOP));
		assertEquals(5L, logA.get("verified_at_ms"));
	}

	@Test
	public void failedUploadIsNeverRetriedOnItsOwn() throws Exception
	{
		// OkHttp would repeat a replayable body after a 408 or a 503 with Retry-After: 0.
		server.enqueue(new MockResponse().setResponseCode(408));
		server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "0"));
		server.enqueue(OK);
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		Thread.sleep(200);
		assertEquals(1, server.getRequestCount());
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		Thread.sleep(200);
		assertEquals(2, server.getRequestCount());
		long[] last = uploader.lastResults(A);
		assertTrue(last[1] > 0 && last[0] == 0);
	}

	@Test
	public void retryAfterNeverSchedulesASend() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(429).setHeader("Retry-After", "1"));
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		assertNull(server.takeRequest(1500, TimeUnit.MILLISECONDS));
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void requestIsCancelledWhenSendingIsNoLongerAllowed() throws Exception
	{
		allowed.set(false);
		server.enqueue(OK);
		assertEquals(SnapshotUploader.Result.SENT, uploader.send(A, link, snapshot(10, 1), NOOP));
		settle();
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
		assertTrue(uploader.lastResults(A)[1] > 0);
		allowed.set(true);
		assertEquals(SnapshotUploader.Result.SENT, uploader.send(A, link, snapshot(10, 1), NOOP));
		next();
		settle();
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void sendsNothingWithoutALink() throws Exception
	{
		assertEquals(SnapshotUploader.Result.REFUSED, uploader.send(A, null, snapshot(10, 1), NOOP));
		assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
	}

	@Test
	public void stopsSendingAfterRevokedTokenUntilTheLinkIsSavedAgain() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(OK);
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		assertTrue(uploader.refused(link));
		assertEquals(SnapshotUploader.Result.REFUSED, uploader.send(A, link, snapshot(11, 2), NOOP));
		uploader.clear();
		assertFalse(uploader.refused(link));
		assertEquals(SnapshotUploader.Result.SENT, uploader.send(A, link, snapshot(11, 2), NOOP));
		next();
		settle();
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void postsToTheLinkWithoutItsTokenParameter() throws Exception
	{
		server.enqueue(OK);
		uploader.send(A, new SyncLink(server.url("/ingest?a=1"), null), snapshot(10, 1), NOOP);
		RecordedRequest r = next();
		settle();
		assertEquals("/ingest?a=1", r.getPath());
		JsonObject body = new JsonParser().parse(r.getBody().readUtf8()).getAsJsonObject();
		assertFalse(body.has("token"));
		assertTrue(body.has("snapshot"));
	}

	@Test
	public void cooldownStartsOnlyWhenTheRequestLeaves() throws Exception
	{
		java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger();
		allowed.set(false);
		uploader.send(A, link, snapshot(10, 1), left::incrementAndGet);
		settle();
		assertEquals(0, left.get());
		allowed.set(true);
		server.enqueue(OK);
		uploader.send(A, link, snapshot(10, 1), left::incrementAndGet);
		next();
		settle();
		assertEquals(1, left.get());
	}

	@Test
	public void aCancelledAnswerRestoresNoFailureOrRefusal() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403).setHeadersDelay(300, TimeUnit.MILLISECONDS));
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		uploader.clear();
		Thread.sleep(600);
		assertFalse(uploader.refused(link));
		assertEquals(0, uploader.lastResults(A)[1]);
	}

	@Test
	public void eachAccountKeepsItsOwnLastSyncAndStatus() throws Exception
	{
		server.enqueue(OK);
		server.enqueue(new MockResponse().setResponseCode(500));
		uploader.send(A, link, snapshot(10, 1), NOOP);
		next();
		settle();
		uploader.send(B, link, snapshot(20, 1), NOOP);
		next();
		settle();
		assertTrue(uploader.lastResults(A)[0] > 0 && uploader.lastResults(A)[1] == 0);
		assertTrue(uploader.lastResults(B)[0] == 0 && uploader.lastResults(B)[1] > 0);
		assertEquals(SnapshotUploader.Result.UNCHANGED, uploader.send(A, link, snapshot(10, 2), NOOP));
		assertEquals(2, server.getRequestCount());
	}
}
