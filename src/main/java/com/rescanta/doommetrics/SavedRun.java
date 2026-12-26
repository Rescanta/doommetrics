package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An ended run as written to disk, whole enough to be shown in the detail window again: what
 * {@link DelveRun} keeps, less what only a run in progress needs. The field names are the file
 * format; {@link #v} versions it. Times are epoch milliseconds, durations milliseconds.
 */
class SavedRun
{
	/** The schema this record was written under. */
	static final int VERSION = 1;

	int v = VERSION;

	long started;

	long ended;

	EndReason end;

	/** The delve being fought when the player died, or -1. */
	int diedOn = -1;

	boolean partial;

	List<Clear> clears = new ArrayList<>();

	/** Stretches left out of the run's time - see {@link DelveRun#setAfkAfter}. */
	List<Away> away = new ArrayList<>();

	/** When each delve after the first was announced, by delve. */
	Map<Integer, Long> starts = new LinkedHashMap<>();

	/** What was counted, by the delve it was credited to. */
	Map<Integer, CombatTotals> combat = new LinkedHashMap<>();

	static final class Clear
	{
		int level;

		long at;

		long segment;

		/** The fight length the game reported, or null if it was never seen. */
		Long fight;

		boolean timed;
	}

	static final class Away
	{
		long from;

		long to;
	}

	/** The deepest delve cleared, or 0. */
	int deepest()
	{
		return clears == null || clears.isEmpty() ? 0 : clears.get(clears.size() - 1).level;
	}

	/** Whether it holds a run the window can draw: an ending and a clear, in order. */
	boolean isUsable()
	{
		if (end == null || clears == null || clears.isEmpty() || ended < started)
		{
			return false;
		}

		int previous = 0;

		for (Clear clear : clears)
		{
			if (clear == null || clear.level <= previous || clear.segment < 0
				|| (clear.fight != null && clear.fight < 0))
			{
				return false;
			}

			previous = clear.level;
		}

		return true;
	}
}
