package com.rescanta.doommetrics;

import java.util.ArrayList;
import java.util.List;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.NpcID;

/**
 * What one game tick said that bears on whose a hit, a heal or a restore is. Plain data and all
 * {@link CombatTracker} is given, so a run can be written to the log and worked out again from it.
 * Nothing in it is in any order: a tick is what was so at its end.
 */
final class FightTick
{
	int tick;

	/** Whether the boss has a prayer up. It only ever uses the one a punish answers. */
	boolean praying;

	/** The boss, out of its shield, broke off its beam. */
	boolean beamCut;

	/**
	 * The boss's NPC id, which says what form it is in, or 0 with none about; the most hitpoints
	 * its bar goes to; and the hitpoints experience gained. Nothing is decided by these. An attack
	 * earns experience as it is made, at a rate that goes by the boss's hitpoints, so a logged
	 * run's figures can be checked against it.
	 */
	int boss;
	int bossHitpoints;
	int experience;

	/** What we did, or null for a tick without an animation of ours. */
	Swing swing;

	/** The weapon whose special attack was made, or null for none. */
	SpecWeapon spec;

	/** The game's line for a blood spell's heal, and the impact of a healing spell without one. */
	boolean bloodSpell;
	boolean healSpell;

	/** A zombie thrall attacked. The other two are known by what they fire. */
	boolean thrallSwing;

	/** What started to fly at an NPC, ours or a thrall's. */
	List<Shot> shots = new ArrayList<>();

	/** The hitsplats on NPCs. */
	List<Hit> hits = new ArrayList<>();

	/** The NPCs that died, by index. */
	List<Integer> deaths = new ArrayList<>();

	/** Our hitpoints, less the hits taken, and our prayer, where they went up. */
	Rise healed;
	Rise restored;

	/** We did. */
	boolean died;

	/** An animation of ours that may be an attack: a block and a cast are animations too. */
	static final class Swing
	{
		int animation;

		/** The index and id of the NPC we were on, or -1. */
		int target = -1;
		int npc = -1;

		/** The item in hand, and what it is as a punish weapon, or null when it isn't melee. */
		int item;
		PunishWeapon weapon;

		/** What each bonus hit of a punish with it comes to - see {@link PunishWeapon#bonus}. */
		int bonus;

		/** Whether it was an ancient spell. A drain in chat doesn't say so: a swing can drain too. */
		boolean isCast()
		{
			return animation == AnimationID.ZAROS_CASTING
				|| animation == AnimationID.ZAROS_CASTING_WALKMERGE
				|| animation == AnimationID.ZAROS_VERTICAL_CASTING
				|| animation == AnimationID.ZAROS_VERTICAL_CASTING_WALKMERGE
				|| animation == AnimationID.ZAROS_VERTICAL_CASTING_PRIORITY;
		}

		boolean isAtBoss()
		{
			return target >= 0 && DoomMetricsPlugin.isDoomBoss(npc);
		}
	}

	static final class Shot
	{
		int projectile;

		/** The tick it started to move on, and the client cycles it flies for. */
		int started;
		int length;

		/** The index of the NPC it flies at. */
		int target;
	}

	enum By
	{
		US,

		/** Drawn as another player's. The fight is solo, so it is a punish's bonus or the game's. */
		OTHERS,

		/** Only a special attack burns. */
		BURN
	}

	static final class Hit
	{
		int target;
		int npc;
		int amount;
		By by;

		/** Only hits on the boss count, and not those its shield takes. */
		boolean counts()
		{
			return npc == NpcID.DOM_BOSS || npc == NpcID.DOM_BOSS_BURROWED;
		}
	}

	/** A level that went up. */
	static final class Rise
	{
		int from;
		int to;

		/** The trained level, as far as it comes back by itself, and every how many ticks. */
		int level;
		int period;

		/** What was accounted for already: food, potions, and heals with a hitsplat of their own. */
		int known;
	}
}
