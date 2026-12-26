package com.rescanta.doommetrics;

/** The melee weapons a punish is told apart by. */
enum PunishWeapon
{
	SCYTHE("scythe of vitur", CombatMetric.SCYTHE_PUNISH),
	NOXIOUS_HALBERD("noxious halberd", CombatMetric.NOXIOUS_HALBERD_PUNISH),
	CRYSTAL_HALBERD("crystal halberd", CombatMetric.CRYSTAL_HALBERD_PUNISH),
	OTHER("", CombatMetric.OTHER_MELEE_PUNISH);

	/** The strength bonus that adds a point to each bonus hit. */
	private static final int STRENGTH_PER_POINT = 5;

	private final String name;
	private final CombatMetric metric;

	PunishWeapon(String name, CombatMetric metric)
	{
		this.name = name;
		this.metric = metric;
	}

	CombatMetric metric()
	{
		return metric;
	}

	/** @param name the item's name, which every ornament and recolour carries in its own */
	static PunishWeapon named(String name)
	{
		String lower = name == null ? "" : name.toLowerCase();

		for (PunishWeapon weapon : values())
		{
			if (lower.contains(weapon.name))
			{
				return weapon;
			}
		}

		return OTHER;
	}

	/**
	 * What the bonus hit behind each hit of a punish comes to: 20% of the visible strength bonus
	 * worn, rounded down (80 brings 16s, 123 brings 24s, 137 brings 27s and 147 brings 29s).
	 */
	static int bonus(int strength)
	{
		return Math.max(0, strength) / STRENGTH_PER_POINT;
	}

	/** Whether a weapon's best melee attack bonus beats both ranged and magic. */
	static boolean isMelee(int stab, int slash, int crush, int ranged, int magic)
	{
		return Math.max(stab, Math.max(slash, crush)) > Math.max(ranged, magic);
	}
}
