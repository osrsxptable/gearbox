package com.gearbox;

import com.google.gson.Gson;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarPlayerID;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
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
		uploader = new SnapshotUploader(new OkHttpClient(), new Gson(), now::get);
		builder = new SnapshotBuilder();
		Map<String, Object> player = new HashMap<>();
		player.put("getName", "Player One");
		player.put("getCombatLevel", 3);
		Map<String, Object> c = new HashMap<>();
		c.put("getLocalPlayer", fake(Player.class, player));
		c.put("getWorldType", EnumSet.noneOf(WorldType.class));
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
		uploader.offer(new SyncLink(server.url("/ingest"), TOKEN), builder.build(client, id -> false, id -> 100L, now.get()), true);
		CompletableFuture<Void> done = uploader.flush(false);
		done.get(5, TimeUnit.SECONDS);
	}

	@Test
	public void sameStateBuiltTwiceIsUploadedOnce() throws Exception
	{
		varps.put(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO, 11212);
		varps.put(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT, 50);
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		send();
		assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
		now.addAndGet(65_000L);
		send();
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void unchangedBankOpenedTwiceIsUploadedOnce() throws Exception
	{
		int[][] bank = {{4151, 1}, {995, 1000}};
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		builder.containerChanged(InventoryID.BANK, bank, now.get());
		send();
		assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
		now.addAndGet(86_000L);
		builder.containerChanged(InventoryID.BANK, new int[][]{{4151, 1}, {995, 1000}}, now.get());
		send();
		assertEquals(1, server.getRequestCount());
		now.addAndGet(86_000L);
		builder.containerChanged(InventoryID.BANK, new int[][]{{4151, 1}, {995, 999}}, now.get());
		send();
		assertTrue(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8().contains("\"qty\":999"));
		assertEquals(2, server.getRequestCount());
	}

	@Test
	public void changedQuiverIsUploadedAgain() throws Exception
	{
		varps.put(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO, 11212);
		varps.put(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT, 50);
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		server.enqueue(new MockResponse().setBody("{\"ok\":true}"));
		send();
		server.takeRequest(5, TimeUnit.SECONDS);
		now.addAndGet(65_000L);
		varps.put(VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT, 49);
		send();
		String body = server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8();
		assertTrue(body.contains("\"qty\":49"));
		assertEquals(2, server.getRequestCount());
	}
}
