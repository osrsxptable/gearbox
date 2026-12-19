package com.gearbox;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import okhttp3.OkHttpClient;

@PluginDescriptor(
	name = "Gearbox",
	description = "Sends your skills, quests, diaries, combat achievements, slayer task, collection log and worn gear to your link when you press Sync now and at most hourly if changed.",
	tags = {"gear", "sync", "account", "export", "calculator", "progress"}
)
public class GearboxPlugin extends Plugin
{
	static final int LOGIN_SETTLE_TICKS = 5;
	static final long TIMER_PERIOD_MS = 60_000L;
	/** Worlds where nothing is sent: PvP worlds, and test or temporary worlds whose data is not the real account. */
	static final Set<WorldType> SKIPPED_WORLDS = EnumSet.of(WorldType.PVP, WorldType.HIGH_RISK, WorldType.DEADMAN,
		WorldType.PVP_ARENA, WorldType.BETA_WORLD, WorldType.TOURNAMENT_WORLD, WorldType.QUEST_SPEEDRUNNING,
		WorldType.NOSAVE_MODE);

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private GearboxConfig config;
	@Inject
	private ItemManager itemManager;
	@Inject
	private OkHttpClient okHttpClient;
	@Inject
	private Gson gson;
	@Inject
	private ScheduledExecutorService executor;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private ConfigManager configManager;

	private final SnapshotBuilder builder = new SnapshotBuilder();
	private SyncSchedule schedule;
	private SnapshotUploader uploader;
	private SyncPanel panel;
	private NavigationButton navButton;
	private ScheduledFuture<?> timer;
	private int loginTick = -1;
	private Set<WorldType> worldTypes;
	private String message;
	private long lastAccount;
	/** The account that may send right now, or 0 when nothing may be sent; read by the HTTP thread. */
	private volatile long allowedAccount;
	/** The account of the upload started last; read by the HTTP thread. */
	private volatile long sendingAccount;
	/**
	 * Bumped on shutdown, logout, account change and link edit; queued client-thread work from an older generation
	 * does nothing.
	 */
	private final AtomicInteger generation = new AtomicInteger();

