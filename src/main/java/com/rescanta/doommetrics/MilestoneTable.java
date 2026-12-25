package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * The lifetime record of how deep this character has been, one row per ten delves, which the delve
 * runs card is worked out from. Every figure is a total or capped, so the table grows with how deep
 * the character has been and never with how many runs it has done. Times are in game ticks, the
 * unit the game counts delves in.
 */
class MilestoneTable
{
	/** Rows exist for every tenth delve: 10, 20, 30 and so on. */
	static final int INTERVAL = 10;

	/** How many of the latest times to a milestone are kept, for the card's recent average. */
	static final int RECENT = 10;

	static final class Row
	{
		int kc;

		/** Ticks from the run start to the clear, or 0 when no trusted time has been banked. */
		int pbTicks;

		/** Clears with an exact time, and those times added up, for the average. */
		int timed;
		long sumTicks;

		/** The latest exact times, oldest first, up to {@link #RECENT}; null for none. */
		List<Integer> recent;

		boolean hasPb()
		{
			return pbTicks > 0;
		}
	}

	/** The whole table as it is stored. Fields missing from an older value read as zero. */
	static final class Saved
	{
		Map<Integer, Row> rows;
	}

	private final NavigableMap<Integer, Row> rows = new TreeMap<>();

	static boolean isMilestone(int delve)
	{
		return delve >= INTERVAL && delve % INTERVAL == 0;
	}

	/** The deepest milestone at or below {@code delve}, or 0 when there is none. */
	static int milestoneAtOrBelow(int delve)
	{
		return delve < INTERVAL ? 0 : delve - (delve % INTERVAL);
	}

	/** Banks a clear with an exact time. */
	boolean record(int delve, int pbTicks)
	{
		return record(delve, pbTicks, true);
	}

	/**
	 * Banks a clear of a milestone delve.
	 *
	 * @param pbTicks elapsed ticks from the run start to this clear, or 0 if no time can be trusted
	 * @param whole   whether the run was watched from delve 1. Only such a run's time goes into
	 *                the averages: a joined run's is an upper bound, fair as a best it can only
	 *                fail to beat
	 * @return true if this beat the stored personal best
	 */
	boolean record(int delve, int pbTicks, boolean whole)
	{
		Row row = rows.computeIfAbsent(delve, d -> new Row());
		row.kc++;

		if (whole && pbTicks > 0)
		{
			row.timed++;
			row.sumTicks += pbTicks;
			addRecent(row, pbTicks);
		}

		if (pbTicks <= 0 || (row.hasPb() && pbTicks >= row.pbTicks))
		{
			return false;
		}

		row.pbTicks = pbTicks;
		return true;
	}

	private static void addRecent(Row row, int ticks)
	{
		if (row.recent == null)
		{
			row.recent = new ArrayList<>();
		}

		row.recent.add(ticks);

		while (row.recent.size() > RECENT)
		{
			row.recent.remove(0);
		}
	}

	/**
	 * Marks milestones up to {@code deepest} as reached, with no kill count or time. Real rows are
	 * left alone.
	 *
	 * @return true if any row was added
	 */
	boolean seedReached(int deepest)
	{
		boolean added = false;

		for (int delve = INTERVAL; delve <= milestoneAtOrBelow(deepest); delve += INTERVAL)
		{
			if (rows.putIfAbsent(delve, new Row()) == null)
			{
				added = true;
			}
		}

		return added;
	}

	/** Swaps in a table read back from disk, keeping this instance's identity. */
	void replaceAll(Saved loaded)
	{
		rows.clear();

		if (loaded == null)
		{
			return;
		}

		if (loaded.rows != null)
		{
			loaded.rows.forEach((delve, row) ->
			{
				if (delve != null && row != null && delve > 0)
				{
					row.kc = Math.max(0, row.kc);
					row.pbTicks = Math.max(0, row.pbTicks);

					if (row.timed < 0 || row.sumTicks < 0)
					{
						row.timed = 0;
						row.sumTicks = 0;
					}

					row.recent = cleanRecent(row.recent);
					rows.put(delve, row);
				}
			});
		}
	}

	/** A stored recent list with anything unusable dropped, trimmed to the cap, or null for none. */
	private static List<Integer> cleanRecent(List<Integer> stored)
	{
		if (stored == null)
		{
			return null;
		}

		List<Integer> clean = new ArrayList<>();

		for (Integer ticks : stored)
		{
			if (ticks != null && ticks > 0)
			{
				clean.add(ticks);
			}
		}

		while (clean.size() > RECENT)
		{
			clean.remove(0);
		}

		return clean.isEmpty() ? null : clean;
	}

	/** Everything the table holds, in the shape it is stored in. */
	Saved save()
	{
		Saved saved = new Saved();
		saved.rows = getRows();
		return saved;
	}

	/**
	 * The delve runs card's figures for {@code target}.
	 *
	 * @param target a milestone delve
	 */
	ResetSummary summary(int target, int sessionClears)
	{
		Row row = rows.get(target);

		if (row == null)
		{
			return new ResetSummary(target, 0, 0, 0, 0, 0, sessionClears);
		}

		int recentCount = row.recent == null ? 0 : row.recent.size();
		long recentSum = 0;

		for (int i = 0; i < recentCount; i++)
		{
			recentSum += row.recent.get(i);
		}

		return new ResetSummary(target, row.kc,
			row.timed == 0 ? 0 : (int) (row.sumTicks / row.timed),
			row.pbTicks,
			recentCount,
			recentCount == 0 ? 0 : (int) (recentSum / recentCount),
			sessionClears);
	}

	NavigableMap<Integer, Row> getRows()
	{
		return Collections.unmodifiableNavigableMap(rows);
	}

	boolean isEmpty()
	{
		return rows.isEmpty();
	}
}
