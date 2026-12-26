package com.rescanta.doommetrics;

import com.google.gson.Gson;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** A run written to disk has to come back drawing exactly what it drew before. */
public class SavedRunTest
{
	private static final Instant START = Instant.parse("2026-12-17T17:52:20Z");

	private final Gson gson = new Gson();

	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private ScheduledExecutorService executor;

	@Before
	public void startExecutor()
	{
		executor = Executors.newSingleThreadScheduledExecutor();
	}

	@After
	public void stopExecutor()
	{
		executor.shutdownNow();
	}

	private static Instant at(long seconds)
	{
		return START.plusSeconds(seconds);
	}

	/** Ten delves a minute apart, a long wait cut out of the sixth, ending as {@code end}. */
	private static DelveRun ended(int deepest, EndReason end)
	{
		DelveRun run = new DelveRun(START, 1, false);
		run.setAfkAfter(Duration.ofMinutes(3));
		long now = 0;

		for (int level = 1; level <= deepest; level++)
		{
			if (level > 1)
			{
				now += 5;
				run.enterLevel(level, at(now));
			}

			// Delve 6 waits ten minutes for its boss, all but one of them time away.
			now += level == 6 ? 600 : 3;
			run.bossAppeared(at(now));
			run.recordCombat(CombatMetric.BLOOD_BARRAGE_HEAL, level * 10L, at(now));
			now += 52;
			run.complete(level, at(now), Duration.ofMillis(51_600));
			run.recordCombat(CombatMetric.ZCB_DAMAGE, 7, at(now));
		}

		run.end(end, at(now + 9), end == EndReason.DIED ? deepest + 1 : -1);
		return run;
	}

	private DelveRun roundTrip(DelveRun run)
	{
		return DelveRun.restore(gson.fromJson(gson.toJson(run.save()), SavedRun.class));
	}

	@Test
	public void aRunComesBackDrawingTheSame()
	{
		DelveRun original = ended(10, EndReason.FINISHED);
		DelveRun restored = roundTrip(original);

		assertNotNull(restored);
		assertTrue(restored.isFinished());
		assertEquals(EndReason.FINISHED, restored.getEndReason());
		assertEquals(original.getEndedAt(), restored.getEndedAt());
		assertEquals(10, restored.lastLevel());
		assertEquals(original.clearedElapsed(), restored.clearedElapsed());
		assertEquals(original.fullPace(), restored.fullPace());
		assertEquals(original.runToTarget(5, Instant.now()), restored.runToTarget(5, Instant.now()));
		assertEquals(original.getCombat().m, restored.getCombat().m);

		RunDetail before = RunDetail.of(original);
		RunDetail after = RunDetail.of(restored);
		List<RunDetail.Delve> was = before.delves();
		List<RunDetail.Delve> is = after.delves();

		assertEquals(was.size(), is.size());

		for (int i = 0; i < was.size(); i++)
		{
			assertEquals(was.get(i).level, is.get(i).level);
			assertEquals(was.get(i).fullTime, is.get(i).fullTime);
			assertEquals(was.get(i).fight, is.get(i).fight);
			assertEquals(was.get(i).combat.m, is.get(i).combat.m);
		}

		// The cut wait stays cut: delve 6 took a minute of waiting, not ten.
		assertTrue(after.at(6).fullTime.compareTo(Duration.ofMinutes(3)) < 0);
		assertEquals(before.totals().m, after.totals().m);
	}

	@Test
	public void aDeathKeepsTheDelveItHappenedOn()
	{
		DelveRun restored = roundTrip(ended(4, EndReason.DIED));

		assertEquals(EndReason.DIED, restored.getEndReason());
		assertEquals(5, restored.getDiedOnLevel());
		assertEquals(4, restored.lastLevel());
	}

	/** Leaving after a long wait on the last clear keeps that wait cut when restored. */
	@Test
	public void aTrailingWaitBeforeLeavingStaysCut()
	{
		DelveRun original = new DelveRun(START, 1, false);
		original.setAfkAfter(Duration.ofMinutes(3));
		original.bossAppeared(at(3));
		original.complete(1, at(60), Duration.ofSeconds(57));
		original.end(EndReason.FINISHED, at(660), -1);

		DelveRun restored = roundTrip(original);

		assertEquals(RunDetail.of(original).at(1).fullTime, RunDetail.of(restored).at(1).fullTime);
		assertEquals(Duration.ofMinutes(2), RunDetail.of(restored).at(1).fullTime);
	}

