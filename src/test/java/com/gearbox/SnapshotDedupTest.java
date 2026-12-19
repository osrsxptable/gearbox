package com.gearbox;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.runelite.api.Client;
import net.runelite.api.ItemContainer;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarPlayerID;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SnapshotDedupTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";

	private MockWebServer server;
	private final AtomicLong now = new AtomicLong(1_700_000_000_000L);
	private final Map<Integer, Integer> varps = new HashMap<>();
	private SnapshotUploader uploader;
	private SnapshotBuilder builder;
	private Client client;
	private boolean wornReadable = true;
	private int boosted = 1;

	@SuppressWarnings("unchecked")
	private static <T> T fake(Class<T> type, Map<String, Object> answers)
	{
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			if (answers.containsKey(method.getName()))
			{
				Object a = answers.get(method.getName());
				return a instanceof java.util.function.Function ? ((java.util.function.Function<Object[], Object>) a).apply(args) : a;
			}
			Class<?> r = method.getReturnType();
			if (r == boolean.class)
			{
				return false;
			}
			if (r == int.class)
			{
				return 0;
			}
			if (r == long.class)
			{
				return 0L;
			}
			return null;
		});
	}

	@Before
	public void setUp() throws Exception
	{
		server = new MockWebServer();
		server.start();
		uploader = new SnapshotUploader(new OkHttpClient(), new Gson(), now::get, () -> true);
		builder = new SnapshotBuilder();
		Map<String, Object> player = new HashMap<>();
		player.put("getName", "Player One");
		player.put("getCombatLevel", 3);
		Map<String, Object> c = new HashMap<>();
		c.put("getLocalPlayer", fake(Player.class, player));
		c.put("getWorldType", EnumSet.noneOf(WorldType.class));
		c.put("getItemContainer", (java.util.function.Function<Object[], Object>) a -> wornReadable
			? fake(ItemContainer.class, new HashMap<>()) : null);
		c.put("getBoostedSkillLevel", (java.util.function.Function<Object[], Object>) a -> boosted);
		c.put("getVarpValue", (java.util.function.Function<Object[], Object>) a -> varps.getOrDefault((Integer) a[0], 0));
		client = fake(Client.class, c);
	}

	@After
	public void tearDown() throws Exception
	{
		server.shutdown();
	}

	private void send() throws Exception
	{
		uploader.send(1L, new SyncLink(server.url("/ingest"), TOKEN), builder.build(client, id -> false, now.get()), () -> { });
		long end = System.currentTimeMillis() + 5000;
		while (!uploader.idle() && System.currentTimeMillis() < end)
		{
			Thread.sleep(5);
		}
	}

	@Test
	public void sameStateBuiltTwiceIsUploadedOnce() throws Exception
	{
		varps.put(VarPlayerID.QP, 50);
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		send();
		assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
		now.addAndGet(65_000L);
		send();
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void changedProgressIsUploadedAgain() throws Exception
	{
		varps.put(VarPlayerID.QP, 50);
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		send();
		server.takeRequest(5, TimeUnit.SECONDS);
		now.addAndGet(65_000L);
		varps.put(VarPlayerID.QP, 51);
		send();
		String body = server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8();
		assertTrue(body.contains("\"quest_points\":51"));
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void snapshotHoldsOnlyTheListedParts() throws Exception
	{
		builder.collectionLog.slot(false, new Object[]{0, 4151, 1});
		java.util.Set<String> keys = builder.build(client, id -> false, now.get()).keySet();
		assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("schema_v", "captured_at", "source", "account",
			"capture_flags", "skills", "total_level", "combat_level", "quests", "diaries_raw", "combat_achievements_raw",
			"equipment", "slayer", "collection_log")), keys);
	}

	@Test
	public void boostedLevelsAreNotSentAndAreNoChange() throws Exception
	{
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		send();
		String body = server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8();
		assertFalse(body.contains("boosted"));
		boosted = 7;
		assertEquals(SnapshotUploader.Result.UNCHANGED, uploader.send(1L, new SyncLink(server.url("/ingest"), TOKEN),
			builder.build(client, id -> false, now.get()), () -> { }));
	}

	@Test
	public void noSnapshotWhileTheWornGearCannotBeRead()
	{
		wornReadable = false;
		assertNull(builder.build(client, id -> false, now.get()));
	}
}
