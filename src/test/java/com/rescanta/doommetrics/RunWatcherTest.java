package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.callback.ClientThread;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/** Trips told by the game's own signals: chat lines, varplayers, the boss, deaths and logouts. */
public class RunWatcherTest
{
	private static final String CHARACTER = "one";

	private final Client client = mock(Client.class);
	private final RunHistoryStore history = mock(RunHistoryStore.class);
	private final DoomMetricsConfig config = mock(DoomMetricsConfig.class);
	private final RunWatcher runs =
		new RunWatcher(client, mock(ClientThread.class), config, history);

	private final List<DelveRun> started = new ArrayList<>();
	private final List<DelveRun> ended = new ArrayList<>();
	private final List<String> endedProfiles = new ArrayList<>();
	private final List<DelveRun> savedClosed = new ArrayList<>();
	private final List<Integer> cleared = new ArrayList<>();
	private final List<Duration> away = new ArrayList<>();

	/** The time of day, which moves with the ticks. */
	private Instant now = Instant.parse("2026-01-01T12:00:00Z");
	private MockedStatic<Instant> clock;

	private final RunWatcher.Listener listener = new RunWatcher.Listener()
	{
		@Override
		public void runStarted(DelveRun run, Instant from)
		{
			started.add(run);
		}

		@Override
		public void delveCleared(DelveRun run, DelveRun.Split split)
		{
			cleared.add(split.level);
		}

		@Override
		public void timeAway(Instant from, Instant to)
		{
			away.add(Duration.between(from, to));
		}

		@Override
		public void runEnded(DelveRun run, String profile)
		{
			ended.add(run);
			endedProfiles.add(profile);
		}

		@Override
		public CompletableFuture<Void> saveClosed(DelveRun run, String profile)
		{
			savedClosed.add(run);
			return CompletableFuture.completedFuture(null);
		}
	};

	@Before
	public void setUp()
	{
		clock = mockStatic(Instant.class, CALLS_REAL_METHODS);
		clock.when(Instant::now).thenAnswer(call -> now);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(history.currentProfile()).thenReturn(CHARACTER);
		runs.start(listener);
	}

	@After
	public void tearDown()
	{
		clock.close();
	}

	private void start(int delve)
	{
		runs.delveMessage(DelveMessage.parse("Delve level: " + number(delve)));
	}

	private void clear(int delve)
	{
		runs.delveMessage(DelveMessage.parse("Delve level: " + number(delve)
			+ " duration: 1:05.40. Personal best: 0:37.80"));
	}

	private static String number(int delve)
	{
		return delve > 8 ? "8+ (" + delve + ")" : Integer.toString(delve);
	}

