package com.rescanta.doommetrics;

/**
 * Takes what comes back on its own (the prayer regeneration potion, natural hitpoints) and what
 * was accounted for already out of a rise, so what is left is what the gear gave back. Drips never
 * pass the trained level, and below it they land on an exact cadence, learned only from points
 * nothing else explains. Errs a point short.
 */
final class Regeneration
{
	/** The tick a drip was last seen on, which lays the grid, or -1 while nothing has laid it. */
	private int lastDrip = -1;

	/**
	 * How much of a rise the player's gear gave back.
	 *
	 * @param spare whether nothing else can explain the rise, which makes it safe to learn from
	 */
	int without(FightTick.Rise rise, int tick, boolean spare)
	{
		if (rise == null)
		{
			return 0;
		}

		int left = Math.max(0, rise.to - rise.from - rise.known);

		if (rise.period <= 0 || rise.from >= rise.level)
		{
			return left;
		}

		if (spare && left == 1)
		{
			lastDrip = tick;
			return 0;
		}

		// The tick counter starts over at a login, and the grid was laid against the one before.
		boolean due = lastDrip >= 0 && tick > lastDrip && (tick - lastDrip) % rise.period == 0;
		return due && left > 0 ? left - 1 : left;
	}
}
