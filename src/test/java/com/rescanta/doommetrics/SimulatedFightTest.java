package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import org.junit.Test;

/**
 * Made-up fights with every hit's attack known: a shot every five ticks from any distance, some of
 * them specs and some at a larva, a swing in between for the boss's prayer, and a ghost thrall
 * every four. What is counted has to be what was dealt, to the hitpoint.
 */
public class SimulatedFightTest
{
	private static final int TICKS = 20_000;

	private Fight fight;
	private List<String> dealt;

	private void fight(long seed)
	{
		Random random = new Random(seed);
		fight = new Fight();
		dealt = new ArrayList<>();

		for (int tick = 1; tick < TICKS; tick++)
		{
			if (tick % 4 == 1)
			{
				int length = 65 + random.nextInt(40);
				land(tick + 2, length - 5, Fight.THRALL, length, Fight.hits(random.nextInt(4)));
			}

			if (tick % 5 != 2)
			{
				continue;
			}

			switch (random.nextInt(8))
			{
				case 0:
					punish(random, tick);
					break;

				case 1:
					shoot(random, tick, SpecWeapon.ZARYTE_CROSSBOW, Fight.BOLT);
					break;

				default:
					shoot(random, tick, null, Fight.ARROW);
			}
		}

		// The last hits land after the last attack.
		fight.at(TICKS + 10, tick ->
		{
		});
	}

	private void punish(Random random, int tick)
	{
		int[] hits = {random.nextInt(51), random.nextInt(26), random.nextInt(13)};

		fight.at(tick, Fight.praying()).at(tick, Fight.swing(PunishWeapon.SCYTHE, 24))
			.at(tick + 1, Fight.hits(hits)).at(tick + 2, Fight.others(5, 24, 24, 24));

		for (int hit : hits)
		{
			dealt("scythePunish", hit, tick + 1);
			dealt("scythePunish", 24, tick + 2);
		}
	}

	private void shoot(Random random, int tick, SpecWeapon spec, int projectile)
	{
		// Past what a thrall hits for: below that the two cannot always be told apart.
		int amount = 4 + random.nextInt(80);
		int length = 20 + random.nextInt(60);

		fight.at(tick, Fight.swing(null)).at(tick, Fight.spec(spec));
		int lands = land(tick + 2, length + 10, projectile, length, Fight.hits(amount));

		if (spec != null)
		{
			dealt("zcbDamage", amount, lands);
		}
	}

	private int land(int starts, int cycles, int projectile, int length, Consumer<FightTick> hit)
	{
		int lands = starts + cycles / 30;
		fight.at(starts, Fight.shot(projectile, length)).at(lands, hit);
		return lands;
	}

	private void dealt(String key, int amount, int tick)
	{
		if (amount > 0)
		{
			dealt.add(key + " " + amount + "@" + tick);
		}
	}

	@Test
	public void everyHitIsCountedForWhatDealtIt()
	{
		for (long seed = 1; seed <= 5; seed++)
		{
			fight(seed);

			List<String> counted = fight.counted();
			counted.sort(null);
			dealt.sort(null);
			assertEquals(dealt, counted);
		}
	}
}
