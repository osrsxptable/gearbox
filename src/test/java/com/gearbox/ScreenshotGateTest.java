package com.gearbox;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.WorldType;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.ui.DrawManager;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okhttp3.OkHttpClient;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** When a screenshot is taken or refused, driven through the plugin with a stand-in client. */
public class ScreenshotGateTest
{
	private static final String TOKEN = "0123456789abcdef0123456789abcdef";
	private static final long MINUTE = 60_000L;

	private final GearboxPlugin plugin = new GearboxPlugin();
	private final Set<Integer> open = new HashSet<>();
	private final List<Consumer<Image>> frames = new ArrayList<>();
	private EnumSet<WorldType> worldType = EnumSet.of(WorldType.MEMBERS);
	private boolean pvp;
	private String link = "https://example.test/ingest?token=" + TOKEN;
	private int tick = 100;
	private long now = 10_000_000L;
	private Player me;
	private final boolean[] chatHidden = {false};
	private final Widget chat = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
		(p, m, a) ->
		{
			if ("setHidden".equals(m.getName()))
			{
				chatHidden[0] = (Boolean) a[0];
				return p;
			}
			return "isHidden".equals(m.getName()) ? chatHidden[0] : zero(m.getReturnType());
		});
	private Screenshots shots;

	@Before
	public void setUp() throws Exception
	{
		me = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
			(p, m, a) -> "getName".equals(m.getName()) ? "Me" : zero(m.getReturnType()));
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
						return GameState.LOGGED_IN;
					case "getLocalPlayer":
						return me;
					case "getWorldType":
						return worldType;
					case "getVarbitValue":
						return pvp && ((Integer) a[0] == VarbitID.INSIDE_WILDERNESS
							|| (Integer) a[0] == VarbitID.PVP_AREA_CLIENT) ? 1 : 0;
					case "isMenuOpen":
						return pvp;
					case "getWidget":
						if (a.length == 1)
						{
							return a[0].equals(InterfaceID.Chatbox.CHATAREA) ? chat : null;
						}
						return open.contains((Integer) a[0]) ? widget() : null;
					default:
						return zero(m.getReturnType());
				}
			});
		GearboxConfig config = (GearboxConfig) Proxy.newProxyInstance(GearboxConfig.class.getClassLoader(),
			new Class<?>[]{GearboxConfig.class}, (p, m, a) ->
			{
				switch (m.getName())
				{
					case "syncLink":
						return link;
					case "screenshots":
						return true;
					case "screenshotsPerHour":
						return 6;
					default:
						return zero(m.getReturnType());
				}
			});
		shots = new Screenshots(new OkHttpClient(), () -> now);
		set("client", client);
		set("config", config);
		set("shots", shots);
		set("uploader", new SnapshotUploader(new OkHttpClient(), new com.google.gson.Gson(), () -> -1L));
		set("loginTick", 0);
		set("drawManager", new DrawManager()
		{
			@Override
			public void requestNextFrameListener(Consumer<Image> listener)
			{
				frames.add(listener);
			}
		});
		set("clientThread", new ClientThread()
		{
			@Override
			public void invokeAtTickEnd(Runnable r)
			{
				r.run();
			}

			@Override
			public void invoke(Runnable r)
			{
				r.run();
			}
		});
	}

	private static Widget widget()
	{
		return (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class},
			(p, m, a) -> zero(m.getReturnType()));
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
		return null;
	}

	private void set(String name, Object value) throws Exception
	{
		Field f = GearboxPlugin.class.getDeclaredField(name);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	private void shoot(String kind) throws Exception
	{
		Method shoot = GearboxPlugin.class.getDeclaredMethod("shoot", String.class, String.class);
		shoot.setAccessible(true);
		shoot.invoke(plugin, kind, null);
	}

	private void nextTick()
	{
		tick++;
		plugin.onGameTick(new GameTick());
	}

	private void openTradeConfirm()
	{
		open.add(InterfaceID.TRADECONFIRM);
		WidgetLoaded loaded = new WidgetLoaded();
		loaded.setGroupId(InterfaceID.TRADECONFIRM);
		plugin.onWidgetLoaded(loaded);
	}

	private void closeTradeConfirm()
	{
		open.remove(InterfaceID.TRADECONFIRM);
		plugin.onWidgetClosed(new WidgetClosed(InterfaceID.TRADECONFIRM, 0, true));
	}

	@Test
	public void shotIsTakenInTheWildernessOnAPvpWorldWithAMenuOpen() throws Exception
	{
		pvp = true;
		worldType = EnumSet.of(WorldType.MEMBERS, WorldType.PVP, WorldType.HIGH_RISK);
		shoot("death");
		assertEquals(1, frames.size());
	}

	@Test
	public void bankPinKeypadBlocksAShotAndKeepsTheReservation() throws Exception
	{
		open.add(InterfaceID.BANKPIN_KEYPAD);
		shoot("death");
		assertEquals(0, frames.size());
		assertTrue(shots.reserve(6));
	}

	@Test
	public void tradeConfirmScreenIsShotOncePerTrade() throws Exception
	{
		openTradeConfirm();
		assertEquals("no shot before the screen has drawn for a tick", 0, frames.size());
		nextTick();
		assertEquals(1, frames.size());
		now += 2 * MINUTE;
		nextTick();
		openTradeConfirm();
		nextTick();
		assertEquals("same trade, no second shot", 1, frames.size());
		closeTradeConfirm();

		now += 2 * MINUTE;
		openTradeConfirm();
		nextTick();
		assertEquals("a new trade gets its own shot", 2, frames.size());
	}

	@Test
	public void tradeShotIsSentAsPlayerTrade() throws Exception
	{
		BlockingQueue<Request> sent = new LinkedBlockingQueue<>();
		OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
		{
			sent.add(chain.request());
			return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
				.body(ResponseBody.create(null, "")).build();
		}).build();
		shots = new Screenshots(http, () -> now);
		set("shots", shots);
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
		try
		{
			set("executor", executor);
			openTradeConfirm();
			nextTick();
			assertEquals(1, frames.size());
			frames.get(0).accept(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
			Request r = sent.poll(5, TimeUnit.SECONDS);
			assertTrue(r != null);
			Buffer body = new Buffer();
			r.body().writeTo(body);
			String text = body.readUtf8();
			assertTrue(text.contains("name=\"kind\"\r\nContent-Length: 12\r\n\r\nplayer_trade\r\n"));
			assertTrue(text.contains("filename=\"player_trade.jpg\""));
		}
		finally
		{
			executor.shutdownNow();
		}
	}

	@Test
	public void chatComesBackWhenTheFrameNeverArrives() throws Exception
	{
		List<Runnable> uploads = new ArrayList<>();
		ScheduledExecutorService executor = (ScheduledExecutorService) Proxy.newProxyInstance(
			ScheduledExecutorService.class.getClassLoader(), new Class<?>[]{ScheduledExecutorService.class},
			(p, m, a) ->
			{
				if ("execute".equals(m.getName()))
				{
					uploads.add((Runnable) a[0]);
				}
				return zero(m.getReturnType());
			});
		set("executor", executor);
		shoot("death");
		assertTrue("chat hidden for the shot", chatHidden[0]);
		nextTick();
		assertTrue(chatHidden[0]);
		nextTick();
		assertTrue("chat is back after the wait", !chatHidden[0]);
		frames.get(0).accept(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
		assertEquals("a frame after the wait is not sent", 0, uploads.size());

		now += 2 * Screenshots.MIN_GAP_MS;
		shoot("death");
		assertTrue(chatHidden[0]);
		frames.get(1).accept(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
		assertTrue("chat is back after the frame", !chatHidden[0]);
		assertEquals(1, uploads.size());
	}

	@Test
	public void keypadOpenedBeforeTheFrameDropsIt() throws Exception
	{
		List<Runnable> uploads = new ArrayList<>();
		set("executor", Proxy.newProxyInstance(ScheduledExecutorService.class.getClassLoader(),
			new Class<?>[]{ScheduledExecutorService.class}, (p, m, a) ->
			{
				if ("execute".equals(m.getName()))
				{
					uploads.add((Runnable) a[0]);
				}
				return zero(m.getReturnType());
			}));
		shoot("level");
		assertEquals(1, frames.size());
		assertTrue(chatHidden[0]);
		open.add(InterfaceID.BANKPIN_KEYPAD);
		frames.get(0).accept(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
		assertEquals("no upload of a frame with the keypad", 0, uploads.size());
		assertTrue("chat is back", !chatHidden[0]);
		open.remove(InterfaceID.BANKPIN_KEYPAD);
		now += Screenshots.MIN_GAP_MS;
		assertTrue("the reservation was released", shots.reserve(6));
	}

	@Test
	public void tradeShotIsSkippedIfTheScreenClosedFirst() throws Exception
	{
		openTradeConfirm();
		closeTradeConfirm();
		nextTick();
		assertEquals(0, frames.size());
	}

	@Test
	public void bankPinBlocksATradeShot() throws Exception
	{
		open.add(InterfaceID.BANKPIN_KEYPAD);
		openTradeConfirm();
		nextTick();
		assertEquals(0, frames.size());
	}
}
