package com.rescanta.doommetrics;

import java.util.HashMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Skill;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.game.ItemEquipmentStats;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.plugins.itemstats.Effect;
import net.runelite.client.plugins.itemstats.ItemStatChangesService;
import net.runelite.client.plugins.itemstats.StatChange;
import net.runelite.client.plugins.itemstats.StatsChanges;
import net.runelite.client.plugins.itemstats.stats.Stats;

/** Item lookups for the combat counters. Client thread only. */
class GameItems
{
	private final Client client;
	private final ItemManager itemManager;
	private final ItemStatChangesService itemEffects;

	@Inject
	GameItems(Client client, ItemManager itemManager, ItemStatChangesService itemEffects)
	{
		this.client = client;
		this.itemManager = itemManager;
		this.itemEffects = itemEffects;
	}

	/** An item's name from the cache, or null when there is nothing to name. */
	String name(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}

		ItemComposition item = itemManager.getItemComposition(itemId);
		return item == null ? null : item.getName();
	}

	/** What eating or drinking an item gives of a skill's points, with room for all of it. */
	int gives(int itemId, Skill skill)
	{
		Effect effect = itemEffects.getItemStatChanges(itemId);
		int gives = 0;

		if (effect != null)
		{
			StatsChanges changes = effect.calculate(client);

			if (changes != null && changes.getStatChanges() != null)
			{
				for (StatChange change : changes.getStatChanges())
				{
					if (change != null
						&& change.getStat() == (skill == Skill.PRAYER ? Stats.PRAYER : Stats.HITPOINTS))
					{
						gives += Math.max(0, change.getTheoretical());
					}
				}
			}
		}

		return gives;
	}

	/** How many of each item the inventory holds, by id; null when it can't be read. */
	Map<Integer, Integer> carried()
	{
		return count(client.getItemContainer(InventoryID.INV));
	}

	static Map<Integer, Integer> count(ItemContainer container)
	{
		if (container == null)
		{
			return null;
		}

		Map<Integer, Integer> counts = new HashMap<>();

		for (Item item : container.getItems())
		{
			if (item != null && item.getId() > 0 && item.getQuantity() > 0)
			{
				counts.merge(item.getId(), item.getQuantity(), Integer::sum);
			}
		}

		return counts;
	}

	/** The item id worn in {@code slot}, or 0 when the slot is empty or unreadable. */
	int equipped(EquipmentInventorySlot slot)
	{
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);

		if (worn == null)
		{
			return 0;
		}

		Item item = worn.getItem(slot.getSlotIdx());
		return item == null ? 0 : item.getId();
	}

	/** Whether a weapon's bonuses say melee - see {@link PunishWeapon#isMelee}. */
	boolean isMeleeWeapon(int itemId)
	{
		ItemEquipmentStats bonuses = bonuses(itemId);

		return bonuses != null && PunishWeapon.isMelee(bonuses.getAstab(), bonuses.getAslash(),
			bonuses.getAcrush(), bonuses.getArange(), bonuses.getAmagic());
	}

	/** The melee strength bonus of everything worn, as the equipment screen adds it up. */
	int strengthBonus()
	{
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);
		int strength = 0;

		if (worn != null)
		{
			for (Item item : worn.getItems())
			{
				if (item == null)
				{
					continue;
				}

				ItemEquipmentStats bonuses = bonuses(item.getId());
				strength += bonuses == null ? 0 : bonuses.getStr();
			}
		}

		return strength;
	}

	private ItemEquipmentStats bonuses(int itemId)
	{
		ItemStats stats = itemId <= 0 ? null : itemManager.getItemStats(itemId);
		return stats == null ? null : stats.getEquipment();
	}
}