	@Provides
	GearboxConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(GearboxConfig.class);
	}

	@Override
	protected void startUp()
	{
		schedule = new SyncSchedule(new SyncSchedule.Store()
		{
			@Override
			public long get(String key)
			{
				Long v = configManager.getConfiguration(GearboxConfig.GROUP, key, Long.class);
				return v == null ? 0 : v;
			}

			@Override
			public void set(String key, long value)
			{
				configManager.setConfiguration(GearboxConfig.GROUP, key, value);
			}
		});
		uploader = new SnapshotUploader(okHttpClient, gson, System::currentTimeMillis,
			() -> allowedAccount != 0 && allowedAccount == sendingAccount);
		uploader.setListener(() -> later(this::refreshPanel));
		panel = new SyncPanel(() -> later(this::syncNow));
		navButton = NavigationButton.builder()
			.tooltip("Gearbox")
			.icon(icon())
			.priority(10)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		timer = executor.scheduleWithFixedDelay(() -> later(this::onTimer),
			TIMER_PERIOD_MS, TIMER_PERIOD_MS, TimeUnit.MILLISECONDS);
		later(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				loginTick = client.getTickCount();
				worldTypes = EnumSet.copyOf(client.getWorldType());
			}
			refreshPanel();
		});
	}

	@Override
	protected void shutDown()
	{
		if (timer != null)
		{
			timer.cancel(false);
			timer = null;
		}
		clientToolbar.removeNavigation(navButton);
		generation.incrementAndGet();
		allowedAccount = 0;
		uploader.setListener(() -> { });
		uploader.cancel();
		clientThread.invoke(() ->
		{
			builder.reset();
			loginTick = -1;
			worldTypes = null;
			message = null;
		});
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGGED_IN)
		{
			if (loginTick < 0)
			{
				loginTick = client.getTickCount();
			}
			Set<WorldType> now = EnumSet.copyOf(client.getWorldType());
			if (worldTypes != null && !worldTypes.equals(now))
			{
				// Another kind of world (beta, PvP, seasonal...): slots read on the old one are dropped.
				builder.collectionLog.reset();
			}
			worldTypes = now;
		}
		else
		{
			// Hopping, loading or logged out: nothing may go out until the next tick says so.
			disallow();
		}
		if (state == GameState.LOGIN_SCREEN)
		{
			// The next login may be another account: nothing read, timed or started for this one carries over.
			generation.incrementAndGet();
			loginTick = -1;
			lastAccount = 0;
			worldTypes = null;
			builder.reset();
			schedule.loggedOut();
			message = null;
			refreshPanel();
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		long account = ready() ? client.getAccountHash() : 0;
		if (account != 0 && lastAccount != 0 && account != lastAccount)
		{
			// Another account without passing the login screen: nothing carries over.
			generation.incrementAndGet();
			uploader.cancel();
			builder.reset();
			schedule.loggedOut();
		}
		if (account != 0)
		{
			lastAccount = account;
		}
		long allowed = account != 0 && !blocked() ? account : 0;
		if (allowed != allowedAccount)
		{
			allowedAccount = allowed;
			if (allowed != sendingAccount)
			{
				uploader.cancel();
			}
		}
	}

	private void disallow()
	{
		allowedAccount = 0;
		uploader.cancel();
	}

	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		if (event.getScriptId() != CollectionLog.DRAW_SCRIPT || event.getScriptEvent() == null
			|| client.getGameState() != GameState.LOGGED_IN || link() == null || logExcluded(client.getWorldType()))
		{
			return;
		}
		builder.collectionLog.slot(SnapshotBuilder.otherPlayersLog(client), event.getScriptEvent().getArguments());
	}

	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() == CollectionLog.SETUP_SCRIPT && SnapshotBuilder.otherPlayersLog(client))
		{
			builder.collectionLog.reset();
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		if (event.getVarbitId() == VarbitID.COLLECTION_POH_HOST_BOOK_OPEN && event.getValue() != 0)
		{
			// Another player's log is opening: slots drawn just before the flag flipped may be theirs.
			builder.collectionLog.reset();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (GearboxConfig.GROUP.equals(event.getGroup()) && GearboxConfig.SYNC_LINK.equals(event.getKey()))
		{
			// The saved send times stay: a new link never allows an earlier send.
			generation.incrementAndGet();
			uploader.clear();
			later(() ->
			{
				message = null;
				refreshPanel();
			});
		}
	}

	/** Every minute: counts play time and runs the hourly check when due. Nothing is retried. */
	private void onTimer()
	{
		SyncLink link = link();
		if (link != null && !uploader.refused(link) && ready())
		{
			schedule.played(TIMER_PERIOD_MS);
			long account = client.getAccountHash();
			long now = System.currentTimeMillis();
			if (!blocked() && schedule.autoDue(account, now))
			{
				sync(false);
			}
		}
		refreshPanel();
	}

	/** The "Sync now" button. Client thread. */
	private void syncNow()
	{
		long now = System.currentTimeMillis();
		long account = client.getAccountHash();
		if (link() == null)
		{
			message = "Paste your Sync link in the Gearbox settings first.";
		}
		else if (!ready())
		{
			message = "Log in first.";
		}
		else if (blocked())
		{
			message = "Nothing is sent in the Wilderness or on PvP worlds.";
		}
		else if (schedule.manualWaitMs(account, now) > 0)
		{
			message = "Wait " + ((schedule.manualWaitMs(account, now) + 999) / 1000) + " s before syncing again.";
		}
		else
		{
			sync(true);
		}
		refreshPanel();
	}

	/** Builds and sends one snapshot; null when the gear could not be read yet. */
	private SnapshotUploader.Result sync(boolean manual)
	{
		int gen = generation.get();
		Map<String, Object> snapshot = builder.build(client, this::isPlaceholder, System.currentTimeMillis());
		if (gen != generation.get())
		{
			// Shut down, logged out or the link changed while it was being built: nothing is sent.
			return null;
		}
		if (snapshot == null)
		{
			if (manual)
			{
				message = "Your gear is not readable yet. Try again in a moment.";
			}
			return null;
		}
		long account = client.getAccountHash();
		allowedAccount = account;
		sendingAccount = account;
		// The cooldowns start when the request really leaves, on the HTTP thread (saved settings only).
		Runnable leaving = manual
			? () -> schedule.manualUsed(account, System.currentTimeMillis())
			: () -> schedule.checked(account, System.currentTimeMillis());
		SnapshotUploader.Result result = uploader.send(account, link(), snapshot, leaving);
		if (!manual && result == SnapshotUploader.Result.UNCHANGED)
		{
			// Nothing to send: the next automatic check is an hour away.
			schedule.checked(account, System.currentTimeMillis());
		}
		if (manual)
		{
			switch (result)
			{
				case SENT:
					// The last-sync line shows the result once the answer comes.
					message = null;
					break;
				case UNCHANGED:
					message = "Nothing changed since the last sync.";
					break;
				case BUSY:
					message = "The last sync is still running.";
					break;
				default:
					message = "The server refused this link. Check it in the settings.";
					break;
			}
		}
		return result;
	}

	private void refreshPanel()
	{
		if (panel == null || uploader == null)
		{
			return;
		}
		SyncLink link = link();
		long[] last = ready() ? uploader.lastResults(client.getAccountHash()) : new long[]{0, 0};
		String lastText = SyncStatus.footer(link != null, uploader.refused(link), last[0], last[1],
			System.currentTimeMillis());
		String autoText = null;
		String nextText = null;
		if (link != null && ready())
		{
			long left = schedule.autoLeftMs(client.getAccountHash(), System.currentTimeMillis());
			autoText = blocked() ? "Paused in the Wilderness and on PvP worlds."
				: "Next automatic check in about " + Math.max(1, (left + 59_999L) / 60_000L) + " min.";
			nextText = SyncStatus.nextStep(builder.collectionLog.seen());
		}
		panel.show(message, lastText, autoText, nextText);
	}

	/** Queues work on the client thread that is dropped if the generation moved on before it runs. */
	private void later(Runnable task)
	{
		int gen = generation.get();
		clientThread.invokeLater(() ->
		{
			if (gen == generation.get())
			{
				task.run();
			}
		});
	}

	private SyncLink link()
	{
		return SyncLink.parse(config.syncLink());
	}

	/** Logged in, settled after login, with a readable player and account. */
	private boolean ready()
	{
		Player player = client.getLocalPlayer();
		return loginTick >= 0 && client.getTickCount() - loginTick >= LOGIN_SETTLE_TICKS
			&& client.getGameState() == GameState.LOGGED_IN && client.getRealSkillLevel(Skill.HITPOINTS) > 0
			&& player != null && player.getName() != null && client.getAccountHash() != -1
			&& client.getAccountHash() != 0;
	}

	private boolean blocked()
	{
		return blocked(client.getWorldType(), client.getVarbitValue(VarbitID.INSIDE_WILDERNESS));
	}

	/** True in the Wilderness, on a PvP world, or on a world whose data is not the real account. */
	static boolean blocked(Set<WorldType> worldTypes, int insideWilderness)
	{
		return insideWilderness != 0 || worldExcluded(worldTypes);
	}

	/** Collection log slots are read only on normal worlds: never on excluded or seasonal ones. */
	static boolean logExcluded(Set<WorldType> worldTypes)
	{
		return worldExcluded(worldTypes) || worldTypes.contains(WorldType.SEASONAL);
	}

	/** PvP worlds and test or temporary worlds: nothing is sent. */
	static boolean worldExcluded(Set<WorldType> worldTypes)
	{
		if (worldTypes == null)
		{
			return true;
		}
		for (WorldType type : worldTypes)
		{
			if (SKIPPED_WORLDS.contains(type))
			{
				return true;
			}
		}
		return false;
	}

	private boolean isPlaceholder(int itemId)
	{
		return itemManager.getItemComposition(itemId).getPlaceholderTemplateId() != -1;
	}

	/** A small drawn icon for the side panel button, so the plugin ships no image file. */
	private static BufferedImage icon()
	{
		BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(220, 170, 60));
		g.setStroke(new BasicStroke(2f));
		g.drawOval(3, 3, 10, 10);
		for (int i = 0; i < 8; i++)
		{
			double a = Math.PI / 4 * i;
			g.drawLine((int) Math.round(8 + 5 * Math.cos(a)), (int) Math.round(8 + 5 * Math.sin(a)),
				(int) Math.round(8 + 7 * Math.cos(a)), (int) Math.round(8 + 7 * Math.sin(a)));
		}
		g.fillOval(6, 6, 4, 4);
		g.dispose();
		return img;
	}
}
