package com.gearbox;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ScreenshotsTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	@Test
	public void hourlyCapAndOneMinuteGap()
	{
		AtomicLong now = new AtomicLong(10_000_000L);
		Screenshots s = new Screenshots(new OkHttpClient(), now::get);
		assertFalse(s.reserve(0));
		assertTrue(s.reserve(2));
		assertFalse(s.reserve(2));
		s.release();
		assertFalse(s.reserve(2));
		now.addAndGet(Screenshots.MIN_GAP_MS);
		assertTrue(s.reserve(2));
		s.release();
		now.addAndGet(Screenshots.MIN_GAP_MS);
		assertFalse(s.reserve(2));
		now.addAndGet(Screenshots.HOUR_MS);
		assertTrue(s.reserve(2));
	}

	@Test
	public void stuckCaptureFreesItself()
	{
		AtomicLong now = new AtomicLong(10_000_000L);
		Screenshots s = new Screenshots(new OkHttpClient(), now::get);
		assertTrue(s.reserve(6));
		now.addAndGet(Screenshots.MIN_GAP_MS + 1);
		assertTrue(s.reserve(6));
	}

	@Test
	public void targetSitsNextToTheSyncAddress()
	{
		SyncLink link = SyncLink.parse("https://example.com/api/v1/account-ingest?token=" + TOKEN);
		assertEquals("https://example.com/api/v1/screenshot-ingest", Screenshots.target(link).toString());
		assertNull(Screenshots.target(SyncLink.parse("https://example.com/api/v1/account-ingest")));
	}

	@Test
	public void jpegIsSmallAndScaled() throws Exception
	{
		BufferedImage frame = new BufferedImage(1920, 1080, BufferedImage.TYPE_INT_ARGB);
		byte[] jpg = Screenshots.jpeg(frame);
		assertNotNull(jpg);
		assertEquals((byte) 0xFF, jpg[0]);
		assertEquals((byte) 0xD8, jpg[1]);
		assertTrue(jpg.length <= Screenshots.MAX_BYTES);
		BufferedImage back = ImageIO.read(new ByteArrayInputStream(jpg));
		assertEquals(Screenshots.MAX_WIDTH, back.getWidth());
		assertEquals(540, back.getHeight());
	}

	@Test
	public void uploadIsOneMultipartPostWithNoRetry() throws Exception
	{
		MockWebServer server = new MockWebServer();
		server.start();
		try
		{
			server.enqueue(new MockResponse().setResponseCode(500));
			AtomicLong now = new AtomicLong(1_700_000_000_000L);
			Screenshots s = new Screenshots(new OkHttpClient(), now::get);
			HttpUrl base = server.url("/v1/account-ingest");
			SyncLink link = new SyncLink(base, TOKEN);
			assertTrue(s.reserve(4));
			s.upload(link, "loot", "123", "abcdef0123456789abcdef0123456789", Screenshots.jpeg(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB)));
			RecordedRequest r = server.takeRequest(5, TimeUnit.SECONDS);
			assertNotNull(r);
			assertEquals("/v1/screenshot-ingest", r.getPath());
			String body = r.getBody().readUtf8();
			assertTrue(r.getHeader("Content-Type").startsWith("multipart/form-data"));
			assertTrue(body.contains("name=\"token\"") && body.contains(TOKEN));
			assertTrue(body.contains("name=\"kind\"") && body.contains("loot"));
			assertTrue(body.contains("name=\"file\"; filename=\"loot.jpg\""));
			assertTrue(body.contains("Content-Type: image/jpeg"));
			assertTrue(body.contains("1700000000"));
			assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS));
			assertEquals(1, server.getRequestCount());
		}
		finally
		{
			server.shutdown();
		}
	}

	@Test
	public void refusedLinkGetsNoMoreShots() throws Exception
	{
		MockWebServer server = new MockWebServer();
		server.start();
		try
		{
			server.enqueue(new MockResponse().setResponseCode(403));
			AtomicLong now = new AtomicLong(1_700_000_000_000L);
			Screenshots s = new Screenshots(new OkHttpClient(), now::get);
			SyncLink link = new SyncLink(server.url("/v1/account-ingest"), TOKEN);
			byte[] jpg = Screenshots.jpeg(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
			assertTrue(s.reserve(6));
			s.upload(link, "loot", "123", null, jpg);
			assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
			for (int i = 0; i < 50 && !s.refused(link); i++)
			{
				Thread.sleep(20);
			}
			assertTrue(s.refused(link));
			now.addAndGet(Screenshots.MIN_GAP_MS);
			assertTrue(s.reserve(6));
			s.upload(link, "loot", "123", null, jpg);
			assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS));
			assertEquals(1, server.getRequestCount());
			assertFalse(s.refused(new SyncLink(server.url("/v1/account-ingest"), "fedcba9876543210fedcba9876543210")));
			s.clear();
			assertFalse("saving the link again lifts the block", s.refused(link));
		}
		finally
		{
			server.shutdown();
		}
	}

	@Test
	public void screenshotsAreOffUntilTurnedOn()
	{
		GearboxConfig defaults = new GearboxConfig()
		{
		};
		org.junit.Assert.assertFalse(defaults.screenshots());
		org.junit.Assert.assertEquals(4, defaults.screenshotsPerHour());
	}
}
