package com.rescanta.doommetrics;

import com.google.gson.Gson;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.runelite.client.config.ConfigManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The file format is what has to survive a plugin update, so it is pinned here. Writing a line
 * needs neither the executor nor the config manager, so the store can be built without either.
 */
public class RunHistoryStoreTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final RunHistoryStore store = new RunHistoryStore(new Gson(), null, null);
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

	private RunHistoryStore backedStore(Map<String, String> config)
	{
		ConfigManager manager = mock(ConfigManager.class);
		when(manager.getConfiguration(anyString(), anyString()))
			.thenAnswer(call -> config.get(call.<String>getArgument(1)));
		doAnswer(call ->
		{
			config.put(call.getArgument(1), call.getArgument(2));
			return null;
		}).when(manager).setConfiguration(anyString(), anyString(), anyString());
		doAnswer(call ->
		{
			config.remove(call.<String>getArgument(1));
			return null;
		}).when(manager).unsetConfiguration(anyString(), anyString());
		return new RunHistoryStore(new Gson(), executor, manager, folder.getRoot());
	}

	private static RunRecord read(String line)
	{
		return new Gson().fromJson(line, RunRecord.class);
	}

	private static RunRecord record(int delve, EndReason end)
	{
		RunRecord record = new RunRecord();
		record.at = 1_756_339_200L;
		record.delve = delve;
		record.ticks = 4210;
		record.end = end;
		return record;
	}

	@Test
	public void aRunSurvivesTheRoundTrip()
	{
		RunRecord original = record(83, EndReason.DIED);
		original.diedOn = 84;
		original.partial = true;

		RunRecord restored = read(store.encode(original));

		assertNotNull(restored);
		assertEquals(RunRecord.VERSION, restored.v);
		assertEquals(1_756_339_200L, restored.at);
		assertEquals(83, restored.delve);
		assertEquals(4210, restored.ticks);
		assertEquals(EndReason.DIED, restored.end);
		assertEquals(84, restored.diedOn);
		assertTrue(restored.partial);
	}

	/** Lines written while claimed uniques were recorded still read. */
	@Test
	public void aRecordWithTheRetiredLootFieldStillReads()
	{
		RunRecord restored = read(
			"{\"v\":1,\"at\":1756339200,\"delve\":30,\"loot\":[\"Eye of ayak\"]}");

		assertNotNull(restored);
		assertEquals(30, restored.delve);
	}

	@Test
	public void anIncompleteRunSurvivesTheRoundTrip()
	{
		RunRecord original = record(40, EndReason.ABANDONED);
		original.incomplete = true;

		RunRecord restored = read(store.encode(original));

		assertNotNull(restored);
		assertEquals(EndReason.ABANDONED, restored.end);
		assertTrue(restored.incomplete);
	}

	@Test
	public void aRunsCombatFiguresSurviveTheRoundTrip()
	{
		RunRecord original = record(60, EndReason.FINISHED);
		original.combat = new CombatTotals();
		original.combat.add(CombatMetric.BLOOD_BARRAGE_HEAL, 412);
		original.combat.add(CombatMetric.ZCB_DAMAGE, 1804);

		RunRecord restored = read(store.encode(original));

		assertNotNull(restored);
		assertNotNull(restored.combat);
		assertEquals(CombatTotals.VERSION, restored.combat.v);
		assertEquals(412, restored.combat.get(CombatMetric.BLOOD_BARRAGE_HEAL));
		assertEquals(1804, restored.combat.get(CombatMetric.ZCB_DAMAGE));

		// A metric that never fired takes no space in the line at all.
		assertEquals(0, restored.combat.get(CombatMetric.AGS_HEAL));
		assertFalse(store.encode(original).contains(CombatMetric.AGS_HEAL.key()));
	}

	/**
	 * Runs written before combat tracking existed have no such block, and reading one back must
	 * leave the rest of the record intact rather than failing the line.
	 */
	@Test
	public void aRunFromBeforeCombatWasTrackedStillReads()
	{
		RunRecord restored = read(
			"{\"v\":1,\"at\":1756339200,\"delve\":42,\"ticks\":4210,\"end\":\"FINISHED\"}");

		assertNotNull(restored);
		assertEquals(42, restored.delve);
		assertNull(restored.combat);
	}

	/** One record per line is the whole contract, so an encoded record must not contain one. */
	@Test
	public void anEncodedRunIsASingleLine()
	{
		assertFalse(store.encode(record(40, EndReason.FINISHED)).contains("\n"));
	}

	/**
	 * A record written before a field existed must still read, so that adding one does not throw
	 * away everything already banked.
	 */
	@Test
	public void aRecordMissingFieldsStillReads()
	{
		RunRecord restored = read("{\"v\":1,\"at\":1756339200,\"delve\":30}");

		assertNotNull(restored);
		assertEquals(30, restored.delve);
		assertNull(restored.end);
		assertNull(restored.combat);
	}

	@Test
	public void fileNamesAreSafeForBothKindsOfProfileKey()
	{
		assertEquals("a1b2c3d4.jsonl", RunHistoryStore.fileName("a1b2c3d4"));
		assertEquals("zezima.jsonl", RunHistoryStore.fileName("Zezima"));
		assertEquals("some_name.jsonl", RunHistoryStore.fileName("Some Name"));
		assertEquals("a_b.jsonl", RunHistoryStore.fileName("a/../b"));
		assertEquals("unknown.jsonl", RunHistoryStore.fileName("///"));
	}

	@Test
	public void appendsLinesAndReleasesOrDropsHeldPendingRuns() throws Exception
	{
		Map<String, String> config = new HashMap<>();
		RunHistoryStore disk = backedStore(config);

		disk.append(record(12, EndReason.FINISHED), "hero").get(5, TimeUnit.SECONDS);
		disk.holdPending(record(20, EndReason.ABANDONED), "hero");
		assertFalse(config.isEmpty());

		// Dropped when the suspended run carries on.
		disk.dropPending();
		assertTrue(config.isEmpty());
		disk.releasePending().get(5, TimeUnit.SECONDS);

		// Held and then released writes the line out.
		disk.holdPending(record(25, EndReason.ABANDONED), "hero");
		disk.releasePending().get(5, TimeUnit.SECONDS);
		assertTrue(config.isEmpty());

		File file = new File(folder.getRoot(), "hero.jsonl");
		List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
		assertEquals(2, lines.size());
		assertEquals(12, read(lines.get(0)).delve);
		assertEquals(25, read(lines.get(1)).delve);
	}
}
