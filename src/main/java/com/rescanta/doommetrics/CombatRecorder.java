package com.rescanta.doommetrics;

import com.google.gson.Gson;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.NPC;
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
import net.runelite.client.util.Text;

/**
 * Writes down what each game tick of a run says as a {@link FightTick}, and hands it to
 * {@link CombatTracker} as the tick ends. Whatever the game can be asked for is read then, when all
 * of the tick's updates are in, so the order they came in doesn't matter. With debug logging on
 * every tick goes to the log, which is all it takes to work a run's figures out again. Client
 * thread only.
 */
@Slf4j
class CombatRecorder
{
	/** The only signal a blood spell's heal gives - its impact graphic is never reported. */
	private static final String BLOOD_DRAIN = "drain some of your opponent";

	/** The impacts of the other healing spells, mainly the Sanguinesti staff's. */
	private static final int[] HEAL_IMPACTS = {
		SpotanimID.BLOOD_RUSH_IMPACT,
		SpotanimID.SPELL_BLOOD_BURST_IMPACT,
		SpotanimID.BLOOD_BLITZ_IMPACT,
		SpotanimID.SANGUINESTI_STAFF_IMPACT,
		SpotanimID.SANGUINESTI_STAFF_IMPACT_JUSTICIAR
	};

	/** The Falador shield's option, which has a dash in the inventory and none when it is worn. */
	private static final String REFILL_OPTION = "recharge prayer";

	/** A refill comes on the tick after its click, or a little later on a slow connection. */
	private static final int REFILL_TICKS = 3;

	private static final int PRAYER_REGEN_PERIOD = 12;
	private static final int HITPOINTS_REGEN_PERIOD = 100;
	private static final int CYCLES_PER_TICK = 30;

	private final Client client;
	private final DoomMetricsConfig config;
	private final GameItems items;
	private final Gson gson;
	private final BooleanSupplier running;
	private final CombatTracker tracker;

	/** The tick being written. */
	private FightTick now = new FightTick();

	/** Held from its spawn; the same NPC across its standing, shielded and burrowed forms. */
	private NPC boss;

	/** Projectiles already written: the game reports one on every frame it moves. */
	private final Set<Projectile> seen = Collections.newSetFromMap(new IdentityHashMap<>());

	/** What these were as the last tick ended, so that a change can be read. */
	private int hitpoints;
	private int prayer;
	private int experience;
	private int specEnergy;
	private Map<Integer, Integer> carried;

	/** The hits taken this tick, and what is known to have been healed and restored on it. */
	private int taken;
	private int healed;
	private int restored;

	/** How many more ticks a refill that was clicked may come on. */
	private int refillTicks;

	/**
	 * @param running whether a run is in progress; nothing is written outside one
	 */
	CombatRecorder(Client client, DoomMetricsConfig config, GameItems items, Gson gson,
		BooleanSupplier running, CombatTracker.Sink sink)
	{
		this.client = client;
		this.config = config;
		this.items = items;
		this.gson = gson;
		this.running = running;
		this.tracker = new CombatTracker(sink);
	}

	/** A run starts, or is carried on: what came before it has no part in it. */
	void runStarted()
	{
		tracker.reset();
		seen.clear();
		refillTicks = 0;
		nextTick();
		carried = items.carried();
	}

	void bossSpawned(NPC npc)
	{
		boss = npc;
	}

	void npcDespawned(NPC npc)
	{
		if (npc == boss)
		{
			boss = null;
		}
	}

	/** Despawns are not delivered across a scene load. */
	void sceneCleared()
	{
		boss = null;
	}

	/**
	 * The blood spell's chat line, which is spam rather than a game message.
	 *
	 * @return whether the message was that line
	 */
	boolean chatMessage(String message)
	{
		if (message == null || !running.getAsBoolean())
		{
			return false;
		}

		boolean drained = message.contains(BLOOD_DRAIN);
		now.bloodSpell |= drained;
		return drained;
	}

	void animationChanged(AnimationChanged event)
	{
		if (!running.getAsBoolean())
		{
			return;
		}

		Actor actor = event.getActor();
		int animation = actor.getAnimation();

		if (actor == client.getLocalPlayer())
		{
			if (animation >= 0 && animation != AnimationID.HUMAN_EAT)
			{
				now.swing = new FightTick.Swing();
				now.swing.animation = animation;
			}
		}
		else if (actor == boss)
		{
			// Behind its shield the boss cancels the beam on its own.
			now.beamCut |= animation == AnimationID.DOM_BEAM_CANCEL
				&& boss.getId() != NpcID.DOM_BOSS_SHIELDED;
		}
		else if (animation == AnimationID.ZOMBIE_UPDATE_ATTACK_NORMAL_THRALL)
		{
			now.thrallSwing = true;
		}
	}

