package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.google.gson.JsonSerializer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuEntry;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Projectile;
import net.runelite.api.Skill;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.FakeXpDrop;
import net.runelite.api.events.GraphicChanged;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.ProjectileMoved;
import net.runelite.api.gameval.AnimationID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.SpotanimID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import org.junit.Before;
import org.junit.Test;

/** The recorder against a client that isn't there: what a tick's events are written down as. */
public class CombatRecorderTest
{
	private static final int BOSS_INDEX = 40;
	private static final int SCYTHE_SWING = 8056;

	private final Client client = mock(Client.class);
	private final DoomMetricsConfig config = mock(DoomMetricsConfig.class);
	private final GameItems items = mock(GameItems.class);
	private final Player player = mock(Player.class);
	private final NPC boss = mock(NPC.class);

	private final List<FightTick> written = new ArrayList<>();
	private final List<String> counted = new ArrayList<>();
	private boolean running = true;
	private int tick = 100;

	/** Every tick is written to the log this way. */
	private final Gson gson = new GsonBuilder().registerTypeAdapter(FightTick.class,
		(JsonSerializer<FightTick>) (tick, type, context) ->
		{
			written.add(tick);
			return JsonNull.INSTANCE;
		}).create();

	private final CombatRecorder recorder = new CombatRecorder(client, config, items, gson,
		() -> running, (metric, amount, tick, why) -> counted.add(metric.key() + " " + amount));

	@Before
	public void setUp()
	{
		when(config.debugLogging()).thenReturn(true);
		when(client.getLocalPlayer()).thenReturn(player);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(1000);
		when(client.getSkillExperience(Skill.HITPOINTS)).thenReturn(1_000_000);
		when(client.getRealSkillLevel(Skill.HITPOINTS)).thenReturn(99);
		when(client.getRealSkillLevel(Skill.PRAYER)).thenReturn(99);
		level(Skill.HITPOINTS, 70);
		level(Skill.PRAYER, 50);
		when(boss.getId()).thenReturn(NpcID.DOM_BOSS);
		when(boss.getIndex()).thenReturn(BOSS_INDEX);
		wield(ItemID.SCYTHE_OF_VITUR, "Scythe of vitur", true);
		carry(ItemID.SHARK, ItemID.SHARK, ItemID._4DOSEPRAYERRESTORE);
		when(items.gives(ItemID.SHARK, Skill.HITPOINTS)).thenReturn(20);
		when(items.gives(ItemID._4DOSEPRAYERRESTORE, Skill.PRAYER)).thenReturn(31);

		recorder.runStarted();
		recorder.bossSpawned(boss);
	}

	private void level(Skill skill, int level)
	{
		when(client.getBoostedSkillLevel(skill)).thenReturn(level);
	}

	private void wield(int itemId, String name, boolean melee)
	{
		when(items.equipped(EquipmentInventorySlot.WEAPON)).thenReturn(itemId);
		when(items.name(itemId)).thenReturn(name);
		when(items.isMeleeWeapon(itemId)).thenReturn(melee);
	}

	/** The inventory as it is from now on: one of each of these. */
	private void carry(int... itemIds)
	{
		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(
			Arrays.stream(itemIds).mapToObj(id -> new Item(id, 1)).toArray(Item[]::new));
		Map<Integer, Integer> carried = GameItems.count(inventory);
		when(items.carried()).thenReturn(carried);
		recorder.itemContainerChanged(new ItemContainerChanged(InventoryID.INV, inventory));
	}

	private void splat(Actor target, int type, int amount)
	{
		Hitsplat hitsplat = mock(Hitsplat.class);
		when(hitsplat.getHitsplatType()).thenReturn(type);
		when(hitsplat.getAmount()).thenReturn(amount);
		when(hitsplat.isMine()).thenCallRealMethod();
		when(hitsplat.isOthers()).thenCallRealMethod();

		HitsplatApplied event = new HitsplatApplied();
		event.setActor(target);
		event.setHitsplat(hitsplat);
		recorder.hitsplatApplied(event);
	}

	private void animate(Actor actor, int animation)
	{
		when(actor.getAnimation()).thenReturn(animation);
		AnimationChanged event = new AnimationChanged();
		event.setActor(actor);
		recorder.animationChanged(event);
	}

