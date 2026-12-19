package com.gearbox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.Item;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SnapshotPartsTest
{
	private static final int PLACEHOLDER = 20000;

	@Test
	public void wornItemSkipsPlaceholdersAndEmptySlots()
	{
		assertTrue(ItemReader.isValid(new Item(4151, 1), id -> id == PLACEHOLDER));
		assertFalse(ItemReader.isValid(null, id -> id == PLACEHOLDER));
		assertFalse(ItemReader.isValid(new Item(-1, 0), id -> id == PLACEHOLDER));
		assertFalse(ItemReader.isValid(new Item(PLACEHOLDER, 1), id -> id == PLACEHOLDER));
	}

	@Test
	public void namesAccountTypes()
	{
		assertEquals("NORMAL", SnapshotBuilder.accountTypeName(0));
		assertEquals("GROUP_IRONMAN", SnapshotBuilder.accountTypeName(4));
		assertEquals("UNKNOWN_9", SnapshotBuilder.accountTypeName(9));
	}

	@Test
	public void uploadReportsTheBuildVersion() throws Exception
	{
		String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), StandardCharsets.UTF_8);
		Matcher m = Pattern.compile("(?m)^version = '([^']+)'").matcher(gradle);
		assertTrue(m.find());
		assertEquals(m.group(1), SnapshotBuilder.PLUGIN_VERSION);
	}
}
