package com.gearbox;

import java.util.List;
import java.util.Map;
import net.runelite.api.Item;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SnapshotPartsTest
{
	private static final int PLACEHOLDER = 20000;

	@Test
	public void readsRealItemsAndSkipsPlaceholdersAndEmptySlots()
	{
		Item[] contents = {new Item(4151, 1), null, new Item(-1, 0), new Item(PLACEHOLDER, 0),
			new Item(PLACEHOLDER, 1), new Item(ItemID.COINS, 500)};
		int[][] items = ItemReader.read(contents, id -> id == PLACEHOLDER);
		assertEquals(2, items.length);
		assertArrayEquals(new int[]{4151, 1}, items[0]);
		assertArrayEquals(new int[]{ItemID.COINS, 500}, items[1]);
	}

	@Test
	public void valuesCoinsAndPlatinumAtFaceValue()
	{
		int[][] items = {{ItemID.COINS, 500}, {ItemID.PLATINUM, 2}, {4151, 3}};
		assertEquals(500 + 2000 + 3 * 1_500_000L, ContainerValue.of(items, id -> 1_500_000L));
	}

	@Test
	public void bankBlockCountsItsStacks()
	{
		int[][] items = {{4151, 1}, {ItemID.COINS, 10}};
		Map<String, Object> bank = SnapshotBuilder.storeBlock(items, id -> 0L, 1_700_000_000_123L, true);
		assertEquals(2, ((List<?>) bank.get("items")).size());
		assertEquals(2, bank.get("item_stacks"));
		assertEquals(1_700_000_000L, bank.get("observed_at"));
		assertEquals(10L, bank.get("value_gp"));
	}

	@Test
	public void tracksOnlyStoresItSends()
	{
		assertTrue(SnapshotBuilder.tracked(InventoryID.BANK));
		assertTrue(SnapshotBuilder.tracked(InventoryID.SEED_VAULT));
		assertFalse(SnapshotBuilder.tracked(InventoryID.INV_GROUP_TEMP));
	}

	@Test
	public void namesAccountTypes()
	{
		assertEquals("NORMAL", SnapshotBuilder.accountTypeName(0));
		assertEquals("GROUP_IRONMAN", SnapshotBuilder.accountTypeName(4));
		assertEquals("UNKNOWN_9", SnapshotBuilder.accountTypeName(9));
	}
}
