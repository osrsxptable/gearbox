package com.gearbox;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.PluginPanel;

/** The side panel: a "Sync now" button and a few status lines. */
class SyncPanel extends PluginPanel
{
	private final JLabel message = new JLabel();
	private final JLabel next = new JLabel();
	private final JLabel last = new JLabel();
	private final JLabel auto = new JLabel();

	SyncPanel(Runnable syncNow)
	{
		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(10, 10, 10, 10));
		JPanel box = new JPanel(new GridLayout(0, 1, 0, 6));
		JButton button = new JButton("Sync now");
		button.addActionListener(e -> syncNow.run());
		box.add(new JLabel(wrap("Sends a snapshot of your account to your Sync link.")));
		box.add(button);
		box.add(message);
		box.add(last);
		box.add(auto);
		box.add(next);
		add(box, BorderLayout.NORTH);
	}

	/** Safe from any thread. A null line is left blank. */
	void show(String messageText, String lastText, String autoText, String nextText)
	{
		SwingUtilities.invokeLater(() ->
		{
			message.setText(wrap(messageText));
			last.setText(wrap(lastText));
			auto.setText(wrap(autoText));
			next.setText(wrap(nextText));
		});
	}

	private static String wrap(String s)
	{
		return s == null ? "" : "<html>" + s.replace("&", "&amp;").replace("<", "&lt;") + "</html>";
	}
}
