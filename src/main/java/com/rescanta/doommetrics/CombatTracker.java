package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Works out what each hit, heal and prayer restore is credited to, from one {@link FightTick} after
 * another. Hits go by the attack {@link AttackLedger} says they are from; a heal or a restore by
 * what was made on the one tick it comes from. What nothing explains is left out, so every figure
 * is a floor. No RuneLite types, so a logged run can be put through it.
 */
final class CombatTracker
{
	/** Where an attributed amount goes. */
	interface Sink
	{
		/** @param why what it was put down to, for the log */
		void record(CombatMetric metric, int amount, int tick, String why);
	}

	private final Sink sink;
	private final AttackLedger ledger = new AttackLedger(this::landed);
	private final Regeneration hitpoints = new Regeneration();
	private final Regeneration prayer = new Regeneration();

	/** The ticks of the ancient godsword specs that have not paid out yet. */
	private final List<Integer> sacrifices = new ArrayList<>();

	/** The tick of the last Eldritch staff spec, or -1 once it has restored. */
	private int restoresFrom = -1;

	private int lastTick;

	CombatTracker(Sink sink)
	{
		this.sink = sink;
	}

	/** Forgets every attack under way. */
	void reset()
	{
		ledger.reset();
		sacrifices.clear();
		restoresFrom = -1;
	}

	void next(FightTick tick)
	{
		// The tick counter starts over at a login.
		if (tick.tick < lastTick)
		{
			reset();
			hitpoints.reset();
			prayer.reset();
		}

		lastTick = tick.tick;

		if (tick.died)
		{
			// The respawn brings every level back.
			sacrifices.clear();
			restoresFrom = -1;
		}
		else
		{
			healed(tick);
			restored(tick);
		}

		ledger.next(tick);
	}

	private void landed(int tick, FightTick.Hit hit, Attack attack)
	{
		if (hit.amount == 0 || !hit.counts())
		{
			return;
		}

		if (hit.by == FightTick.By.BURN)
		{
			// Only a special attack burns, and the fight is solo.
			sink.record(CombatMetric.OTHER_SPEC_DAMAGE, hit.amount, tick, "burn");
		}
		else if (attack != null && attack.metric() != null)
		{
			sink.record(attack.metric(), hit.amount, tick, attack.toString());
		}
	}

	private void healed(FightTick tick)
	{
		int made = tick.tick - SpecWeapon.SACRIFICE_HEAL_TICKS;
		boolean sacrifice = false;

		if (!sacrifices.isEmpty())
		{
			for (Iterator<Integer> it = sacrifices.iterator(); it.hasNext(); )
			{
				int at = it.next();

				if (at <= made)
				{
					it.remove();
					sacrifice |= at == made;
				}
			}
		}

		CombatMetric cause = healedBy(tick);
		int left = hitpoints.without(tick.healed, tick.tick, !sacrifice && cause == null);

		if (sacrifice)
		{
			int share = Math.min(left, SpecWeapon.SACRIFICE);
			record(CombatMetric.AGS_HEAL, share, tick, "spec made at " + made);
			left -= share;
		}

		record(cause, left, tick, "made on this tick");

		if (tick.spec == SpecWeapon.ANCIENT_GODSWORD)
		{
			sacrifices.add(tick.tick);
		}
	}

	/** Every other heal comes on the tick of what made it, ahead of its hit. */
	private static CombatMetric healedBy(FightTick tick)
	{
		if (tick.bloodSpell)
		{
			return CombatMetric.BLOOD_BARRAGE_HEAL;
		}

		if (tick.healSpell)
		{
			return CombatMetric.OTHER_SPELL_HEAL;
		}

		return tick.spec == SpecWeapon.SARADOMIN_GODSWORD ? CombatMetric.SGS_HEAL
			: tick.spec == SpecWeapon.TOXIC_BLOWPIPE ? CombatMetric.BLOWPIPE_HEAL : null;
	}

	private void restored(FightTick tick)
	{
		boolean blade = tick.spec == SpecWeapon.SARADOMIN_GODSWORD;
		boolean restore = restoresFrom >= 0 && tick.tick >= restoresFrom + SpecWeapon.SPELL_TICKS
			&& tick.tick <= restoresFrom + SpecWeapon.RESTORE_LATEST;
		int left = prayer.without(tick.restored, tick.tick, !blade && !restore);

		if (blade)
		{
			record(CombatMetric.SGS_PRAYER, left, tick, "made on this tick");

			if (restore)
			{
				restoresFrom = -1;
			}
		}
		else if (restore && left > 0)
		{
			record(CombatMetric.ELDRITCH_PRAYER, left, tick, "spec made at " + restoresFrom);
			restoresFrom = -1;
		}

		if (tick.spec == SpecWeapon.ELDRITCH_STAFF)
		{
			restoresFrom = tick.tick;
		}
	}

	private void record(CombatMetric metric, int amount, FightTick tick, String why)
	{
		if (metric != null && amount > 0)
		{
			sink.record(metric, amount, tick.tick, why);
		}
	}
}
