package com.gearbox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.runelite.client.config.ConfigManager;

/** Reads other plugins' saved settings through RuneLite's ConfigManager, in memory; never a file. */
final class ConfigSettings implements AccountExtras.Settings
{
	private final ConfigManager configManager;
	private final GearboxConfig config;

	ConfigSettings(ConfigManager configManager, GearboxConfig config)
	{
		this.configManager = configManager;
		this.config = config;
	}

	@Override
	public String profile()
	{
		return configManager.getRSProfileKey();
	}

	@Override
	public List<String> profileKeys(String group)
	{
		String profile = profile();
		return profile == null ? Collections.emptyList() : configManager.getRSProfileConfigurationKeys(group, profile, "");
	}

	@Override
	public String profileValue(String group, String key)
	{
		String profile = profile();
		return profile == null ? null : configManager.getConfiguration(group, profile, key);
	}

	@Override
	public Map<String, String> setups()
	{
		Map<String, String> out = new LinkedHashMap<>();
		String prefix = SavedSetupsReader.GROUP + "." + SavedSetupsReader.PREFIX;
		List<String> keys = new ArrayList<>(configManager.getConfigurationKeys(prefix));
		Collections.sort(keys);
		for (String whole : keys)
		{
			String key = whole.substring(whole.indexOf('.') + 1);
			if (key.startsWith(SavedSetupsReader.PREFIX))
			{
				out.put(key, configManager.getConfiguration(SavedSetupsReader.GROUP, key));
			}
		}
		return out;
	}

	@Override
	public boolean sendSetups()
	{
		return config.sendSavedSetups();
	}
}
