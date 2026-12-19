package com.gearbox;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.function.BooleanSupplier;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/** The shop restock clock: shown while a shop is open, local only, it sends nothing. */
class ShopClockOverlay extends OverlayPanel
{
	private final Client client;
	private final BooleanSupplier enabled;
	final ShopClock clock = new ShopClock();

	ShopClockOverlay(Plugin plugin, Client client, BooleanSupplier enabled)
	{
		super(plugin);
		this.client = client;
		this.enabled = enabled;
		setPosition(OverlayPosition.TOP_CENTER);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		panelComponent.setPreferredSize(new Dimension(170, 0));
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.SHOPMAIN && enabled.getAsBoolean())
		{
			clock.opened();
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.SHOPMAIN)
		{
			clock.closed();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (!clock.isOpen() || event.getItemContainer() == null)
		{
			return;
		}
		int id = event.getContainerId();
		int tick = client.getTickCount();
		if (id == InventoryID.INV)
		{
			clock.inventoryChanged(tick);
		}
		else if (id != InventoryID.WORN)
		{
			clock.containerChanged(id, ItemReader.read(event.getItemContainer().getItems(), item -> false), tick);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (clock.isOpen())
		{
			clock.tick(client.getTickCount());
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.HOPPING || event.getGameState() == GameState.LOGIN_SCREEN)
		{
			clock.clear();
		}
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!enabled.getAsBoolean() || !clock.isOpen())
		{
			return null;
		}
		panelComponent.getChildren().add(TitleComponent.builder().text("Shop restock").build());
		int[] next = clock.next(client.getTickCount());
		if (next == null)
		{
			panelComponent.getChildren().add(LineComponent.builder().left("Learning the restock time")
				.right(clock.changesSeen() + " seen").build());
		}
		else
		{
			panelComponent.getChildren().add(LineComponent.builder().left("Next stock change")
				.right(ShopClock.text(next[0])).build());
			panelComponent.getChildren().add(LineComponent.builder().left("Every").right(ShopClock.text(next[1])).build());
		}
		return super.render(graphics);
	}
}