	/** What flies at an NPC. The fight is solo and a projectile names no source, so it is ours. */
	void projectileMoved(ProjectileMoved event)
	{
		Projectile projectile = event.getProjectile();

		if (!running.getAsBoolean() || !(projectile.getTargetActor() instanceof NPC)
			|| !seen.add(projectile))
		{
			return;
		}

		int late = Math.max(0, client.getGameCycle() - projectile.getStartCycle());
		FightTick.Shot shot = new FightTick.Shot();
		shot.projectile = projectile.getId();
		shot.started = client.getTickCount() - late / CYCLES_PER_TICK;
		shot.length = projectile.getEndCycle() - projectile.getStartCycle();
		shot.target = ((NPC) projectile.getTargetActor()).getIndex();
		now.shots.add(shot);
	}

	void hitsplatApplied(HitsplatApplied event)
	{
		if (!running.getAsBoolean())
		{
			return;
		}

		Hitsplat hitsplat = event.getHitsplat();

		if (event.getActor() == client.getLocalPlayer())
		{
			// A heal with a splat of its own is none we count: the holy water thrown at a kill.
			if (hitsplat.getHitsplatType() == HitsplatID.HEAL)
			{
				healed += hitsplat.getAmount();
			}
			else
			{
				taken += hitsplat.getAmount();
			}

			return;
		}

		FightTick.By by = hitsplat.isMine() ? FightTick.By.US
			: hitsplat.isOthers() ? FightTick.By.OTHERS
			: hitsplat.getHitsplatType() == HitsplatID.BURN ? FightTick.By.BURN : null;

		if (by != null && event.getActor() instanceof NPC)
		{
			NPC npc = (NPC) event.getActor();
			FightTick.Hit hit = new FightTick.Hit();
			hit.target = npc.getIndex();
			hit.npc = npc.getId();
			hit.amount = hitsplat.getAmount();
			hit.by = by;
			now.hits.add(hit);
		}
	}

	void actorDeath(ActorDeath event)
	{
		if (!running.getAsBoolean())
		{
			return;
		}

		if (event.getActor() == client.getLocalPlayer())
		{
			now.died = true;
		}
		else if (event.getActor() instanceof NPC)
		{
			now.deaths.add(((NPC) event.getActor()).getIndex());
		}
	}

	/** Healing spell impacts on a target. Blood barrage is read from chat instead. */
	void graphicChanged(GraphicChanged event)
	{
		if (!running.getAsBoolean() || event.getActor() == client.getLocalPlayer())
		{
			return;
		}

		for (int impact : HEAL_IMPACTS)
		{
			now.healSpell |= event.getActor().hasSpotAnim(impact);
		}
	}

