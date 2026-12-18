package com.rescanta.doommetrics;

/**
 * How runs through one milestone have gone, for the side panel's delve runs card. Worked out from
 * the milestone table, so a run aimed deeper counts towards every milestone it cleared. Immutable.
 */
final class ResetSummary
{
	/** The milestone: the target delve, rounded down to a row. */
	final int target;

	/** Runs that cleared it: the milestone's kill count. */
	final int clears;

	/** Ticks to the milestone on an average run and on the best one, or 0 for none yet. */
	final int averageTicks;
	final int bestTicks;

	/** How many of the latest exact times {@link #recentTicks} averages, up to ten. */
	final int recentCount;
	final int recentTicks;

	/** Clears of the milestone since the client started. */
	final int sessionResets;

	ResetSummary(int target, int clears, int averageTicks, int bestTicks, int recentCount,
		int recentTicks, int sessionResets)
	{
		this.target = target;
		this.clears = clears;
		this.averageTicks = averageTicks;
		this.bestTicks = bestTicks;
		this.recentCount = recentCount;
		this.recentTicks = recentTicks;
		this.sessionResets = sessionResets;
	}

	/** Whether there is anything to show: a clear, or a best carried over from the seeded table. */
	boolean isEmpty()
	{
		return clears == 0 && bestTicks == 0;
	}

	/** Enough to tell one repaint from the next. */
	String key()
	{
		return target + "|" + clears + "|" + averageTicks + "|" + bestTicks + "|" + recentCount + "|"
			+ recentTicks + "|" + sessionResets;
	}
}