	private void click(String option)
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getOption()).thenReturn(option);
		recorder.menuOptionClicked(new MenuOptionClicked(entry));
	}

	/** An Eldritch staff's spec, and the two ticks before its restore is due. */
	private void eldritchSpec()
	{
		wield(ItemID.NIGHTMARE_STAFF_ELDRITCH, "Eldritch nightmare staff", false);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(250);
		assertEquals(SpecWeapon.ELDRITCH_STAFF, endTick().spec);
		endTick();
		endTick();
	}

	private FightTick endTick()
	{
		when(client.getTickCount()).thenReturn(tick++);
		recorder.tickEnded();
		return written.get(written.size() - 1);
	}

	@Test
	public void aQuietTickSaysWhereTheBossIsAndNothingElse()
	{
		when(client.getVarbitValue(VarbitID.HPBAR_HUD_BASEHP)).thenReturn(575);
		FightTick quiet = endTick();

		assertEquals(100, quiet.tick);
		assertEquals(NpcID.DOM_BOSS, quiet.boss);
		assertEquals(575, quiet.bossHitpoints);
		assertNull(quiet.swing);
		assertNull(quiet.spec);
		assertNull(quiet.healed);
		assertNull(quiet.restored);
		assertEquals(0, quiet.experience);
	}

	/** The weapon, the target and the prayer are what the tick ends with, whatever came first. */
	@Test
	public void aSwingIsReadAsItsTickEnds()
	{
		wield(ItemID.TWISTED_BOW, "Twisted bow", false);
		animate(player, SCYTHE_SWING);
		wield(ItemID.SCYTHE_OF_VITUR, "Scythe of vitur", true);
		when(items.strengthBonus()).thenReturn(123);
		when(player.getInteracting()).thenReturn(boss);
		when(boss.getOverheadArchiveIds()).thenReturn(new int[]{-1, 440});

		FightTick swung = endTick();
		assertTrue(swung.praying);
		assertEquals(PunishWeapon.SCYTHE, swung.swing.weapon);
		assertEquals(24, swung.swing.bonus);
		assertEquals(BOSS_INDEX, swung.swing.target);

		splat(boss, HitsplatID.DAMAGE_ME, 40);
		splat(boss, HitsplatID.BLOCK_ME, 0);
		endTick();
		splat(boss, HitsplatID.DAMAGE_OTHER, 24);
		splat(boss, HitsplatID.DAMAGE_OTHER, 24);
		endTick();

		assertEquals(Arrays.asList("scythePunish 40", "scythePunish 24", "scythePunish 24"), counted);
	}

	@Test
	public void eatingAndAnimationsEndingAreNoSwings()
	{
		animate(player, AnimationID.HUMAN_EAT);
		animate(player, -1);
		assertNull(endTick().swing);
	}

	@Test
	public void thePrayerIsTheBosssWhileItIsThere()
	{
		when(boss.getOverheadArchiveIds()).thenReturn(new int[]{440});
		assertTrue(endTick().praying);

		when(boss.getOverheadArchiveIds()).thenReturn(new int[]{-1});
		assertFalse(endTick().praying);

		when(boss.getOverheadArchiveIds()).thenReturn(new int[]{440});
		recorder.npcDespawned(boss);
		assertFalse(endTick().praying);

		recorder.bossSpawned(boss);
		recorder.sceneCleared();
		assertEquals(0, endTick().boss);
	}

	/** Behind its shield the boss breaks the beam off by itself. */
	@Test
	public void aBeamIsOnlyCutOffOutsideTheShield()
	{
		animate(boss, AnimationID.DOM_BEAM_CANCEL);
		assertTrue(endTick().beamCut);

		when(boss.getId()).thenReturn(NpcID.DOM_BOSS_SHIELDED);
		animate(boss, AnimationID.DOM_BEAM_CANCEL);
		assertFalse(endTick().beamCut);
	}

	@Test
	public void energyThatFellIsASpecOfTheWeaponInHand()
	{
		wield(ItemID.SGS, "Saradomin godsword", true);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(500);
		level(Skill.HITPOINTS, 90);
		level(Skill.PRAYER, 60);

		assertEquals(SpecWeapon.SARADOMIN_GODSWORD, endTick().spec);
		assertEquals(Arrays.asList("sgsHeal 20", "sgsPrayer 10"), counted);

		// It comes back a bit at a time.
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(600);
		assertNull(endTick().spec);
	}

	/** A hit taken on the tick of a heal hides part of it. */
	@Test
	public void hitsTakenAreAddedBackToAHeal()
	{
		assertTrue(recorder.chatMessage("You drain some of your opponents' hitpoints."));
		splat(player, HitsplatID.DAMAGE_ME, 30);
		level(Skill.HITPOINTS, 55);
		endTick();

		assertEquals(Arrays.asList("bloodBarrage 15"), counted);
	}

	/** Holy water thrown at the kill heals with a splat of its own. */
	@Test
	public void aHealWithItsOwnSplatIsLeftOut()
	{
		recorder.chatMessage("You drain some of your opponents' hitpoints.");
		splat(player, HitsplatID.HEAL, 12);
		level(Skill.HITPOINTS, 90);
		endTick();

		assertEquals(Arrays.asList("bloodBarrage 8"), counted);
	}

	@Test
	public void whatWasEatenAndDrunkIsLeftOut()
	{
		recorder.chatMessage("You drain some of your opponents' hitpoints.");
		carry(ItemID.SHARK, ItemID._3DOSEPRAYERRESTORE);
		level(Skill.HITPOINTS, 95);
		level(Skill.PRAYER, 81);
		FightTick ate = endTick();

		assertEquals(20, ate.healed.known);
		assertEquals(31, ate.restored.known);
		assertEquals(Arrays.asList("bloodBarrage 5"), counted);
	}

	/** The Falador shield fills prayer up and stays in the inventory. */
	@Test
	public void aShieldsRefillIsNoRestoreOfTheStaffs()
	{
		eldritchSpec();
		click("Recharge-prayer");
		level(Skill.PRAYER, 99);
		assertEquals(49, endTick().restored.known);
		assertTrue(counted.isEmpty());

		// The staff's own comes after it, on top of full.
		level(Skill.PRAYER, 120);
		assertEquals(0, endTick().restored.known);
		assertEquals(Arrays.asList("eldritchPrayer 21"), counted);
	}

	/** Worn, its option reads differently. The refill may also come late. */
	@Test
	public void aRefillMayComeOnTheThirdTickAfterItsClick()
	{
		eldritchSpec();
		click("<col=ff9040>Recharge\u00a0Prayer</col>");
		endTick();
		endTick();
		level(Skill.PRAYER, 98);
		endTick();

		assertTrue(counted.isEmpty());
	}

	/** The first two shields give back a quarter and half of the level. */
	@Test
	public void aRefillThatIsNotToFullIsLeftOutToo()
	{
		eldritchSpec();
		click("Recharge-prayer");
		level(Skill.PRAYER, 74);
		endTick();

		assertTrue(counted.isEmpty());
	}

	/** On one tick, only what goes past full can't be the shield's. */
	@Test
	public void aRestoreOnTheTickOfARefillCountsPastFull()
	{
		eldritchSpec();
		click("Recharge-prayer");
		level(Skill.PRAYER, 110);
		endTick();

		assertEquals(Arrays.asList("eldritchPrayer 11"), counted);
	}

	/** Above full there is nothing for the shield to give. */
	@Test
	public void aClickAboveFullTakesNothingFromARestore()
	{
		level(Skill.PRAYER, 105);
		eldritchSpec();
		click("Recharge-prayer");
		level(Skill.PRAYER, 120);
		assertEquals(0, endTick().restored.known);

		assertEquals(Arrays.asList("eldritchPrayer 15"), counted);
	}

	@Test
	public void aRefillLongAfterItsClickIsNone()
	{
		click("Recharge-prayer");
		eldritchSpec();
		level(Skill.PRAYER, 99);
		endTick();

		assertEquals(Arrays.asList("eldritchPrayer 49"), counted);
	}

	/** The game reports a projectile on every frame it moves. */
	@Test
	public void aProjectileIsWrittenOnceFromTheTickItStartedOn()
	{
		Projectile arrow = mock(Projectile.class);
		when(arrow.getId()).thenReturn(Fight.ARROW);
		when(arrow.getTargetActor()).thenReturn(boss);
		when(arrow.getStartCycle()).thenReturn(3000);
		when(arrow.getEndCycle()).thenReturn(3025);
		ProjectileMoved moved = new ProjectileMoved();
		moved.setProjectile(arrow);

		when(client.getTickCount()).thenReturn(100);
		when(client.getGameCycle()).thenReturn(2990);
		recorder.projectileMoved(moved);
		when(client.getGameCycle()).thenReturn(3010);
		recorder.projectileMoved(moved);

		List<FightTick.Shot> shots = endTick().shots;
		assertEquals(1, shots.size());
		assertEquals(100, shots.get(0).started);
		assertEquals(25, shots.get(0).length);
		assertEquals(BOSS_INDEX, shots.get(0).target);
	}

	/** One first seen in the air, 35 cycles after it left. */
	@Test
	public void aProjectileSeenLateStillStartedWhenItDid()
	{
		Projectile arrow = mock(Projectile.class);
		when(arrow.getTargetActor()).thenReturn(boss);
		when(arrow.getStartCycle()).thenReturn(3000);
		ProjectileMoved moved = new ProjectileMoved();
		moved.setProjectile(arrow);

		when(client.getTickCount()).thenReturn(100);
		when(client.getGameCycle()).thenReturn(3035);
		recorder.projectileMoved(moved);

		assertEquals(99, endTick().shots.get(0).started);
	}

	@Test
	public void whatFliesAtUsIsNotOurs()
	{
		Projectile rock = mock(Projectile.class);
		when(rock.getTargetActor()).thenReturn(player);
		ProjectileMoved moved = new ProjectileMoved();
		moved.setProjectile(rock);
		recorder.projectileMoved(moved);

		assertTrue(endTick().shots.isEmpty());
	}

	@Test
	public void splatsAreToldApartByWhoDealtThem()
	{
		splat(boss, HitsplatID.DAMAGE_MAX_ME, 50);
		splat(boss, HitsplatID.DAMAGE_OTHER, 24);
		splat(boss, HitsplatID.BURN, 5);
		splat(boss, HitsplatID.HEAL, 9);

		List<FightTick.Hit> hits = endTick().hits;
		assertEquals(3, hits.size());
		assertEquals(FightTick.By.US, hits.get(0).by);
		assertEquals(FightTick.By.OTHERS, hits.get(1).by);
		assertEquals(FightTick.By.BURN, hits.get(2).by);
	}

	@Test
	public void deathsAreOursOrAnNpcs()
	{
		recorder.actorDeath(new ActorDeath(boss));
		FightTick kill = endTick();
		assertEquals(Arrays.asList(BOSS_INDEX), kill.deaths);
		assertFalse(kill.died);

		recorder.actorDeath(new ActorDeath(player));
		assertTrue(endTick().died);
	}

	@Test
	public void aHealingSpellIsKnownByItsImpact()
	{
		when(boss.hasSpotAnim(anyInt())).thenAnswer(
			call -> call.<Integer>getArgument(0) == SpotanimID.SANGUINESTI_STAFF_IMPACT);
		GraphicChanged event = new GraphicChanged();
		event.setActor(boss);
		recorder.graphicChanged(event);

		assertTrue(endTick().healSpell);
		assertFalse(endTick().healSpell);
	}

	/** At 200 million the skill stands still, and the game sends drops in its place. */
	@Test
	public void experienceIsReadFromTheSkillOrTheDrop()
	{
		when(client.getSkillExperience(Skill.HITPOINTS)).thenReturn(1_000_086);
		assertEquals(86, endTick().experience);

		recorder.fakeXpDrop(new FakeXpDrop(Skill.HITPOINTS, 40));
		recorder.fakeXpDrop(new FakeXpDrop(Skill.RANGED, 120));
		assertEquals(40, endTick().experience);
	}

	/** Between runs nothing is written, and what changed meanwhile is no part of the next. */
	@Test
	public void nothingIsWrittenOutsideARun()
	{
		running = false;
		assertFalse(recorder.chatMessage("You drain some of your opponents' hitpoints."));
		animate(player, SCYTHE_SWING);
		splat(boss, HitsplatID.DAMAGE_ME, 40);
		carry(ItemID.SHARK);
		level(Skill.HITPOINTS, 10);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(200);
		when(client.getTickCount()).thenReturn(tick++);
		recorder.tickEnded();
		assertTrue(written.isEmpty());

		level(Skill.HITPOINTS, 99);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(100);
		running = true;
		recorder.runStarted();
		FightTick first = endTick();
		assertNull(first.swing);
		assertFalse(first.bloodSpell);
		assertTrue(first.hits.isEmpty());
		assertNull(first.healed);
		assertNull(first.spec);
	}

	@Test
	public void nullMessagesAndMissingLocalPlayerDoNotThrow()
	{
		assertFalse(recorder.chatMessage(null));
		click(null);
		click("");

		animate(player, SCYTHE_SWING);
		when(client.getLocalPlayer()).thenReturn(null);
		FightTick swung = endTick();
		assertEquals(-1, swung.swing.target);
	}

	@Test
	public void whatWasUnderWayBeforeARunIsNoPartOfIt()
	{
		wield(ItemID.SGS, "Ancient godsword", true);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(500);
		assertEquals(SpecWeapon.ANCIENT_GODSWORD, endTick().spec);

		recorder.runStarted();
		tick += 8;
		splat(boss, HitsplatID.DAMAGE_ME, 25);
		endTick();
		assertTrue(counted.isEmpty());
	}

	/** What the log holds is all it takes to work the figures out again. */
	@Test
	public void aTickReadsBackFromTheLogAsItWas()
	{
		animate(player, SCYTHE_SWING);
		splat(boss, HitsplatID.DAMAGE_ME, 40);
		level(Skill.PRAYER, 60);
		recorder.actorDeath(new ActorDeath(boss));
		wield(ItemID.ZARYTE_XBOW, "Zaryte crossbow", false);
		when(client.getVarpValue(VarPlayerID.SA_ENERGY)).thenReturn(500);

		Gson plain = new Gson();
		String logged = plain.toJson(endTick());
		assertEquals(logged, plain.toJson(plain.fromJson(logged, FightTick.class)));
	}
}
