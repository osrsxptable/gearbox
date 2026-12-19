package com.gearbox;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(GearboxConfig.GROUP)
public interface GearboxConfig extends Config
{
	String GROUP = "gearbox";
	String SYNC_LINK = "syncLink";
	String SEND_SETUPS = "sendSavedSetups";

	@ConfigItem(
		keyName = SYNC_LINK,
		name = "Sync link",
		secret = true,
		description = "Paste an https link to turn sync on; clear it to stop. While set, this plugin sends your account "
			+ "data to that address, a 3rd-party server not controlled or verified by the RuneLite developers: display "
			+ "name, account hash, account type and game mode, members-world flag, skills, total and combat level, quests "
			+ "and quest points, diary completion, combat achievement tasks, tiers and points, worn gear, inventory, rune "
			+ "pouch, quiver ammo, your open Grand Exchange offers, and bank, looting bag, seed vault and collection log "
			+ "once opened, with estimated item values. It also sends your unlocked prayers (Rigour, Augury, Preserve, "
			+ "Deadeye, Mystic Vigour, Chivalry and Piety) and spellbook, your slayer task, points, streak and slayer "
			+ "unlocks, the boss kill counts and personal bests the client already stores, your house "
			+ "costume room once opened, your Group Ironman group size and group storage once opened, and, if a "
			+ "storage-tracking plugin is installed, the STASH units, carried sacks and boxes, Tool Leprechaun, "
			+ "potion storage and death storage it has saved. It also sends your login and logout times with session length and "
			+ "XP gained, world hops, your finished Grand Exchange buys and sells with prices, loot from your kills, clues, "
			+ "raids and other activities, new boss kill counts, the items you lost when you died, items you drop and pick up, high and low "
			+ "alchemy casts with coins gained, shop buys and sells with prices, and your own side of player trades (what "
			+ "you gave and what your inventory gained). If you turn Screenshots on (off by default), it also sends a "
			+ "small picture of your game screen for deaths, big loot, level-ups and trades, with the chat hidden. It "
			+ "sends after login, when you close the bank, within about a minute of new events, at logout and when the "
			+ "client closes. Your IP address reaches that server with every upload."
	)
	default String syncLink()
	{
		return "";
	}
	@ConfigItem(
		keyName = "screenshots",
		name = "Screenshots",
		position = 1,
		description = "Off by default. When on, sends a small, scaled-down picture of your game screen to the Sync "
			+ "link's server for deaths, big loot, level-ups and trades (the second trade screen, once per trade). "
			+ "Pictures show what is on your screen, including other players and their names. The chat and private "
			+ "messages are hidden first. No picture is taken while the bank PIN keypad is open or more often than "
			+ "the hourly limit."
	)
	default boolean screenshots()
	{
		return false;
	}

	@Range(max = 6)
	@ConfigItem(
		keyName = "screenshotsPerHour",
		name = "Screenshots per hour",
		position = 2,
		description = "Most pictures sent in one hour (0 sends none). Never more than one a minute."
	)
	default int screenshotsPerHour()
	{
		return 4;
	}

	@ConfigItem(
		keyName = "screenshotLootValue",
		name = "Loot picture value",
		position = 3,
		description = "Loot worth at least this many coins gets a picture."
	)
	default int screenshotLootValue()
	{
		return 1_000_000;
	}

	@ConfigItem(
		keyName = SEND_SETUPS,
		name = "Send saved gear setups",
		position = 4,
		description = "Off by default. When on, also sends the gear setups you saved in a setup plugin, if installed "
			+ "(each setup's name, worn items, inventory, rune pouch, bolt pouch, quiver and spellbook; up to 50 "
			+ "setups) so the site can compare them with the best gear. Setup notes and colours are not sent."
	)
	default boolean sendSavedSetups()
	{
		return false;
	}

	@ConfigItem(
		keyName = "syncStatus",
		name = "Sync status box",
		position = 5,
		description = "Shows a small box with what has been read (bank, collection log, house costume room, group "
			+ "storage), the next thing to open and when the last upload went through. It only shows; it sends "
			+ "nothing."
	)
	default boolean syncStatus()
	{
		return true;
	}

	@ConfigItem(
		keyName = "shopRestockClock",
		name = "Shop restock clock",
		position = 6,
		description = "Off by default. While a shop is open, counts down to its next stock change, learned from the "
			+ "stock changes you see in that shop on this world. It only shows; it sends nothing."
	)
	default boolean shopRestockClock()
	{
		return false;
	}
}
