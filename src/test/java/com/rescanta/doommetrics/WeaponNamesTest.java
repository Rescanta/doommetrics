package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** Which weapon is which, by the name every recolour and ornament of it carries. */
public class WeaponNamesTest
{
	@Test
	public void punishWeaponsAreKnownInEveryForm()
	{
		assertEquals(PunishWeapon.SCYTHE, PunishWeapon.named("Scythe of vitur"));
		assertEquals(PunishWeapon.SCYTHE, PunishWeapon.named("Sanguine scythe of vitur"));
		assertEquals(PunishWeapon.NOXIOUS_HALBERD, PunishWeapon.named("Noxious halberd"));
		assertEquals(PunishWeapon.CRYSTAL_HALBERD, PunishWeapon.named("Crystal halberd (Cadarn)"));
		assertEquals(PunishWeapon.OTHER, PunishWeapon.named("Dragon claws"));
		assertEquals(PunishWeapon.OTHER, PunishWeapon.named(null));
	}

	@Test
	public void specWeaponsAreKnownInEveryForm()
	{
		assertEquals(SpecWeapon.ZARYTE_CROSSBOW, SpecWeapon.named("Zaryte crossbow"));
		assertEquals(SpecWeapon.TOXIC_BLOWPIPE, SpecWeapon.named("Blazing blowpipe"));
		assertEquals(SpecWeapon.SARADOMIN_GODSWORD, SpecWeapon.named("Saradomin godsword (or)"));
		assertEquals(SpecWeapon.ANCIENT_GODSWORD, SpecWeapon.named("Ancient godsword"));
		assertEquals(SpecWeapon.ELDRITCH_STAFF, SpecWeapon.named("Eldritch nightmare staff"));
		assertEquals(SpecWeapon.OTHER, SpecWeapon.named("Volatile nightmare staff"));
		assertEquals(SpecWeapon.OTHER, SpecWeapon.named(null));
	}

	/** 20% of the visible strength bonus worn, rounded down. */
	@Test
	public void aPunishsBonusFollowsFromTheStrengthBonus()
	{
		assertEquals(16, PunishWeapon.bonus(80));
		assertEquals(24, PunishWeapon.bonus(123));
		assertEquals(27, PunishWeapon.bonus(137));
		assertEquals(29, PunishWeapon.bonus(147));
		assertEquals(0, PunishWeapon.bonus(0));
		assertEquals(0, PunishWeapon.bonus(-5));
	}

	@Test
	public void meleeIsReadFromTheBonuses()
	{
		// Dragon claws, and a scythe.
		assertTrue(PunishWeapon.isMelee(41, 57, -4, 0, 0));
		assertTrue(PunishWeapon.isMelee(70, 110, 30, 0, -6));

		// A toxic blowpipe, and an eldritch nightmare staff.
		assertFalse(PunishWeapon.isMelee(0, 0, 0, 30, 0));
		assertFalse(PunishWeapon.isMelee(0, 0, 0, 0, 16));
	}
}
