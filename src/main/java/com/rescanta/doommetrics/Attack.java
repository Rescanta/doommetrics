package com.rescanta.doommetrics;

/**
 * An attack under way: what made it and when its hits land. All of that is known ahead of the hit,
 * so a hit is told by the attack it was due from.
 */
final class Attack
{
	/** Anything may be hit: a zombie thrall's attack, or a swing made at nothing. */
	static final int ANYTHING = -1;

	/** Until its projectile is seen, which takes this long at most. */
	private static final int NOTHING = -2;
	private static final int TICKS_TO_FLY = 3;

	/** The most a thrall hits for. */
	private static final int THRALL_MOST = 3;

	/** The tick it was made on. */
	final int made;

	/** The special attack it was, or null. */
	SpecWeapon spec;

	/** Blood Sacrifice, the ancient godsword's second hit: always the same. */
	boolean sacrifice;

	boolean thrall;

	/** The melee weapon it was made with, or null, and what its bonus hits come to at a punish. */
	PunishWeapon weapon;
	int bonus;

	/** Whether it was made into the boss's prayer, or cut its beam off. */
	boolean punish;

	/** Whether this punish brings strength-bonus splats (made into the prayer, not a beam cut). */
	boolean bringsBonus;

	/** The projectile it fired, or 0. */
	int projectile;

	/** When its hits land, on what, and how many ticks either way they may be out. */
	private int due;
	private int target = NOTHING;
	private int early;
	private int late;

	/** The hits it has landed, misses included. */
	private int hits;

	Attack(int made)
	{
		this.made = made;
		this.due = made + TICKS_TO_FLY;
	}

	boolean hasTarget()
	{
		return target != NOTHING;
	}

	Attack due(int tick, int target, int early, int late)
	{
		this.due = tick;
		this.target = target;
		this.early = early;
		this.late = late;
		return this;
	}

	/** Another attack made with this one: the second of two knives thrown at once. */
	Attack twin()
	{
		Attack twin = new Attack(made);
		twin.spec = spec;
		return twin;
	}

	/** Whether it has one hit, and has landed it: a projectile, or anything not swung by hand. */
	private boolean isSpent()
	{
		return hits > 0 && (projectile > 0 || thrall || sacrifice);
	}

	boolean isOver(int tick)
	{
		return isSpent() || tick > due + late;
	}

	boolean mayLand(FightTick.Hit hit, int tick)
	{
		return !isSpent() && (target == ANYTHING || target == hit.target)
			&& tick >= due - early && tick <= due + late
			&& (!thrall || hit.amount <= THRALL_MOST)
			&& (!sacrifice || hit.amount == SpecWeapon.SACRIFICE);
	}

	/**
	 * Whether this is the likelier of two attacks that may have landed a hit: the one due nearest
	 * its tick, then the one made first, then the thrall's.
	 */
	boolean isLikelier(Attack other, int tick)
	{
		int off = Math.abs(tick - due);
		int otherOff = Math.abs(tick - other.due);

		if (off != otherOff)
		{
			return off < otherOff;
		}

		return made != other.made ? made < other.made : thrall && !other.thrall;
	}

	void landed()
	{
		hits++;
	}

	int hits()
	{
		return hits;
	}

	/**
	 * What its hits are counted as, or null for an ordinary attack. A spec swung at a punish is the
	 * punish's.
	 */
	CombatMetric metric()
	{
		return punish ? weapon.metric()
			: spec != null ? spec.damage()
			: sacrifice ? CombatMetric.OTHER_SPEC_DAMAGE : null;
	}

	/** For the log. */
	@Override
	public String toString()
	{
		return (punish ? "punish with " + weapon + ", " : "") + (spec != null ? "spec " + spec + ", " : "")
			+ (sacrifice ? "sacrifice, " : "") + (projectile > 0 ? "projectile " + projectile + ", " : "")
			+ "made at " + made;
	}
}
