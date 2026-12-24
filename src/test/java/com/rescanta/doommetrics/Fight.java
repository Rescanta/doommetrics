package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;
import net.runelite.api.gameval.NpcID;

/**
 * A fight written by hand for a test: what happened on which tick, and what {@link CombatTracker}
 * made of it. Ticks nothing was written for pass as quiet ones, as they do in the game.
 */
final class Fight
{
	static final int BOSS = 1;
	static final int LARVA = 2;

	static final int ARROW = 1120;
	static final int BOLT = 1995;
	static final int THRALL = 1907;

	private final TreeMap<Integer, FightTick> ticks = new TreeMap<>();

	Fight at(int tick, Consumer<FightTick> happened)
	{
		happened.accept(ticks.computeIfAbsent(tick, Fight::quiet));
		return this;
	}

	private static FightTick quiet(int tick)
	{
		FightTick quiet = new FightTick();
		quiet.tick = tick;
		return quiet;
	}

	/** What was counted, as "key amount@tick". */
	List<String> counted()
	{
		List<String> counted = new ArrayList<>();
		CombatTracker tracker = new CombatTracker(
			(metric, amount, tick, why) -> counted.add(metric.key() + " " + amount + "@" + tick));

		for (int tick = ticks.firstKey(); tick <= ticks.lastKey(); tick++)
		{
			tracker.next(ticks.getOrDefault(tick, quiet(tick)));
		}

		return counted;
	}

	static Consumer<FightTick> swing(PunishWeapon weapon)
	{
		return swing(weapon, 0);
	}

	/** @param weapon null for a bow, a staff or anything else that isn't melee */
	static Consumer<FightTick> swing(PunishWeapon weapon, int bonus)
	{
		return tick ->
		{
			tick.swing = new FightTick.Swing();
			tick.swing.target = BOSS;
			tick.swing.npc = NpcID.DOM_BOSS;
			tick.swing.weapon = weapon;
			tick.swing.bonus = bonus;
		};
	}

	static Consumer<FightTick> spec(SpecWeapon spec)
	{
		return tick -> tick.spec = spec;
	}

	static Consumer<FightTick> praying()
	{
		return tick -> tick.praying = true;
	}

	static Consumer<FightTick> shot(int projectile, int length)
	{
		return shot(projectile, length, BOSS);
	}

	static Consumer<FightTick> shot(int projectile, int length, int target)
	{
		return tick ->
		{
			FightTick.Shot shot = new FightTick.Shot();
			shot.projectile = projectile;
			shot.started = tick.tick;
			shot.length = length;
			shot.target = target;
			tick.shots.add(shot);
		};
	}

	static Consumer<FightTick> hits(int... amounts)
	{
		return hits(FightTick.By.US, BOSS, NpcID.DOM_BOSS, amounts);
	}

	static Consumer<FightTick> others(int... amounts)
	{
		return hits(FightTick.By.OTHERS, BOSS, NpcID.DOM_BOSS, amounts);
	}

	static Consumer<FightTick> hits(FightTick.By by, int target, int npc, int... amounts)
	{
		return tick ->
		{
			for (int amount : amounts)
			{
				FightTick.Hit hit = new FightTick.Hit();
				hit.by = by;
				hit.target = target;
				hit.npc = npc;
				hit.amount = amount;
				tick.hits.add(hit);
			}
		};
	}

	static Consumer<FightTick> healed(int from, int to)
	{
		return tick -> tick.healed = rise(from, to, 100);
	}

	static Consumer<FightTick> restored(int from, int to)
	{
		return tick -> tick.restored = rise(from, to, 12);
	}

	private static FightTick.Rise rise(int from, int to, int period)
	{
		FightTick.Rise rise = new FightTick.Rise();
		rise.from = from;
		rise.to = to;
		rise.level = 99;
		rise.period = period;
		return rise;
	}
}
