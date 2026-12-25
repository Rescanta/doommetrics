package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

/** The points that come back on their own: one at a time, up to 99, on an exact cadence. */
public class RegenerationTest
{
	/** The prayer regeneration potion's cadence. */
	private static final int PERIOD = 12;

	private final Regeneration regeneration = new Regeneration();

	private int left(int from, int to, int period, int known, int tick, boolean spare)
	{
		FightTick.Rise rise = new FightTick.Rise();
		rise.from = from;
		rise.to = to;
		rise.level = 99;
		rise.period = period;
		rise.known = known;
		return regeneration.without(rise, tick, spare);
	}

	/** A point with nothing else to explain it lays the grid at 100. */
	private void drip()
	{
		assertEquals(0, left(70, 71, PERIOD, 0, 100, true));
	}

	@Test
	public void noRiseGivesNothing()
	{
		assertEquals(0, regeneration.without(null, 100, true));
	}

	@Test
	public void aRestoreOnADripsTickIsCountedAPointShort()
	{
		drip();
		assertEquals(18, left(71, 90, PERIOD, 0, 112, false));
		assertEquals(0, left(71, 72, PERIOD, 0, 124, false));
	}

	@Test
	public void aRestoreBetweenDripsIsCountedWhole()
	{
		drip();
		assertEquals(18, left(71, 89, PERIOD, 0, 105, false));
	}

	/** The potion stops at the trained level and gear does not. */
	@Test
	public void aRiseFromTheTrainedLevelHasNoDripInIt()
	{
		drip();
		assertEquals(1, left(99, 100, PERIOD, 0, 112, false));
		assertEquals(1, left(119, 120, PERIOD, 0, 112, false));
	}

	/** A single hitpoint can be a small heal, so it lays no grid when something could explain it. */
	@Test
	public void aPointSomethingExplainsLaysNoGrid()
	{
		assertEquals(1, left(80, 81, PERIOD, 0, 100, false));
		assertEquals(20, left(81, 101, PERIOD, 0, 112, false));
	}

	@Test
	public void nothingDripsWithoutAPeriod()
	{
		assertEquals(1, left(70, 71, 0, 0, 100, true));
	}

	@Test
	public void whatFoodGaveIsTakenOut()
	{
		assertEquals(12, left(50, 84, PERIOD, 22, 100, false));

		// More than there was room for.
		assertEquals(0, left(90, 99, PERIOD, 22, 101, false));
	}

	/** The tick counter starts over at a login, so the grid laid before it stays forgotten. */
	@Test
	public void aGridFromBeforeALoginIsNotUsed()
	{
		drip();
		assertEquals(19, left(71, 90, PERIOD, 0, 40, false));
		assertEquals(19, left(71, 90, PERIOD, 0, 112, false));
	}

	/** An expired potion or a toggled regen boost restarts the cadence. */
	@Test
	public void aPeriodChangeForgetsTheOldGrid()
	{
		drip();
		assertEquals(10, left(70, 80, 0, 0, 105, false));
		assertEquals(19, left(71, 90, PERIOD, 0, 112, false));

		assertEquals(0, left(70, 71, 100, 0, 200, true));
		assertEquals(20, left(71, 91, 50, 0, 300, false));
	}
}
