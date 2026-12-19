package com.gearbox;

import java.util.LinkedHashMap;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.gameval.VarbitID;

/** Prayer unlocks that change gear choices and DPS, and the current spellbook. Client thread only. */
final class AccountUnlocks
{
	static final Object[] PRAYER_FLAGS = {
		"rigour", VarbitID.PRAYER_RIGOUR_UNLOCKED,
		"augury", VarbitID.PRAYER_AUGURY_UNLOCKED,
		"preserve", VarbitID.PRAYER_PRESERVE_UNLOCKED,
		"deadeye", VarbitID.PRAYER_DEADEYE_UNLOCKED,
		"mystic_vigour", VarbitID.PRAYER_MYSTIC_VIGOUR_UNLOCKED,
	};
	/** King's Ransom Knight Waves training: all eight knights beaten opens Chivalry and Piety. */
	static final int KNIGHT_WAVES_DONE = 8;
	static final String[] SPELLBOOKS = {"standard", "ancient", "lunar", "arceuus"};

	private AccountUnlocks()
	{
	}

	static Map<String, Object> read(Client client)
	{
		Map<String, Object> prayers = new LinkedHashMap<>();
		for (int i = 0; i < PRAYER_FLAGS.length; i += 2)
		{
			prayers.put((String) PRAYER_FLAGS[i], client.getVarbitValue((int) PRAYER_FLAGS[i + 1]) == 1);
		}
		int waves = client.getVarbitValue(VarbitID.KR_KNIGHTWAVES_STATE);
		prayers.put("chivalry_piety", waves >= KNIGHT_WAVES_DONE);

		Map<String, Object> block = new LinkedHashMap<>();
		block.put("prayers", prayers);
		block.put("knight_waves_raw", waves);
		int book = client.getVarbitValue(VarbitID.SPELLBOOK);
		block.put("spellbook", spellbook(book));
		block.put("spellbook_raw", book);
		return block;
	}

	static String spellbook(int raw)
	{
		return raw >= 0 && raw < SPELLBOOKS.length ? SPELLBOOKS[raw] : "unknown";
	}
}