	/**
	 * Food and potions leaving the inventory: what they give is no spec's or spell's. One dropped
	 * reads the same, which costs nothing unless a heal lands with it.
	 */
	void itemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.INV || !running.getAsBoolean())
		{
			return;
		}

		Map<Integer, Integer> before = carried;
		carried = GameItems.count(event.getItemContainer());

		if (before == null || carried == null)
		{
			return;
		}

		before.forEach((itemId, held) ->
		{
			int gone = held - carried.getOrDefault(itemId, 0);

			if (gone > 0)
			{
				healed += gone * items.gives(itemId, Skill.HITPOINTS);
				restored += gone * items.gives(itemId, Skill.PRAYER);
			}
		});
	}

	/** The shield stays in the inventory, so its refill only shows by the click. */
	void menuOptionClicked(MenuOptionClicked event)
	{
		if (running.getAsBoolean() && REFILL_OPTION.equalsIgnoreCase(
			Text.removeTags(event.getMenuOption()).replace('-', ' ')))
		{
			refillTicks = REFILL_TICKS;
		}
	}

	/** At 200 million experience the skill no longer moves, and the drop for a hit still comes. */
	void fakeXpDrop(FakeXpDrop event)
	{
		if (running.getAsBoolean() && event.getSkill() == Skill.HITPOINTS)
		{
			now.experience += event.getXp();
		}
	}

	void tickEnded()
	{
		if (!running.getAsBoolean())
		{
			if (!seen.isEmpty())
			{
				seen.clear();
			}

			return;
		}

		FightTick tick = now;
		tick.tick = client.getTickCount();
		tick.praying = isBossPraying();
		tick.boss = boss == null ? 0 : boss.getId();
		tick.bossHitpoints = client.getVarbitValue(VarbitID.HPBAR_HUD_BASEHP);
		tick.experience += client.getSkillExperience(Skill.HITPOINTS) - experience;

		int weapon = items.equipped(EquipmentInventorySlot.WEAPON);

		// A spec is the one thing that lowers the energy.
		if (client.getVarpValue(VarPlayerID.SA_ENERGY) < specEnergy)
		{
			tick.spec = SpecWeapon.named(items.name(weapon));
		}

		if (tick.swing != null)
		{
			readSwing(tick.swing, weapon);
		}

		tick.healed = rise(Math.max(0, hitpoints - taken), Skill.HITPOINTS,
			hitpointsRegenerationPeriod(), healed);
		tick.restored = rise(prayer, Skill.PRAYER, prayerRegenerationPeriod(), restored + refilled());
		nextTick();

		if (config.debugLogging() && log.isDebugEnabled())
		{
			log.debug("Fight at tick {}: {}", tick.tick, gson.toJson(tick));
		}

		tracker.next(tick);
	}

	/**
	 * What the Falador shield gave back: all that was missing, less a point that may have drained on
	 * the same tick. A click that did nothing, its uses for the day gone, is told by prayer that
	 * isn't full.
	 */
	private int refilled()
	{
		if (refillTicks == 0)
		{
			return 0;
		}

		refillTicks--;
		int level = client.getRealSkillLevel(Skill.PRAYER);
		int to = client.getBoostedSkillLevel(Skill.PRAYER);

		if (to <= prayer || to < level - 1)
		{
			return 0;
		}

		refillTicks = 0;
		return Math.max(0, level - prayer);
	}

	/** Starts on a new tick, from where everything stands now. */
	private void nextTick()
	{
		now = new FightTick();
		taken = 0;
		healed = 0;
		restored = 0;
		hitpoints = client.getBoostedSkillLevel(Skill.HITPOINTS);
		prayer = client.getBoostedSkillLevel(Skill.PRAYER);
		experience = client.getSkillExperience(Skill.HITPOINTS);
		specEnergy = client.getVarpValue(VarPlayerID.SA_ENERGY);

		int cycle = client.getGameCycle();
		seen.removeIf(projectile -> projectile.getEndCycle() < cycle);
	}

	private void readSwing(FightTick.Swing swing, int weapon)
	{
		Actor player = client.getLocalPlayer();
		Actor target = player == null ? null : player.getInteracting();

		if (target instanceof NPC)
		{
			swing.target = ((NPC) target).getIndex();
			swing.npc = ((NPC) target).getId();
		}

		swing.item = weapon;

		if (items.isMeleeWeapon(weapon))
		{
			swing.weapon = PunishWeapon.named(items.name(weapon));
			swing.bonus = PunishWeapon.bonus(items.strengthBonus());
		}
	}

	private FightTick.Rise rise(int from, Skill skill, int period, int known)
	{
		int to = client.getBoostedSkillLevel(skill);

		if (to <= from)
		{
			return null;
		}

		FightTick.Rise rise = new FightTick.Rise();
		rise.from = from;
		rise.to = to;
		rise.level = client.getRealSkillLevel(skill);
		rise.period = period;
		rise.known = known;
		return rise;
	}

	/** The only overhead the boss uses is the one a punish answers, so any icon will do. */
	private boolean isBossPraying()
	{
		int[] overheads = boss == null ? null : boss.getOverheadArchiveIds();

		if (overheads != null)
		{
			for (int overhead : overheads)
			{
				if (overhead >= 0)
				{
					return true;
				}
			}
		}

		return false;
	}

	/** 0 while no prayer regeneration dose is in effect. */
	private int prayerRegenerationPeriod()
	{
		return client.getVarbitValue(VarbitID.PRAYER_REGENERATION_POTION_TIMER) > 0
			? PRAYER_REGEN_PERIOD : 0;
	}

	/** Rapid Heal or a hitpoints or max cape doubles the rate; a regen bracelet doubles it again. */
	private int hitpointsRegenerationPeriod()
	{
		int cape = items.equipped(EquipmentInventorySlot.CAPE);
		String name = items.name(cape);
		boolean doubled = client.getVarbitValue(VarbitID.PRAYER_RAPIDHEAL) == 1
			|| cape == ItemID.SKILLCAPE_HITPOINTS || cape == ItemID.SKILLCAPE_HITPOINTS_TRIMMED
			|| name != null && name.toLowerCase().contains("max cape");
		boolean bracelet = items.equipped(EquipmentInventorySlot.GLOVES)
			== ItemID.JEWL_BRACELET_REGEN;

		return HITPOINTS_REGEN_PERIOD / (doubled ? 2 : 1) / (bracelet ? 2 : 1);
	}
}
