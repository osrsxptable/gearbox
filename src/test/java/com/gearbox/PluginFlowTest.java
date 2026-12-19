package com.gearbox;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.events.ConfigChanged;
import okhttp3.OkHttpClient;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Drives the plugin's own handlers with a stand-in client; nothing is sent (the upload clock never opens). */
public class PluginFlowTest
{
	private static final String LINK = "https://example.test/ingest?token=0123456789abcdef0123456789abcdef";

	private final GearboxPlugin plugin = new GearboxPlugin();
	private final SnapshotUploader uploader = new SnapshotUploader(new OkHttpClient(), new com.google.gson.Gson(), () -> -1L);
	private int tick;
	private GameState state = GameState.LOGIN_SCREEN;
	private EnumSet<WorldType> worldType = EnumSet.noneOf(WorldType.class);
	private int world = 301;
	private String link = "";
	private final Map<String, Object>[] offer = new Map[1];

	@Before
	public void setUp() throws Exception
	{
		Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
			(p, m, a) -> "getName".equals(m.getName()) ? "Someone" : zero(m.getReturnType()));
		Client client = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
			(p, m, a) ->
			{
				switch (m.getName())
				{
					case "getTickCount":
						return tick;
					case "getRealSkillLevel":
						return 10;
					case "getGameState":
						return state;
					case "getLocalPlayer":
						return player;
					case "getWorldType":
						return worldType;
					case "getWorld":
						return world;
					case "getAccountHash":
						return 42L;
					default:
						return zero(m.getReturnType());
				}
			});
		GearboxConfig config = (GearboxConfig) Proxy.newProxyInstance(GearboxConfig.class.getClassLoader(),
			new Class<?>[]{GearboxConfig.class}, (p, m, a) -> "syncLink".equals(m.getName()) ? link : zero(m.getReturnType()));
		set("client", client);
		set("config", config);
		set("uploader", uploader);
		set("shots", new Screenshots(new OkHttpClient(), () -> 0L));
		set("clientThread", new ClientThread()
		{
			@Override
			public void invokeLater(Runnable r)
			{
				r.run();
			}
		});
		set("extras", new AccountExtras(client, RoundThreeTest.noSettings(), null,
			new SavedSetupsReader(new com.google.gson.Gson()), () -> true, () -> { }, ev -> { }, id -> false));
		set("builder", new SnapshotBuilder()
		{
			@Override
			Map<String, Object> build(Client c, IntPredicate placeholder, IntToLongFunction price, long nowMs)
			{
				Map<String, Object> s = new LinkedHashMap<>();
				Map<String, Object> account = new LinkedHashMap<>();
				account.put("account_hash", "42");
				s.put("account", account);
				return s;
			}
		});
	}

	private static Object num(Class<?> t, long v)
	{
		return t == long.class ? (Object) v : (Object) (int) v;
	}

	private static Object zero(Class<?> t)
	{
		if (t == boolean.class)
		{
			return false;
		}
		if (t == int.class)
		{
			return 0;
		}
		if (t == long.class)
		{
			return 0L;
		}
		if (t == double.class)
		{
			return 0d;
		}
		if (t == float.class)
		{
			return 0f;
		}
		if (t == short.class)
		{
			return (short) 0;
		}
		if (t == byte.class)
		{
			return (byte) 0;
		}
		if (t == char.class)
		{
			return (char) 0;
		}
		return null;
	}

	private void set(String name, Object value) throws Exception
	{
		Field f = GearboxPlugin.class.getDeclaredField(name);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	private void login()
	{
		state = GameState.LOGGED_IN;
		GameStateChanged e = new GameStateChanged();
		e.setGameState(GameState.LOGGED_IN);
		plugin.onGameStateChanged(e);
	}

	private void ticks(int n)
	{
		for (int i = 0; i < n; i++)
		{
			tick++;
			plugin.onGameTick(new GameTick());
		}
	}

	private void setLink(String value)
	{
		link = value;
		ConfigChanged e = new ConfigChanged();
		e.setGroup(GearboxConfig.GROUP);
		e.setKey(GearboxConfig.SYNC_LINK);
		plugin.onConfigChanged(e);
	}

	private List<String> types()
	{
		List<String> out = new ArrayList<>();
		for (Map<String, Object> ev : uploader.queued())
		{
			out.add((String) ev.get("type"));
		}
		return out;
	}

	private static GrandExchangeOffer offer(GrandExchangeOfferState s, int sold, int spent)
	{
		return (GrandExchangeOffer) Proxy.newProxyInstance(GrandExchangeOffer.class.getClassLoader(),
			new Class<?>[]{GrandExchangeOffer.class}, (p, m, a) ->
			{
				switch (m.getName())
				{
					case "getState":
						return s;
					case "getItemId":
						return num(m.getReturnType(), 1513);
					case "getPrice":
						return num(m.getReturnType(), 100);
					case "getTotalQuantity":
						return num(m.getReturnType(), 10);
					case "getQuantitySold":
						return num(m.getReturnType(), sold);
					case "getSpent":
						return num(m.getReturnType(), spent);
					default:
						return zero(m.getReturnType());
				}
			});
	}

	private void ge(GrandExchangeOffer o)
	{
		GrandExchangeOfferChanged e = new GrandExchangeOfferChanged();
		e.setSlot(0);
		e.setOffer(o);
		plugin.onGrandExchangeOfferChanged(e);
	}

	@Test
	public void freshLoginWithALinkSendsOneLoginEvent()
	{
		link = LINK;
		login();
		ticks(GearboxPlugin.LOGIN_SETTLE_TICKS + 3);
		assertEquals(List.of("login"), types());
	}

	@Test
	public void linkSetMidSessionStartsASessionWithoutALoginEvent()
	{
		login();
		ticks(GearboxPlugin.LOGIN_SETTLE_TICKS + 3);
		assertTrue(types().isEmpty());
		setLink(LINK);
		ticks(2);
		assertTrue(types().isEmpty());
		state = GameState.LOGIN_SCREEN;
		GameStateChanged out = new GameStateChanged();
		out.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(out);
		assertEquals(List.of("logout"), types());
	}

	@Test
	public void loginSettlingOnASkippedWorldStillOpensASessionAfterAHop()
	{
		link = LINK;
		worldType = EnumSet.of(WorldType.BETA_WORLD);
		login();
		ticks(GearboxPlugin.LOGIN_SETTLE_TICKS + 3);
		assertTrue(types().isEmpty());
		worldType = EnumSet.noneOf(WorldType.class);
		world = 302;
		login();
		ticks(2);
		state = GameState.LOGIN_SCREEN;
		GameStateChanged out = new GameStateChanged();
		out.setGameState(GameState.LOGIN_SCREEN);
		plugin.onGameStateChanged(out);
		List<String> t = types();
		assertTrue(t.toString(), t.contains("logout"));
		assertTrue(t.toString(), !t.contains("login"));
	}

	@Test
	public void firstFillAfterALinkSetMidSessionIsSent()
	{
		login();
		ticks(GearboxPlugin.LOGIN_SETTLE_TICKS + 1);
		ge(offer(GrandExchangeOfferState.BUYING, 0, 0));
		setLink(LINK);
		ticks(2);
		ge(offer(GrandExchangeOfferState.BUYING, 4, 400));
		assertEquals(List.of("ge_buy"), types());
	}

	@Test
	public void openingAnotherPlayersLogClearsSeenSlots() throws Exception
	{
		Field f = GearboxPlugin.class.getDeclaredField("builder");
		f.setAccessible(true);
		CollectionLog log = ((SnapshotBuilder) f.get(plugin)).collectionLog;
		log.slot(false, new Object[]{0, 11840, 1});
		assertTrue(log.seen());
		net.runelite.api.events.VarbitChanged e = new net.runelite.api.events.VarbitChanged();
		e.setVarbitId(net.runelite.api.gameval.VarbitID.COLLECTION_POH_HOST_BOOK_OPEN);
		e.setValue(1);
		plugin.onVarbitChanged(e);
		assertTrue(!log.seen());
	}
}