	/** Every delve from the first to {@code deepest}, cleared. */
	private void trip(int deepest)
	{
		for (int delve = 1; delve <= deepest; delve++)
		{
			start(delve);
			varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, delve - 1);
			clear(delve);
		}
	}

	private void varp(int id, int value)
	{
		when(client.getVarpValue(id)).thenReturn(value);
		runs.varpChanged(id, value);
	}

	private void ticks(int count)
	{
		for (int i = 0; i < count; i++)
		{
			now = now.plusMillis(DoomFormat.TICK_MILLIS);
			runs.tick();
		}
	}

	private void minutes(int count)
	{
		now = now.plusSeconds(60 * count);
	}

	private void leave()
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getParam1()).thenReturn(InterfaceID.DomEndLevelUi.BTN_LEAVE);
		when(entry.getOption()).thenReturn("Leave");
		runs.claims.menuOptionClicked(new MenuOptionClicked(entry));
	}

	private void assertEnded(EndReason reason, int deepest)
	{
		assertNull(runs.run());
		assertEquals(1, ended.size());
		assertEquals(reason, ended.get(0).getEndReason());
		assertEquals(deepest, ended.get(0).lastLevel());
	}

	@Test
	public void aTripIsOneRunFromDelveOneToLeaving()
	{
		trip(9);
		assertEquals(1, started.size());
		assertEquals(9, cleared.size());
		assertFalse(runs.run().isPartial());

		leave();
		assertEnded(EndReason.FINISHED, 9);
	}

	/** Left without the end level panel: the game's delve counter going to 0 says so. */
	@Test
	public void theDelveCounterGoingToZeroEndsTheRun()
	{
		trip(3);
		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 0);
		assertEnded(EndReason.FINISHED, 3);
	}

	@Test
	public void theCounterIsZeroForAllOfDelveOne()
	{
		start(1);
		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 0);
		assertNotNull(runs.run());
	}

	@Test
	public void aRepeatedClearIsLeftOut()
	{
		trip(2);
		clear(2);
		assertEquals(2, cleared.size());
	}

	@Test
	public void goingInAgainIsANewRun()
	{
		trip(2);
		start(1);
		assertEquals(2, started.size());
		assertEquals(1, ended.size());
		assertEquals(EndReason.FINISHED, ended.get(0).getEndReason());
		assertEquals(2, ended.get(0).lastLevel());
		assertSame(started.get(1), runs.run());
	}

	@Test
	public void aDeathEndsTheRunOnceNoClearCameWithIt()
	{
		trip(4);
		start(5);
		runs.playerDied();
		ticks(RunWatcher.DEATH_SETTLE_TICKS - 1);
		assertNotNull(runs.run());

		ticks(1);
		assertEnded(EndReason.DIED, 4);
		assertEquals(5, ended.get(0).getDiedOnLevel());
	}

	/** The boss died to the same tick's hits, so the delve is cleared and the run still ended. */
	@Test
	public void aClearJustAfterADeathCounts()
	{
		trip(4);
		start(5);
		runs.playerDied();
		ticks(3);
		clear(5);
		ticks(RunWatcher.DEATH_SETTLE_TICKS);

		assertEnded(EndReason.DIED, 5);
		assertEquals(5, ended.get(0).getDiedOnLevel());
	}

	/** Respawning zeroes the delve counter before the wait for a clear is over. */
	@Test
	public void aRunEndedAnyOtherWayAfterADeathStillDied()
	{
		trip(4);
		start(5);
		runs.playerDied();
		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 0);

		assertEnded(EndReason.DIED, 4);
		assertEquals(5, ended.get(0).getDiedOnLevel());
	}

	@Test
	public void theWaitAfterADeathIsNotStartedOver()
	{
		trip(4);
		runs.playerDied();
		ticks(RunWatcher.DEATH_SETTLE_TICKS / 2);
		runs.playerDied();
		ticks(RunWatcher.DEATH_SETTLE_TICKS / 2);
		assertEnded(EndReason.DIED, 4);
	}

	@Test
	public void aRunWithNoClearIsGivenUpOnOnceOutside()
	{
		// The load on the way in is not the one on the way out.
		runs.gameStateChanged(GameState.LOADING);
		start(1);
		ticks(2 * RunWatcher.ABANDON_TICKS);
		assertNotNull("the jump prompt can be left open for as long as it takes", runs.run());

		runs.gameStateChanged(GameState.LOADING);
		ticks(RunWatcher.ABANDON_TICKS + 1);
		assertEnded(EndReason.ABANDONED, 0);
	}

	@Test
	public void aRunWithTheBossThereIsNotGivenUpOn()
	{
		start(1);
		runs.gameStateChanged(GameState.LOADING);
		runs.bossSpawned();
		ticks(2 * RunWatcher.ABANDON_TICKS);
		assertNotNull(runs.run());

		runs.bossDespawned();
		ticks(RunWatcher.ABANDON_TICKS + 1);
		assertNull(runs.run());
	}

	/** A despawn is not told across a scene load. */
	@Test
	public void theBossIsGoneOnceTheSceneLoads()
	{
		start(1);
		runs.bossSpawned();
		runs.gameStateChanged(GameState.LOADING);
		ticks(RunWatcher.ABANDON_TICKS + 1);
		assertEnded(EndReason.ABANDONED, 0);
	}

	@Test
	public void aRunWithAClearIsNeverGivenUpOn()
	{
		trip(2);
		runs.gameStateChanged(GameState.LOADING);
		ticks(2 * RunWatcher.ABANDON_TICKS);
		assertNotNull(runs.run());
	}

	@Test
	public void aPlayerAlreadyInTheCaveIsPickedUp()
	{
		when(client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP)).thenReturn(6);
		ticks(1);

		assertTrue(runs.run().isPartial());
		assertEquals(7, runs.run().currentLevel());
	}

	/** On delve 1 the counter reads 0 as it does outside, but the boss is there. */
	@Test
	public void aPlayerOnDelveOneIsPickedUpByTheBoss()
	{
		ticks(1);
		assertNull(runs.run());

		runs.bossSpawned();
		ticks(1);
		assertEquals(1, runs.run().currentLevel());
	}

	@Test
	public void aFirstDelveSeenOnlyByItsClearCounts()
	{
		clear(6);
		assertTrue(runs.run().isPartial());
		assertEquals(6, runs.run().lastLevel());
	}

	/** Picked up between a delve's chat line and the varp moving. */
	@Test
	public void aRunPickedUpADelveShortCatchesUp()
	{
		when(client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP)).thenReturn(5);
		ticks(1);
		assertEquals(6, runs.run().currentLevel());

		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 6);
		assertEquals(7, runs.run().currentLevel());
	}

	@Test
	public void aRunStartsWhenTheGamesOwnClockDoes()
	{
		start(1);
		ticks(3);
		runs.varpChanged(VarPlayerID.DOM_LEVEL_START_TIME, 1);
		assertEquals(Duration.ZERO, runs.run().liveElapsed(now));
	}

	/** A joined run cannot be older than the login. */
	@Test
	public void aJoinedRunIsBoundedByTheLoginSeen()
	{
		runs.gameStateChanged(GameState.LOGGING_IN);
		runs.gameStateChanged(GameState.LOGGED_IN);
		Instant login = now;
		minutes(20);
		runs.gameStateChanged(GameState.LOADING);
		runs.gameStateChanged(GameState.LOGGED_IN);

		when(client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP)).thenReturn(6);
		ticks(1);
		clear(7);
		assertEquals(Duration.between(login, now), runs.run().pbElapsed());
	}

	private void loseConnection()
	{
		runs.gameStateChanged(GameState.CONNECTION_LOST);
		runs.gameStateChanged(GameState.LOGIN_SCREEN);

		// Every Doom varp is sent as 0 on the way back in, and then as it is.
		runs.varpChanged(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 0);
		assertNotNull("held open", runs.run());
		runs.gameStateChanged(GameState.LOGGING_IN);
		runs.gameStateChanged(GameState.LOGGED_IN);
	}

	@Test
	public void aRunCarriesOnAcrossALostConnection()
	{
		trip(5);
		DelveRun before = runs.run();
		loseConnection();
		ticks(2 * ResumeCheck.GRACE_TICKS);

		assertSame(before, runs.run());
		start(6);
		assertEquals(1, started.size());
	}

	@Test
	public void comingBackOutsideEndsTheRunHeldOpen()
	{
		trip(5);
		when(client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP)).thenReturn(0);
		loseConnection();
		ticks(ResumeCheck.GRACE_TICKS);
		assertEnded(EndReason.FINISHED, 5);
	}

	@Test
	public void comingBackAsAnotherCharacterEndsTheRunHeldOpen()
	{
		trip(5);
		loseConnection();
		when(history.currentProfile()).thenReturn("two");
		runs.profileChanged();

		assertEnded(EndReason.FINISHED, 5);
		assertEquals("filed under who made it", CHARACTER, endedProfiles.get(0));
		assertEquals("idle profile follows who is logged in", "two", runs.profile());
	}

	@Test
	public void aRunIsHeldOpenAcrossAHopToo()
	{
		trip(5);
		runs.gameStateChanged(GameState.HOPPING);
		runs.varpChanged(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 0);
		assertNotNull(runs.run());
	}

	@Test
	public void aRunStillBeingPlayedDoesNotGoByTheProfile()
	{
		trip(5);
		when(history.currentProfile()).thenReturn("two");
		runs.profileChanged();
		assertNotNull(runs.run());
	}

	/** Turned off on delve 6, and on again {@code clearsSince} clears later on {@code delve}. */
	private DelveRun turnOffAndOn(int clearsSince, int delve)
	{
		when(client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS)).thenReturn(1000);
		trip(5);
		start(6);
		DelveRun before = runs.run();
		runs.stop();
		assertNull(runs.run());
		verify(history).holdPending(argThat(record -> record.incomplete && record.delve == 5),
			eq(CHARACTER));

		when(client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS)).thenReturn(1000 + clearsSince);
		when(client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP)).thenReturn(delve - 1);
		runs.start(listener);
		ticks(1);
		return before;
	}

	@Test
	public void aRunIsCarriedOnWhenThePluginIsTurnedBackOn()
	{
		assertSame(turnOffAndOn(2, 8), runs.run());
		verify(history).dropPending();
		assertEquals(8, runs.run().currentLevel());
	}

	/** The delves cleared since don't fit, so this is another trip. */
	@Test
	public void aRunFromAnotherTripIsNotCarriedOn()
	{
		DelveRun before = turnOffAndOn(9, 3);
		assertTrue(before != runs.run() && runs.run().isPartial());
		assertSettled();
	}

	/** The record held for a run is in the history. The first release is the plugin's start up. */
	private void assertSettled()
	{
		verify(history, never()).dropPending();
		verify(history, times(2)).releasePending();
	}

	private void turnOff()
	{
		when(client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS)).thenReturn(1000);
		runs.stop();
	}

	@Test
	public void aRunIsNotCarriedOnByAnotherCharacter()
	{
		trip(5);
		start(6);
		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 5);
		DelveRun before = runs.run();
		turnOff();
		when(history.currentProfile()).thenReturn("two");
		runs.start(listener);
		ticks(1);
		assertTrue(before != runs.run());
		assertSettled();
	}

	/** Its delve cannot be told apart from another trip's by then. */
	@Test
	public void aRunTurnedOffAtTheLoginScreenIsNotCarriedOn()
	{
		trip(5);
		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		turnOff();
		runs.start(listener);
		assertSettled();
	}

	/** The varp is a delve short between two, which only a trip's own clock tells from another. */
	@Test
	public void aRunTurnedOffBetweenDelvesIsCarriedOn()
	{
		trip(5);
		DelveRun before = runs.run();
		turnOff();
		runs.start(listener);
		when(client.getVarpValue(VarPlayerID.DOM_LAST_LEVEL_DURATION)).thenReturn(100);
		when(client.getVarpValue(VarPlayerID.DOM_TOTAL_DURATION)).thenReturn(500);
		ticks(1);
		assertSame(before, runs.run());
	}

	@Test
	public void aDelveShortOutsideAClearIsAnotherTrip()
	{
		trip(5);
		DelveRun before = runs.run();
		turnOff();
		runs.start(listener);
		when(client.getVarpValue(VarPlayerID.DOM_TOTAL_DURATION)).thenReturn(500);
		ticks(1);
		assertTrue(before != runs.run());
	}

	@Test
	public void delveOneIsAlwaysAnotherTrip()
	{
		trip(1);
		DelveRun before = runs.run();
		turnOff();
		runs.start(listener);
		when(client.getVarpValue(VarPlayerID.DOM_LAST_LEVEL_DURATION)).thenReturn(100);
		when(client.getVarpValue(VarPlayerID.DOM_TOTAL_DURATION)).thenReturn(500);
		start(1);
		assertTrue(before != runs.run());
	}

	@Test
	public void aClearCarriesARunOnToo()
	{
		trip(5);
		start(6);
		DelveRun before = runs.run();
		turnOff();
		runs.start(listener);
		clear(6);
		assertSame(before, runs.run());
		assertEquals(6, runs.run().lastLevel());
	}

	/** Turned on while logging in: the counters come a moment later. */
	@Test
	public void aRunWaitsForTheDelveCounterToBeCarriedOn()
	{
		trip(5);
		start(6);
		varp(VarPlayerID.DOM_CURRENT_LEVEL_TEMP, 5);
		DelveRun before = runs.run();
		turnOff();
		when(client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS)).thenReturn(0);
		runs.start(listener);
		ticks(3);
		assertNull(runs.run());

		when(client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS)).thenReturn(1000);
		ticks(1);
		assertSame(before, runs.run());
	}

	@Test
	public void discardingSettlesTheRunHeldToo()
	{
		trip(5);
		turnOff();
		runs.start(listener);
		runs.discard();
		assertSettled();
	}

	@Test
	public void closingTheClientWritesTheRunDownAsIncomplete()
	{
		trip(5);
		runs.closeClient();
		verify(history).append(argThat(record -> record.incomplete && record.delve == 5
			&& record.end == EndReason.ABANDONED), eq(CHARACTER));
	}

	@Test
	public void closingTheClientJustAfterADeathWritesTheDeath()
	{
		when(history.append(any(), any())).thenReturn(CompletableFuture.completedFuture(null));
		trip(5);
		start(6);
		runs.playerDied();
		runs.closeClient();
		verify(history).append(argThat(record -> !record.incomplete && record.diedOn == 6
			&& record.end == EndReason.DIED), eq(CHARACTER));
		assertEquals(1, savedClosed.size());
		assertEquals(EndReason.DIED, savedClosed.get(0).getEndReason());
		assertEquals(6, savedClosed.get(0).getDiedOnLevel());
	}

	@Test
	public void aRunWithNoClearLeavesNothingBehind()
	{
		start(1);
		runs.closeClient();
		runs.stop();
		verify(history, never()).append(any(), any());
		verify(history, never()).holdPending(any(), any());
	}

	/** The run is thrown away, and the player is picked up afresh on the next tick. */
	@Test
	public void aDiscardedRunIsNotAnEndedOne()
	{
		trip(5);
		runs.discard();
		assertNull(runs.run());
		assertTrue(ended.isEmpty());

		ticks(1);
		assertTrue(runs.run().isPartial());
	}

	private void ignoreAfk()
	{
		when(config.ignoreAfkTime()).thenReturn(true);
		when(config.afkMinutes()).thenReturn(5);
		runs.afkChanged();
	}

	@Test
	public void aLongWaitForTheBossIsTimeAway()
	{
		ignoreAfk();
		trip(2);
		start(3);
		minutes(10);
		runs.bossSpawned();
		assertEquals(1, away.size());

		// With the boss there, it is a long fight.
		clear(3);
		start(4);
		runs.bossSpawned();
		minutes(10);
		leave();
		assertEquals(1, away.size());
	}

	@Test
	public void leavingAfterALongWaitIsTimeAway()
	{
		trip(2);
		ignoreAfk();
		minutes(10);
		leave();
		assertEquals(1, away.size());
	}

	@Test
	public void aShortWaitIsNot()
	{
		ignoreAfk();
		trip(2);
		minutes(4);
		leave();
		assertTrue(away.isEmpty());
	}

	/** Joined mid-fight, so there is no wait to measure. */
	@Test
	public void aRunJoinedWithTheBossThereIsNotWaiting()
	{
		ignoreAfk();
		runs.bossSpawned();
		ticks(1);
		minutes(10);
		runs.bossSpawned();
		assertTrue(away.isEmpty());
	}
}