	@Test
	public void aRecordWithNoClearIsNotARun()
	{
		SavedRun empty = new SavedRun();
		empty.end = EndReason.FINISHED;

		assertNull(DelveRun.restore(empty));
		assertNull(new SavedRunStore(gson, executor, folder.getRoot()).decode("{\"v\":1}"));
		assertNull(new SavedRunStore(gson, executor, folder.getRoot()).decode("not json"));

		SavedRun badFight = ended(2, EndReason.FINISHED).save();
		badFight.clears.get(0).fight = -100L;
		assertNull(DelveRun.restore(badFight));
	}

	@Test
	public void theDeeperRunIsBetterAndTheNewerWinsATie()
	{
		SavedRun shallow = ended(40, EndReason.DIED).save();
		SavedRun deep = ended(50, EndReason.FINISHED).save();
		SavedRun sameLater = ended(50, EndReason.DIED).save();
		sameLater.ended += 1000;

		assertSame(deep, SavedRunStore.better(shallow, deep));
		assertSame(deep, SavedRunStore.better(deep, shallow));
		assertSame(sameLater, SavedRunStore.better(deep, sameLater));
		assertSame(sameLater, SavedRunStore.better(sameLater, deep));
		assertSame(deep, SavedRunStore.better(null, deep));
	}

	@Test
	public void onlyARunWithASeenEndingCanBeBest()
	{
		assertTrue(SavedRunStore.canBeBest(ended(3, EndReason.FINISHED).save()));
		assertTrue(SavedRunStore.canBeBest(ended(3, EndReason.DIED).save()));
		assertFalse(SavedRunStore.canBeBest(ended(3, EndReason.ABANDONED).save()));
	}

	@Test
	public void theBestIsOnlyReplacedByARunAsDeep() throws Exception
	{
		SavedRunStore store = new SavedRunStore(gson, executor, folder.getRoot());

		store.save("rsprofile--abc", ended(30, EndReason.DIED).save()).get(5, TimeUnit.SECONDS);
		store.save("rsprofile--abc", ended(12, EndReason.FINISHED).save()).get(5, TimeUnit.SECONDS);

		SavedRun[] loaded = load(store, "rsprofile--abc");
		assertEquals(12, loaded[0].deepest());
		assertEquals(30, loaded[1].deepest());

		store.save("rsprofile--abc", ended(30, EndReason.FINISHED).save()).get(5, TimeUnit.SECONDS);

		loaded = load(store, "rsprofile--abc");
		assertEquals(EndReason.FINISHED, loaded[1].end);

		// Another character has a file of their own.
		loaded = load(store, "rsprofile--xyz");
		assertNull(loaded[0]);
		assertNull(loaded[1]);
	}

	@Test
	public void anAbandonedRunIsTheLastButNeverTheBest() throws Exception
	{
		SavedRunStore store = new SavedRunStore(gson, executor, folder.getRoot());

		store.save("p", ended(5, EndReason.DIED).save()).get(5, TimeUnit.SECONDS);
		store.save("p", ended(9, EndReason.ABANDONED).save()).get(5, TimeUnit.SECONDS);

		SavedRun[] loaded = load(store, "p");
		assertEquals(9, loaded[0].deepest());
		assertEquals(5, loaded[1].deepest());
	}

	@Test
	public void anUnreadableBestIsReplaced() throws Exception
	{
		File best = new File(folder.getRoot(), "p.best.json");
		Files.write(best.toPath(), "{broken".getBytes(StandardCharsets.UTF_8));

		SavedRunStore store = new SavedRunStore(gson, executor, folder.getRoot());
		store.save("p", ended(2, EndReason.FINISHED).save()).get(5, TimeUnit.SECONDS);

		assertEquals(2, load(store, "p")[1].deepest());
	}

	private static SavedRun[] load(SavedRunStore store, String profile)
		throws Exception
	{
		CompletableFuture<SavedRun[]> loaded = new CompletableFuture<>();
		store.load(profile, (last, best) -> loaded.complete(new SavedRun[]{last, best}));
		return loaded.get(5, TimeUnit.SECONDS);
	}
}
