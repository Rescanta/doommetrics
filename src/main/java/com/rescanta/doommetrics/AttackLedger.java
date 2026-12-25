package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.runelite.api.gameval.SpotanimID;

/**
 * Says which attack each hitsplat of ours is from. Every attack is written down as it is made with
 * the tick its hits are due, and a hit goes to the one that could have landed it.
 */
final class AttackLedger
{
	/** Where each hit goes, with the attack it is from, or null when none explains it. */
	interface Listener
	{
		void landed(int tick, FightTick.Hit hit, Attack attack);
	}

	/** A melee hit lands this long after its swing, and the last two of a claw spec a tick later. */
	private static final int SWING_TICKS = 1;
	private static final int CLAW_TICKS = 1;

	/** A punish's bonus hits land this long after its swing. */
	private static final int BONUS_TICKS = 2;

	/** How long before its projectile starts to move an attack was made, likeliest first. */
	private static final int[] TICKS_TO_START = {2, 1};

	/**
	 * A projectile's hit is counted in cycles, from a little behind where it is drawn to land for
	 * ours and ahead of it for a thrall's. Other weapons than a bow are up to a tick out.
	 */
	private static final int CYCLES_PER_TICK = 30;
	private static final int OWN_LAG = 10;
	private static final int THRALL_LAG = -5;
	private static final int FLIGHT_SLACK = 1;

	private final Listener listener;
	private final List<Attack> attacks = new ArrayList<>();

	/** Whether the boss was praying as the last tick ended, which is what a swing is made into. */
	private boolean prayed;

	AttackLedger(Listener listener)
	{
		this.listener = listener;
	}

	void reset()
	{
		attacks.clear();
		prayed = false;
	}

	void next(FightTick tick)
	{
		if (tick.swing != null || tick.spec != null)
		{
			attacks.add(swung(tick));
		}

		if (tick.spec == SpecWeapon.ANCIENT_GODSWORD)
		{
			Attack sacrifice = new Attack(tick.tick)
				.due(tick.tick + SpecWeapon.SACRIFICE_TICKS, Attack.ANYTHING, 1, 1);
			sacrifice.sacrifice = true;
			attacks.add(sacrifice);
		}

		if (tick.thrallSwing)
		{
			Attack swing = new Attack(tick.tick)
				.due(tick.tick + SWING_TICKS, Attack.ANYTHING, 0, 0);
			swing.thrall = true;
			attacks.add(swing);
		}

		tick.shots.forEach(this::fired);

		if (tick.beamCut)
		{
			// Swung on the tick the boss began its beam, which cuts it off before the prayer shows.
			attacks.forEach(attack -> attack.punish |= attack.weapon != null
				&& attack.hasTarget() && attack.made == tick.tick - SWING_TICKS);
		}

		tick.hits.forEach(hit -> landed(tick.tick, hit));

		for (Attack attack : attacks)
		{
			if (attack.bringsBonus && attack.made == tick.tick - BONUS_TICKS)
			{
				bonuses(tick, attack);
			}
		}

		attacks.removeIf(attack -> attack.isOver(tick.tick));
		prayed = tick.praying;
	}

	private Attack swung(FightTick tick)
	{
		FightTick.Swing swing = tick.swing;
		Attack attack = new Attack(tick.tick);
		attack.spec = tick.spec;

		// A blood or healing spell is cast with a staff in hand, and is no swing of it.
		attack.weapon = swing == null || tick.bloodSpell || tick.healSpell ? null : swing.weapon;
		attack.bonus = swing == null ? 0 : swing.bonus;
		int target = swing == null ? Attack.ANYTHING : swing.target;
		attack.punish = attack.weapon != null && target >= 0 && (tick.praying || prayed);
		attack.bringsBonus = attack.punish;

		if (attack.weapon != null)
		{
			if (target >= 0)
			{
				// Only a melee spec (claws) lands hits a tick after the first.
				attack.due(tick.tick + SWING_TICKS, target, 0, tick.spec != null ? CLAW_TICKS : 0);
			}
		}
		else if (tick.spec != null)
		{
			// Until something is seen to fly: a staff's spell has nothing that does.
			attack.due(tick.tick + SpecWeapon.SPELL_TICKS, target, 0, 0);
		}

		return attack;
	}

	private void fired(FightTick.Shot shot)
	{
		boolean thrall = shot.projectile == SpotanimID.THRALL_RANGED_TRAVEL
			|| shot.projectile == SpotanimID.THRALL_MAGIC_TRAVEL;
		Attack attack = thrall ? null : madeBefore(shot.started);

		if (attack == null)
		{
			attack = new Attack(shot.started - TICKS_TO_START[0]);
			attack.thrall = thrall;
			attacks.add(attack);
		}
		else if (attack.projectile > 0)
		{
			attack = attack.twin();
			attacks.add(attack);
		}

		int cycles = Math.max(0, shot.length + (thrall ? THRALL_LAG : OWN_LAG));
		attack.projectile = shot.projectile;
		attack.due(shot.started + cycles / CYCLES_PER_TICK, shot.target, FLIGHT_SLACK, FLIGHT_SLACK);
	}

	/** The attack a projectile is from: unclaimed ones first, else a twin for multi-projectile specs. */
	private Attack madeBefore(int started)
	{
		Attack twin = null;

		for (int ticks : TICKS_TO_START)
		{
			for (Attack attack : attacks)
			{
				if (attack.made == started - ticks && attack.weapon == null && !attack.thrall
					&& !attack.sacrifice)
				{
					if (attack.projectile == 0)
					{
						return attack;
					}

					if (twin == null)
					{
						twin = attack;
					}
				}
			}
		}

		return twin;
	}

	private void landed(int tick, FightTick.Hit hit)
	{
		Attack from = null;

		if (hit.by == FightTick.By.US)
		{
			for (Attack attack : attacks)
			{
				if (attack.mayLand(hit, tick) && (from == null || attack.isLikelier(from, tick)))
				{
					from = attack;
				}
			}

			if (from != null)
			{
				from.landed();
			}
		}

		if (hit.by != FightTick.By.OTHERS)
		{
			listener.landed(tick, hit, from);
		}
	}

	/**
	 * A punish brings a bonus hit for each of its own, drawn as another player's and all the same
	 * size but for one that killed. The boss takes others drawn so on the same tick: a larva going
	 * off beside it, and what its shield stored up.
	 */
	private void bonuses(FightTick tick, Attack punish)
	{
		List<FightTick.Hit> others = new ArrayList<>();

		for (FightTick.Hit hit : tick.hits)
		{
			if (hit.by == FightTick.By.OTHERS && hit.counts())
			{
				others.add(hit);
			}
		}

		others.sort(Comparator.comparing((FightTick.Hit hit) -> hit.amount != punish.bonus)
			.thenComparing(hit -> -hit.amount));

		boolean exact = !others.isEmpty() && others.get(0).amount == punish.bonus;

		for (FightTick.Hit hit : others.subList(0, Math.min(others.size(), punish.hits())))
		{
			if (!exact || hit.amount == punish.bonus || tick.deaths.contains(hit.target))
			{
				listener.landed(tick.tick, hit, punish);
			}
		}
	}
}
