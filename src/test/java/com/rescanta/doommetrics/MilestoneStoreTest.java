package com.rescanta.doommetrics;

import com.google.gson.Gson;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The encoding is what has to survive a client update, so it is pinned here. Only
 * {@link MilestoneStore#encode} and {@link MilestoneStore#decode} are exercised - neither touches
 * the config manager, so the store can be built without one.
 */
public class MilestoneStoreTest
{
	private final MilestoneStore store = new MilestoneStore(null, new Gson());

	@Test
	public void aTableSurvivesTheRoundTrip()
	{
		MilestoneTable table = new MilestoneTable();
		table.record(10, 900);
		table.record(10, 850);
		table.record(20, 0);
		table.seedReached(35);

		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode(store.encode(table)));

		assertEquals(table.getRows().keySet(), restored.getRows().keySet());

		assertEquals(2, restored.getRows().get(10).kc);
		assertEquals(850, restored.getRows().get(10).pbTicks);

		// Cleared once, but with no time behind it.
		assertEquals(1, restored.getRows().get(20).kc);
		assertFalse(restored.getRows().get(20).hasPb());

		// Seeded: reached, nothing measured.
		assertEquals(0, restored.getRows().get(30).kc);
		assertFalse(restored.getRows().get(30).hasPb());
	}

	@Test
	public void delveNumbersComeBackAsNumbersNotText()
	{
		MilestoneTable table = new MilestoneTable();
		table.record(170, 17_200);

		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode(store.encode(table)));

		assertTrue(restored.getRows().containsKey(170));
		assertEquals(170, restored.getRows().firstKey().intValue());
		assertEquals(17_200, restored.getRows().get(170).pbTicks);
	}

	@Test
	public void nothingStoredReadsAsNothing()
	{
		assertNull(store.decode(null));
		assertNull(store.decode(""));
	}

	/** A value we cannot parse must start the table over, not wedge the panel. */
	@Test
	public void unreadableStorageIsDiscarded()
	{
		assertNull(store.decode("{not json"));
	}

	@Test
	public void anEmptyTableEncodesAndReadsBackEmpty()
	{
		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode(store.encode(new MilestoneTable())));

		assertTrue(restored.isEmpty());
	}

	@Test
	public void theAveragesAndRecentTimesSurviveTheRoundTrip()
	{
		MilestoneTable table = new MilestoneTable();
		table.record(100, 61_000);
		table.record(100, 63_000);
		table.record(50, 30_000);

		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode(store.encode(table)));

		ResetSummary summary = restored.summary(100, 0);
		assertEquals(2, summary.clears);
		assertEquals(62_000, summary.averageTicks);
		assertEquals(2, summary.recentCount);
		assertEquals(62_000, summary.recentTicks);
		assertEquals(30_000, restored.summary(50, 0).recentTicks);
	}

	/**
	 * A value written before the recent times moved onto the rows reads back with its rows whole,
	 * the old run count and single recent list ignored.
	 */
	@Test
	public void aTableFromBeforeRecentTimesPerRowStillReads()
	{
		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode("{\"rows\":{\"10\":{\"kc\":7,\"pbTicks\":900,"
			+ "\"counted\":3,\"timed\":2,\"sumTicks\":2000}},\"runs\":40,"
			+ "\"recentTarget\":10,\"recent\":[1000]}"));

		assertEquals(7, restored.getRows().get(10).kc);
		assertEquals(900, restored.getRows().get(10).pbTicks);
		assertEquals(1_000, restored.summary(10, 0).averageTicks);
		assertEquals(0, restored.summary(10, 0).recentCount);
	}

	/** Stored recent times past the cap, or not usable, are trimmed on reading. */
	@Test
	public void storedRecentTimesAreCleanedOnReading()
	{
		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode("{\"rows\":{\"10\":{\"kc\":12,"
			+ "\"recent\":[1,2,3,4,5,6,7,8,9,10,11,null,0,-4,12]}}}"));

		ResetSummary summary = restored.summary(10, 0);
		assertEquals(MilestoneTable.RECENT, summary.recentCount);
		// 3 to 12.
		assertEquals(7, summary.recentTicks);
	}

	/** Negative stored counts or times are cleared rather than misreported. */
	@Test
	public void negativeStoredFieldsAreSanitised()
	{
		MilestoneTable restored = new MilestoneTable();
		restored.replaceAll(store.decode("{\"rows\":{\"10\":{\"kc\":-3,\"pbTicks\":-50,"
			+ "\"timed\":-1,\"sumTicks\":-200}}}"));

		MilestoneTable.Row row = restored.getRows().get(10);
		assertEquals(0, row.kc);
		assertEquals(0, row.pbTicks);
		assertEquals(0, row.timed);
		assertEquals(0, row.sumTicks);
	}
}
