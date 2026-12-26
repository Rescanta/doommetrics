package com.rescanta.doommetrics;

/** The special attacks worth telling apart, by the weapon held when the energy was spent. */
enum SpecWeapon
{
	ZARYTE_CROSSBOW("zaryte crossbow"),

	/** Heals half of what it hits for as it is made, before the dart has landed. */
	TOXIC_BLOWPIPE("toxic blowpipe", "blazing blowpipe"),

	/** Heals half of what it hits for and restores a quarter as prayer, as it is made. */
	SARADOMIN_GODSWORD("saradomin godsword"),

	/** Its swing, then Blood Sacrifice: a hit and a heal of their own some ticks later. */
	ANCIENT_GODSWORD("ancient godsword"),

	/** Restores prayer when its spell lands, also when the boss's shield takes the hit. */
	ELDRITCH_STAFF("eldritch nightmare staff"),

	OTHER;

	/** What Blood Sacrifice always hits for on an NPC, and the most it heals. */
	static final int SACRIFICE = 25;

	/** When Blood Sacrifice hits, give or take one, and when it heals. */
	static final int SACRIFICE_TICKS = 9;
	static final int SACRIFICE_HEAL_TICKS = 8;

	/** When an Eldritch staff's spell lands, whatever the distance. */
	static final int SPELL_TICKS = 3;

	/** The latest its restore comes: a Spellbook Swap made on the way holds it back. */
	static final int RESTORE_LATEST = 6;

	private final String[] names;

	SpecWeapon(String... names)
	{
		this.names = names;
	}

	/** Where its hits are counted. */
	CombatMetric damage()
	{
		return this == ZARYTE_CROSSBOW ? CombatMetric.ZCB_DAMAGE : CombatMetric.OTHER_SPEC_DAMAGE;
	}

	/** @param name the item's name, which every ornament and recolour carries in its own */
	static SpecWeapon named(String name)
	{
		String lower = name == null ? "" : name.toLowerCase();

		for (SpecWeapon weapon : values())
		{
			for (String each : weapon.names)
			{
				if (lower.contains(each))
				{
					return weapon;
				}
			}
		}

		return OTHER;
	}
}
