package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.google.inject.Guice;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Skill;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.game.ItemEquipmentStats;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.plugins.itemstats.ItemStatChanges;
import org.junit.Test;

/** The item lookups, with RuneLite's own table of what food and potions give. */
public class GameItemsTest
{
	private final Client client = mock(Client.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final GameItems items = new GameItems(client, itemManager,
		Guice.createInjector().getInstance(ItemStatChanges.class)::get);

	private void wear(int... itemIds)
	{
		ItemContainer worn = mock(ItemContainer.class);
		Item[] all = new Item[itemIds.length];

		for (int i = 0; i < itemIds.length; i++)
		{
			all[i] = new Item(itemIds[i], 1);
			when(worn.getItem(i)).thenReturn(all[i]);
		}

		when(worn.getItems()).thenReturn(all);
		when(client.getItemContainer(InventoryID.WORN)).thenReturn(worn);
	}

	private void stats(int itemId, ItemEquipmentStats.ItemEquipmentStatsBuilder stats)
	{
		when(itemManager.getItemStats(itemId)).thenReturn(new ItemStats(true, 0, 0, stats.build()));
	}

	/** At full hitpoints as well: what there was no room for is worked out elsewhere. */
	@Test
	public void foodAndPotionsGiveWhatTheyWould()
	{
		when(client.getRealSkillLevel(Skill.HITPOINTS)).thenReturn(99);
		when(client.getBoostedSkillLevel(Skill.HITPOINTS)).thenReturn(99);
		when(client.getRealSkillLevel(Skill.PRAYER)).thenReturn(99);
		when(client.getBoostedSkillLevel(Skill.PRAYER)).thenReturn(99);

		assertEquals(20, items.gives(ItemID.SHARK, Skill.HITPOINTS));
		assertEquals(0, items.gives(ItemID.SHARK, Skill.PRAYER));
		assertEquals(31, items.gives(ItemID._4DOSEPRAYERRESTORE, Skill.PRAYER));
		assertEquals(0, items.gives(ItemID._4DOSEPRAYERRESTORE, Skill.HITPOINTS));
		assertEquals(0, items.gives(ItemID.TWISTED_BOW, Skill.HITPOINTS));
	}

	@Test
	public void theStrengthBonusIsOfEverythingWorn()
	{
		stats(ItemID.SCYTHE_OF_VITUR, ItemEquipmentStats.builder().str(75).aslash(125));
		stats(ItemID.INFERNAL_CAPE, ItemEquipmentStats.builder().str(8));
		wear(ItemID.INFERNAL_CAPE, ItemID.SCYTHE_OF_VITUR, -1);

		assertEquals(83, items.strengthBonus());
		assertEquals(16, PunishWeapon.bonus(items.strengthBonus()));
		assertTrue(items.isMeleeWeapon(ItemID.SCYTHE_OF_VITUR));
		assertFalse(items.isMeleeWeapon(0));
	}

	@Test
	public void nullEquipmentSlotsAndNullStatChangesAreIgnored()
	{
		ItemContainer worn = mock(ItemContainer.class);
		when(worn.getItems()).thenReturn(new Item[]{null, new Item(ItemID.SCYTHE_OF_VITUR, 1)});
		when(client.getItemContainer(InventoryID.WORN)).thenReturn(worn);
		stats(ItemID.SCYTHE_OF_VITUR, ItemEquipmentStats.builder().str(75).aslash(125));

		assertEquals(75, items.strengthBonus());

		GameItems nullEffect = new GameItems(client, itemManager, id -> c -> null);
		assertEquals(0, nullEffect.gives(ItemID.SHARK, Skill.HITPOINTS));
	}

	@Test
	public void anEmptySlotHoldsNothing()
	{
		assertEquals(0, items.equipped(EquipmentInventorySlot.WEAPON));
		assertEquals(0, items.strengthBonus());
		assertNull(items.carried());
		assertNull(items.name(0));
	}
}
