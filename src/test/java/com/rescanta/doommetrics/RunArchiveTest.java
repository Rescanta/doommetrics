package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.time.Duration;
import java.time.Instant;
import java.util.function.BiConsumer;
import net.runelite.client.callback.ClientThread;
import org.junit.Before;
import org.junit.Test;

/** Which run is shown as the last and the best, from this session and off disk. */
public class RunArchiveTest
{
	private static final String CHARACTER = "one";
	private static final Duration LINGER = Duration.ofMinutes(5);

	private final ClientThread clientThread = mock(ClientThread.class);
	private final RunHistoryStore history = mock(RunHistoryStore.class);
	private final SavedRunStore store = mock(SavedRunStore.class);
	private final RunArchive archive = new RunArchive(clientThread, history, store);

	/** Hands over what is read from disk. */
	private BiConsumer<SavedRun, SavedRun> read;
	private int changes;

	@Before
	public void setUp()
	{
		doAnswer(call ->
		{
			call.<Runnable>getArgument(0).run();
			return null;
		}).when(clientThread).invoke(any(Runnable.class));
		doAnswer(call ->
		{
			read = call.getArgument(1);
			return null;
		}).when(store).load(any(), any());
		login(CHARACTER);
	}

	private void login(String profile)
	{
		when(history.currentProfile()).thenReturn(profile);
		archive.load(() -> changes++);
	}

	private static DelveRun run(int deepest)
	{
		return run(deepest, Instant.now());
	}

	private static DelveRun run(int deepest, Instant endedAt)
	{
		Instant start = Instant.now().minusSeconds(3600);
		DelveRun run = new DelveRun(start, 1, false);

		for (int delve = 1; delve <= deepest; delve++)
		{
			run.complete(delve, start.plusSeconds(60 * delve), null);
		}

		run.end(EndReason.FINISHED, endedAt, -1);
		return run;
	}

	@Test
	public void anEndedRunIsFiledAndShown()
	{
		DelveRun run = run(9);
		archive.add(run, CHARACTER);

		verify(history).append(argThat(record -> record.delve == 9 && !record.incomplete),
			eq(CHARACTER));
		verify(store).save(eq(CHARACTER), any());
		assertSame(run, archive.lingering(LINGER));
		assertSame(run, archive.last());
		assertSame(run, archive.best());
	}

	@Test
	public void clearingItTakesItOffTheGameScreenOnly()
	{
		DelveRun run = run(9);
		archive.add(run, CHARACTER);
		archive.clear();

		assertNull(archive.lingering(LINGER));
		assertSame(run, archive.last());

		DelveRun next = run(3);
		archive.add(next, CHARACTER);
		assertSame(next, archive.lingering(LINGER));
	}

	@Test
	public void itGoesOnItsOwnAfterAWhile()
	{
		archive.add(run(9, Instant.now().minus(LINGER)), CHARACTER);
		assertNull(archive.lingering(LINGER));
		assertNull("set not to linger", archive.lingering(Duration.ZERO));
	}

	@Test
	public void theBestIsTheDeepestAndTheNewerOfTwoAsDeep()
	{
		DelveRun deep = run(20);
		archive.add(deep, CHARACTER);
		archive.add(run(12), CHARACTER);
		assertSame(deep, archive.best());

		DelveRun again = run(20);
		archive.add(again, CHARACTER);
		assertSame(again, archive.best());
	}

	/** Walked in and straight back out: filed, but nothing to look at. */
	@Test
	public void aRunThatClearedNothingDoesNotReplaceTheLast()
	{
		DelveRun run = run(9);
		archive.add(run, CHARACTER);
		archive.add(run(0), CHARACTER);

		assertSame(run, archive.last());
		assertSame(run, archive.best());
	}

	@Test
	public void theRunsOnDiskAreShownUntilOneEnds()
	{
		read.accept(run(8).save(), run(30).save());
		assertEquals(8, archive.last().lastLevel());
		assertEquals(30, archive.best().lastLevel());

		archive.add(run(12), CHARACTER);
		assertEquals(12, archive.last().lastLevel());
		assertEquals(30, archive.best().lastLevel());
	}

	/** A run can end while the disk is still being read. */
	@Test
	public void aRunThatEndedMeanwhileIsNewerThanTheDisk()
	{
		archive.add(run(12), CHARACTER);
		read.accept(run(8).save(), run(10).save());
		archive.forgetEnded();

		assertEquals(12, archive.last().lastLevel());
		assertEquals(12, archive.best().lastLevel());
	}

	@Test
	public void anotherCharacterHasRunsOfItsOwn()
	{
		BiConsumer<SavedRun, SavedRun> late = read;
		archive.add(run(12), CHARACTER);
		login("two");
		assertNull(archive.last());
		assertNull(archive.best());

		late.accept(run(8).save(), run(30).save());
		assertNull("read for the character before", archive.best());

		// One held open across a lost connection ends as the first character's.
		archive.add(run(40), CHARACTER);
		assertNull(archive.best());
	}

	@Test
	public void theSameCharacterLoggingInAgainReadsNothing()
	{
		int before = changes;
		login(CHARACTER);
		login(null);
		assertEquals(before, changes);
		verify(store, never()).load(eq(null), any());
	}
}
