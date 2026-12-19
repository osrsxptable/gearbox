package com.gearbox;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(GearboxConfig.GROUP)
public interface GearboxConfig extends Config
{
	String GROUP = "gearbox";
	String SYNC_LINK = "syncLink";

	@ConfigItem(
		keyName = SYNC_LINK,
		name = "Sync link",
		secret = true,
		description = "Paste an https link to turn sync on; clear it to stop. While set, this plugin sends a snapshot "
			+ "of your own account to that address, a 3rd-party server not controlled or verified by the RuneLite "
			+ "developers: display name, account type and game mode, a hash of your account id, skills and XP, quests, "
			+ "diaries, combat achievements, your slayer task, the collection log slots you have opened and your "
			+ "worn gear. It sends when you press Sync now in the Gearbox side panel (at most once a minute) and "
			+ "at most once an hour while you play, only if something changed, and never in the Wilderness or on PvP worlds. "
			+ "Your IP address reaches that server with every upload."
	)
	default String syncLink()
	{
		return "";
	}
}
