package com.gearbox;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** The "Sync status" box: local only, it draws what the plugin already knows and sends nothing. */
class SyncStatusOverlay extends OverlayPanel
{
	private static final Color HINT = new Color(255, 220, 90);

	private final SyncStatus status;
	private final BooleanSupplier shown;
	private final Supplier<String> footer;

	SyncStatusOverlay(Plugin plugin, SyncStatus status, BooleanSupplier shown, Supplier<String> footer)
	{
		super(plugin);
		this.status = status;
		this.shown = shown;
		this.footer = footer;
		setPosition(OverlayPosition.TOP_LEFT);
		panelComponent.setPreferredSize(new Dimension(190, 0));
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!shown.getAsBoolean())
		{
			return null;
		}
		panelComponent.getChildren().add(TitleComponent.builder().text("Gearbox sync").build());
		for (String[] row : status.rows())
		{
			Color c = SyncStatus.READ.equals(row[1]) ? Color.GREEN : SyncStatus.MISSING.equals(row[1]) ? Color.RED : Color.LIGHT_GRAY;
			panelComponent.getChildren().add(LineComponent.builder().left(row[0]).right(row[1]).rightColor(c).build());
		}
		String next = status.nextStep();
		if (next != null)
		{
			panelComponent.getChildren().add(LineComponent.builder().left(next).leftColor(HINT).build());
		}
		panelComponent.getChildren().add(LineComponent.builder().left(footer.get()).build());
		return super.render(graphics);
	}
}
