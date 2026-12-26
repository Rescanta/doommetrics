package com.rescanta.doommetrics;

import static com.rescanta.doommetrics.Fight.ARROW;
import static com.rescanta.doommetrics.Fight.BOLT;
import static com.rescanta.doommetrics.Fight.BOSS;
import static com.rescanta.doommetrics.Fight.LARVA;
import static com.rescanta.doommetrics.Fight.THRALL;
import static com.rescanta.doommetrics.Fight.healed;
import static com.rescanta.doommetrics.Fight.hits;
import static com.rescanta.doommetrics.Fight.others;
import static com.rescanta.doommetrics.Fight.praying;
import static com.rescanta.doommetrics.Fight.restored;
import static com.rescanta.doommetrics.Fight.shot;
import static com.rescanta.doommetrics.Fight.spec;
import static com.rescanta.doommetrics.Fight.swing;
import static org.junit.Assert.assertEquals;
import java.util.Arrays;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.NpcID;
import org.junit.Test;

/** Each rule of the combat counters on a fight of a few ticks. */
public class CombatTrackerTest
{
	private final Fight fight = new Fight();

	private void counts(String... expected)
	{
		assertEquals(Arrays.asList(expected), fight.counted());
	}

	@Test
	public void aMeleeSwingIntoThePrayerIsAPunish()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE))
			.at(11, hits(40, 0, 11));

		counts("scythePunish 40@11", "scythePunish 11@11");
	}

	/** The prayer drops on the tick of the swing it was up for. */
	@Test
	public void aSwingOnTheTickThePrayerDropsIsAPunish()
	{
		fight.at(9, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD))
			.at(11, hits(52));

		counts("noxiousHalberdPunish 52@11");
	}

	@Test
	public void aSwingAtABossThatDoesNotPrayCountsNothing()
	{
		fight.at(8, praying()).at(10, swing(PunishWeapon.SCYTHE))
			.at(11, hits(40, 20, 11));

		counts();
	}

	/** Made as the boss starts its beam, before any prayer is up to be seen; brings no bonus. */
	@Test
	public void aSwingThatCutsTheBeamOffIsAPunishWithNoBonus()
	{
		fight.at(10, swing(PunishWeapon.CRYSTAL_HALBERD, 24))
			.at(11, tick -> tick.beamCut = true).at(11, hits(33))
			.at(12, others(8, 35));

		counts("crystalHalberdPunish 33@11");
	}

	/** Its hit is on the boss before the beam has begun. */
	@Test
	public void aSwingEarlierThanTheOneThatCutTheBeamOffIsNoPunish()
	{
		fight.at(9, swing(PunishWeapon.OTHER)).at(11, tick -> tick.beamCut = true)
			.at(11, hits(33));

		counts();
	}

	/** Some staves count as melee by their bonuses, but a cast is no swing, drained or splashed. */
	@Test
	public void aSpellCastIntoThePrayerIsNoPunish()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.OTHER))
			.at(10, tick -> tick.swing.animation = AnimationID.ZAROS_VERTICAL_CASTING_WALKMERGE)
			.at(10, tick -> tick.bloodSpell = true)
			.at(11, hits(20)).at(13, hits(30))
			.at(20, praying()).at(20, swing(PunishWeapon.OTHER))
			.at(20, tick -> tick.swing.animation = AnimationID.ZAROS_CASTING)
			.at(21, hits(20));

		counts();
	}

	/** A melee hit can drain as a blood spell does, and an earlier spell can land on its tick. */
	@Test
	public void aSwingThatDrainsOrMeetsASpellsImpactIsStillAPunish()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE, 24))
			.at(10, tick -> tick.bloodSpell = true)
			.at(11, hits(40)).at(12, others(24))
			.at(20, praying()).at(20, swing(PunishWeapon.NOXIOUS_HALBERD, 29))
			.at(20, tick -> tick.healSpell = true)
			.at(21, hits(50)).at(22, others(29));

		counts("scythePunish 40@11", "scythePunish 24@12",
			"noxiousHalberdPunish 50@21", "noxiousHalberdPunish 29@22");
	}

	/** Only hits on the boss bring a bonus, so what else hurts it then is a larva or its shield. */
	@Test
	public void aSwingAtALarvaDuringThePrayerBringsNoBonus()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD, 29))
			.at(10, tick ->
			{
				tick.swing.target = LARVA;
				tick.swing.npc = NpcID.DOM_DEMONIC_ENERGY;
			})
			.at(11, hits(FightTick.By.US, LARVA, NpcID.DOM_DEMONIC_ENERGY, 2))
			.at(12, others(24));

		counts();
	}

	/** A block or thrall summon with a melee weapon in hand has no target and cannot land a punish. */
	@Test
	public void anAnimationWithoutATargetIsNoPunish()
	{
		fight.at(10, praying()).at(10, tick ->
		{
			tick.swing = new FightTick.Swing();
			tick.swing.weapon = PunishWeapon.NOXIOUS_HALBERD;
			tick.swing.bonus = 29;
		}).at(11, hits(40)).at(12, others(29));

		counts();
	}

	/** A non-spec punish lands only on S+1, so a 1-tick-off thrall hit on S+2 is not stolen. */
	@Test
	public void aNormalPunishDoesNotStealAThrallHitOnTheBonusTick()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD, 29))
			.at(11, hits(40))
			.at(11, shot(THRALL, 65))
			.at(12, hits(2))
			.at(12, others(29, 8));

		counts("noxiousHalberdPunish 40@11", "noxiousHalberdPunish 29@12");
	}

	@Test
	public void anArrowLandingWithAPunishIsLeftToTheBow()
	{
		fight.at(6, swing(null)).at(8, shot(ARROW, 80))
			.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD))
			.at(11, hits(61, 48));

		counts("noxiousHalberdPunish 48@11");
	}

	/** The one flown out to land on this tick comes ahead of the one a tick out. */
	@Test
	public void aThrallsHitIsNotThePunishs()
	{
		fight.at(8, shot(THRALL, 95))
			.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE))
			.at(11, hits(3, 30, 15, 7));

		counts("scythePunish 30@11", "scythePunish 15@11", "scythePunish 7@11");
	}

	@Test
	public void aZombieThrallsHitIsNotThePunishs()
	{
		fight.at(10, tick -> tick.thrallSwing = true)
			.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD))
			.at(11, hits(2, 30));

		counts("noxiousHalberdPunish 30@11");
	}

	/** No thrall hits for more than three. */
	@Test
	public void aHitTooBigForAThrallIsThePunishs()
	{
		fight.at(10, tick -> tick.thrallSwing = true)
			.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD))
			.at(11, hits(4));

		counts("noxiousHalberdPunish 4@11");
	}

	@Test
	public void aPunishBringsABonusForEachOfItsHits()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE, 24))
			.at(11, hits(40, 20, 0)).at(12, others(24, 24, 24));

		counts("scythePunish 40@11", "scythePunish 20@11",
			"scythePunish 24@12", "scythePunish 24@12", "scythePunish 24@12");
	}

	/** A larva going off beside the boss is drawn the same, and so is what the shield stored. */
	@Test
	public void whatElseIsDrawnAsAnothersIsNoBonus()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD, 29))
			.at(11, hits(40)).at(12, others(8, 29, 50)).at(13, others(26));

		counts("noxiousHalberdPunish 40@11", "noxiousHalberdPunish 29@12");
	}

	@Test
	public void thereIsNoMoreThanABonusForEachHit()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD, 9))
			.at(11, hits(40))
			.at(12, hits(FightTick.By.OTHERS, LARVA, NpcID.DOM_DEMONIC_ENERGY, 9))
			.at(12, others(9, 9));

		counts("noxiousHalberdPunish 40@11", "noxiousHalberdPunish 9@12");
	}

	/** The last bonus is cut down to what the boss had left. */
	@Test
	public void aBonusThatKilledCountsForWhatItTook()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE, 24))
			.at(11, hits(40, 20, 10)).at(12, others(24, 9))
			.at(12, tick -> tick.deaths.add(BOSS));

		counts("scythePunish 40@11", "scythePunish 20@11", "scythePunish 10@11",
			"scythePunish 24@12", "scythePunish 9@12");
	}

	/** Gear changed on the way there can throw the size out; then the biggest will do. */
	@Test
	public void aBonusOfAnotherSizeCountsWhenNoneIsExact()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.NOXIOUS_HALBERD, 29))
			.at(11, hits(40)).at(12, others(27));

		counts("noxiousHalberdPunish 40@11", "noxiousHalberdPunish 27@12");
	}

	@Test
	public void hitsOnLarvaeAndOnTheShieldDoNotCount()
	{
		fight.at(10, praying()).at(10, swing(PunishWeapon.SCYTHE))
			.at(11, hits(FightTick.By.US, BOSS, NpcID.DOM_BOSS_SHIELDED, 40))
			.at(11, hits(FightTick.By.US, LARVA, NpcID.DOM_DEMONIC_ENERGY, 10));

		counts();
	}

	@Test
	public void aCrossbowSpecIsItsBolt()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW)).at(10, swing(null))
			.at(12, shot(BOLT, 25)).at(13, hits(99));

		counts("zcbDamage 99@13");
	}

	/** Its projectile leaves a tick early, two ticks after a zombie thrall's attack. */
	@Test
	public void aSpecThatFiresSoonerIsStillItsProjectiles()
	{
		fight.at(9, tick -> tick.thrallSwing = true)
			.at(10, spec(SpecWeapon.OTHER)).at(10, swing(null))
			.at(11, shot(699, 80)).at(14, hits(20));

		counts("otherSpecDamage 20@14");
	}

	/** The bow shot next is under way before the bolt has landed. */
	@Test
	public void anArrowBehindASpecsBoltIsLeftToTheBow()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW)).at(10, swing(null))
			.at(12, shot(BOLT, 110)).at(16, hits(99))
			.at(15, swing(null)).at(17, shot(ARROW, 25)).at(18, hits(70));

		counts("zcbDamage 99@16");
	}

	@Test
	public void aSpecAtALarvaDoesNotCount()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW)).at(10, swing(null))
			.at(12, shot(BOLT, 25, LARVA))
			.at(13, hits(FightTick.By.US, LARVA, NpcID.DOM_DEMONIC_ENERGY, 60))
			.at(13, hits(44));

		counts();
	}

	/** Two knives leave on one spec. */
	@Test
	public void bothProjectilesOfASpecCount()
	{
		fight.at(10, spec(SpecWeapon.OTHER)).at(10, swing(null))
			.at(12, shot(699, 25)).at(12, shot(699, 25)).at(13, hits(20, 21));

		counts("otherSpecDamage 20@13", "otherSpecDamage 21@13");
	}

	@Test
	public void theLastHitsOfAClawSpecComeATickLater()
	{
		fight.at(10, spec(SpecWeapon.OTHER)).at(10, swing(PunishWeapon.OTHER))
			.at(11, hits(20, 10)).at(12, hits(5, 6));

		counts("otherSpecDamage 20@11", "otherSpecDamage 10@11",
			"otherSpecDamage 5@12", "otherSpecDamage 6@12");
	}

	/** A spec swung into the prayer is the punish's, so no hit is in two counters. */
	@Test
	public void aSpecSwungIntoThePrayerIsThePunishs()
	{
		fight.at(10, praying()).at(10, spec(SpecWeapon.OTHER))
			.at(10, swing(PunishWeapon.NOXIOUS_HALBERD)).at(11, hits(50, 12));

		counts("noxiousHalberdPunish 50@11", "noxiousHalberdPunish 12@11");
	}

	@Test
	public void burnsAreASpecs()
	{
		fight.at(10, hits(FightTick.By.BURN, BOSS, NpcID.DOM_BOSS, 7))
			.at(14, hits(FightTick.By.BURN, LARVA, NpcID.DOM_DEMONIC_ENERGY, 7));

		counts("otherSpecDamage 7@10");
	}

	/** Its swing, its heal eight ticks on, and a hit of its own the tick after. */
	@Test
	public void anAncientGodswordSpecHitsHealsAndHitsAgain()
	{
		fight.at(10, spec(SpecWeapon.ANCIENT_GODSWORD)).at(10, swing(PunishWeapon.OTHER))
			.at(11, hits(44)).at(18, healed(50, 75)).at(19, hits(25));

		counts("otherSpecDamage 44@11", "agsHeal 25@18", "otherSpecDamage 25@19");
	}

	/** Blood Sacrifice is always 25; an arrow of another size beside it is not. */
	@Test
	public void anotherHitDueWithTheSacrificeIsNotIt()
	{
		fight.at(10, spec(SpecWeapon.ANCIENT_GODSWORD))
			.at(15, swing(null)).at(17, shot(ARROW, 50)).at(19, hits(61, 25));

		counts("otherSpecDamage 25@19");
	}

	/** Two specs in a row each pay out on a tick of their own. */
	@Test
	public void bothOfTwoGodswordSpecsHeal()
	{
		fight.at(10, spec(SpecWeapon.ANCIENT_GODSWORD)).at(16, spec(SpecWeapon.ANCIENT_GODSWORD))
			.at(18, healed(40, 65)).at(24, healed(65, 80));

		counts("agsHeal 25@18", "agsHeal 15@24");
	}

	/** They share one number; the godsword's part of it is known. */
	@Test
	public void aBarrageOnTheTickOfASacrificeIsToldApart()
	{
		fight.at(10, spec(SpecWeapon.ANCIENT_GODSWORD))
			.at(18, tick -> tick.bloodSpell = true).at(18, healed(40, 71));

		counts("agsHeal 25@18", "bloodBarrage 6@18");
	}

	@Test
	public void aBloodSpellHealsOnTheTickOfItsCast()
	{
		fight.at(10, tick -> tick.bloodSpell = true).at(10, healed(60, 72)).at(11, healed(72, 73));

		counts("bloodBarrage 12@10");
	}

	/** A single point is a drip's only when nothing else can explain it. */
	@Test
	public void aHealOrARestoreOfOnePointCounts()
	{
		fight.at(10, tick -> tick.bloodSpell = true).at(10, healed(60, 61))
			.at(20, spec(SpecWeapon.ELDRITCH_STAFF)).at(23, restored(50, 51))
			.at(30, spec(SpecWeapon.SARADOMIN_GODSWORD)).at(30, restored(50, 51));

		counts("bloodBarrage 1@10", "eldritchPrayer 1@23", "sgsPrayer 1@30");
	}

	@Test
	public void otherHealingSpellsAreACounterOfTheirOwn()
	{
		fight.at(10, tick -> tick.healSpell = true).at(10, healed(60, 72));

		counts("otherSpell 12@10");
	}

	@Test
	public void aBlowpipeSpecHealsAsItIsMade()
	{
		fight.at(10, spec(SpecWeapon.TOXIC_BLOWPIPE)).at(10, swing(null)).at(10, healed(60, 81))
			.at(12, shot(1043, 25)).at(13, hits(42));

		counts("bpHeal 21@10", "otherSpecDamage 42@13");
	}

	@Test
	public void healingBladeHealsAndRestoresAsItIsMade()
	{
		fight.at(10, spec(SpecWeapon.SARADOMIN_GODSWORD)).at(10, swing(PunishWeapon.OTHER))
			.at(10, healed(60, 90)).at(10, restored(20, 35)).at(11, hits(60));

		counts("sgsHeal 30@10", "sgsPrayer 15@10", "otherSpecDamage 60@11");
	}

	/** Its spell flies unseen, and lands and restores after three ticks. */
	@Test
	public void anEldritchSpecRestoresAsItLands()
	{
		fight.at(10, spec(SpecWeapon.ELDRITCH_STAFF)).at(10, swing(null))
			.at(13, hits(50)).at(13, restored(20, 45)).at(14, restored(45, 50));

		counts("eldritchPrayer 25@13", "otherSpecDamage 50@13");
	}

	/** A Spellbook Swap cast on the way holds it back. */
	@Test
	public void anEldritchSpecHeldBackStillCounts()
	{
		fight.at(10, spec(SpecWeapon.ELDRITCH_STAFF)).at(16, restored(20, 45));
		counts("eldritchPrayer 25@16");
	}

	@Test
	public void aRestoreTooLateForAnEldritchSpecIsNotIts()
	{
		fight.at(10, spec(SpecWeapon.ELDRITCH_STAFF)).at(17, restored(20, 45));
		counts();
	}

	/** The respawn fills every level, on a tick a heal may be due. */
	@Test
	public void aDeathTakesEveryHealUnderWayWithIt()
	{
		fight.at(10, spec(SpecWeapon.ANCIENT_GODSWORD)).at(12, spec(SpecWeapon.ELDRITCH_STAFF))
			.at(14, tick -> tick.died = true)
			.at(15, restored(0, 99)).at(18, healed(0, 99));

		counts();
	}

	/** What was fired before we died still lands. */
	@Test
	public void aDeathDoesNotTakeTheHitsWithIt()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW)).at(10, swing(null))
			.at(12, shot(BOLT, 25)).at(12, tick -> tick.died = true).at(13, hits(99));

		counts("zcbDamage 99@13");
	}

	/** A repeated spec plays no animation, and its projectile still counts for it. */
	@Test
	public void aSpecWithoutAnAnimationStillCounts()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW))
			.at(12, shot(BOLT, 25)).at(13, hits(99));

		counts("zcbDamage 99@13");
	}

	/** An unclaimed attack a tick before the shot comes ahead of twinning an earlier spec. */
	@Test
	public void anUnclaimedAttackIsMatchedBeforeTwinningAnEarlierSpec()
	{
		fight.at(10, spec(SpecWeapon.ZARYTE_CROSSBOW)).at(10, swing(null))
			.at(11, swing(null))
			.at(12, shot(BOLT, 25)).at(12, shot(ARROW, 55))
			.at(13, hits(99)).at(14, hits(50));

		counts("zcbDamage 99@13");
	}

	/** An SGS spec on an Eldritch restore tick closes the Eldritch window too. */
	@Test
	public void anSgsSpecOnAnEldritchRestoreTickClosesTheEldritchWindow()
	{
		fight.at(10, spec(SpecWeapon.ELDRITCH_STAFF))
			.at(13, spec(SpecWeapon.SARADOMIN_GODSWORD)).at(13, restored(20, 45))
			.at(14, restored(45, 48));

		counts("sgsPrayer 25@13");
	}

	/** Skipped ticks past a sacrifice's heal tick do not leave it waiting forever. */
	@Test
	public void aSacrificePastItsHealTickIsDropped()
	{
		int[] counted = {0};
		CombatTracker tracker = new CombatTracker((metric, amount, tick, why) -> counted[0]++);

		FightTick spec = new FightTick();
		spec.tick = 10;
		spec.spec = SpecWeapon.ANCIENT_GODSWORD;
		tracker.next(spec);

		FightTick late = new FightTick();
		late.tick = 25;
		healed(50, 75).accept(late);
		tracker.next(late);

		assertEquals(0, counted[0]);
	}

	/** The tick counter starts over at a login, and nothing made before it is under way after. */
	@Test
	public void aLoginForgetsWhatWasUnderWayAndTheRegenGrid()
	{
		int[] counted = {0};
		CombatTracker tracker = new CombatTracker((metric, amount, tick, why) -> counted[0]++);

		FightTick drip = new FightTick();
		drip.tick = 100;
		restored(70, 71).accept(drip);
		tracker.next(drip);

		FightTick before = new FightTick();
		before.tick = 110;
		before.spec = SpecWeapon.ANCIENT_GODSWORD;
		tracker.next(before);

		FightTick login = new FightTick();
		login.tick = 2;
		tracker.next(login);

		FightTick after = new FightTick();
		after.tick = 118;
		healed(50, 75).accept(after);
		tracker.next(after);
		assertEquals(0, counted[0]);

		// Past the pre-relog drip tick (100 + 12*2 = 124), the old grid must not deduct a point.
		int[] restored = {0};
		CombatTracker tracker2 = new CombatTracker((metric, amount, tick, why) -> restored[0] += amount);
		tracker2.next(drip);
		tracker2.next(login);
		FightTick sgs = new FightTick();
		sgs.tick = 124;
		sgs.spec = SpecWeapon.SARADOMIN_GODSWORD;
		restored(50, 70).accept(sgs);
		tracker2.next(sgs);
		assertEquals(20, restored[0]);
	}
}
