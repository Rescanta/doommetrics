package com.rescanta.doommetrics;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import net.runelite.client.ui.ColorScheme;

/**
 * The delve and the clock, large, at the head of a run. Shared by the side panel and the detail
 * window. Swing thread only.
 */
class RunHeader extends JPanel
{
	private final JLabel[] captions = new JLabel[DoomMetricsPanel.Live.HERO_ROWS];
	private final JLabel[] values = new JLabel[DoomMetricsPanel.Live.HERO_ROWS];

	/** @param clockAlignment on the right its digits stay put as it grows */
	RunHeader(int gap, int clockAlignment)
	{
		super(new GridLayout(1, 2, gap, 0));
		setOpaque(false);

		for (int i = 0; i < values.length; i++)
		{
			int alignment = i == 0 ? SwingConstants.LEFT : clockAlignment;
			captions[i] = PanelStyle.caption("", alignment);
			values[i] = PanelStyle.hero("-", alignment);

			JPanel cell = new JPanel(new BorderLayout());
			cell.setOpaque(false);
			cell.add(captions[i], BorderLayout.NORTH);
			cell.add(values[i], BorderLayout.CENTER);
			add(cell);
		}
	}

	/** @param live the run on show, or null for none */
	void show(DoomMetricsPanel.Live live)
	{
		for (int i = 0; i < values.length; i++)
		{
			captions[i].setText(live != null ? live.labels[i] : i == 0 ? "Delve" : "Time");
			values[i].setText(live == null ? "-" : live.values[i]);
		}

		// A death is the one outcome coloured, and a stopped clock is dimmed so a run walked out of
		// ten minutes ago is not read as one still going.
		values[0].setForeground(live == null ? DoomColors.DIMMED
			: live.died ? ColorScheme.PROGRESS_ERROR_COLOR : DoomColors.PLAIN);
		values[1].setForeground(live == null || live.finished ? DoomColors.DIMMED : DoomColors.PLAIN);
	}
}
