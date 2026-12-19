package com.gearbox;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.WorldType;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncScheduleTest
{
	private static final long A = 111L;
	private static final long B = 222L;
	private static final long T = 1_700_000_000_000L;

	private final Map<String, Long> saved = new HashMap<>();
	private final SyncSchedule.Store store = new SyncSchedule.Store()
	{
		@Override
		public long get(String key)
		{
			return saved.getOrDefault(key, 0L);
		}

		@Override
		public void set(String key, long value)
		{
			saved.put(key, value);
		}
	};

	private static void play(SyncSchedule s, int minutes)
	{
		for (int i = 0; i < minutes; i++)
		{
			s.played(60_000L);
		}
	}

	@Test
	public void syncNowWorksAtMostOnceAMinutePerAccount()
	{
		SyncSchedule s = new SyncSchedule(store);
		assertEquals(0, s.manualWaitMs(A, T));
		s.manualUsed(A, T);
		assertEquals(60_000L, s.manualWaitMs(A, T));
		assertEquals(1_000L, s.manualWaitMs(A, T + 59_000L));
		assertEquals(0, s.manualWaitMs(A, T + 60_000L));
		assertEquals(0, s.manualWaitMs(B, T));
	}

	@Test
	public void waitsSurviveARestartOfThePluginOrALinkEdit()
	{
		new SyncSchedule(store).manualUsed(A, T);
		SyncSchedule again = new SyncSchedule(store);
		assertEquals(30_000L, again.manualWaitMs(A, T + 30_000L));
		play(again, 30);
		assertFalse(again.autoDue(A, T + 30 * 60_000L));
		assertTrue(again.autoDue(A, T + 60 * 60_000L));
	}

	@Test
	public void automaticCheckAtMostHourlyAndOnlyAfterSomePlay()
	{
		SyncSchedule s = new SyncSchedule(store);
		play(s, 9);
		assertFalse(s.autoDue(A, T));
		play(s, 1);
		assertTrue(s.autoDue(A, T));
		s.checked(A, T);
		assertFalse(s.autoDue(A, T + 59 * 60_000L));
		assertTrue(s.autoDue(A, T + 60 * 60_000L));
	}

	@Test
	public void logoutStartsPlayTimeAgainAndAnotherAccountInheritsNothing()
	{
		SyncSchedule s = new SyncSchedule(store);
		play(s, 60);
		s.checked(A, T);
		s.manualUsed(A, T);
		s.loggedOut();
		assertFalse(s.autoDue(B, T));
		assertEquals(0, s.manualWaitMs(B, T));
		play(s, 10);
		assertTrue(s.autoDue(B, T));
		assertFalse(s.autoDue(A, T + 1_000L));
	}

	@Test
	public void nothingIsSentInTheWildernessOrOnPvpWorlds()
	{
		EnumSet<WorldType> normal = EnumSet.of(WorldType.MEMBERS);
		assertFalse(GearboxPlugin.blocked(normal, 0));
		assertTrue(GearboxPlugin.blocked(normal, 1));
		assertTrue(GearboxPlugin.blocked(EnumSet.of(WorldType.MEMBERS, WorldType.PVP), 0));
		assertTrue(GearboxPlugin.blocked(EnumSet.of(WorldType.HIGH_RISK), 0));
		assertTrue(GearboxPlugin.blocked(EnumSet.of(WorldType.DEADMAN), 0));
		assertTrue(GearboxPlugin.blocked(EnumSet.of(WorldType.PVP_ARENA), 0));
	}

	@Test
	public void collectionLogIsReadOnlyOnNormalWorlds()
	{
		assertFalse(GearboxPlugin.logExcluded(EnumSet.of(WorldType.MEMBERS)));
		assertTrue(GearboxPlugin.logExcluded(EnumSet.of(WorldType.BETA_WORLD)));
		assertTrue(GearboxPlugin.logExcluded(EnumSet.of(WorldType.PVP)));
		assertTrue(GearboxPlugin.logExcluded(EnumSet.of(WorldType.DEADMAN)));
		assertTrue(GearboxPlugin.logExcluded(EnumSet.of(WorldType.SEASONAL)));
	}
}
