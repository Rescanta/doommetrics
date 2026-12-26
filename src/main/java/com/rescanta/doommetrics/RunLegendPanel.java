package com.rescanta.doommetrics;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;

/**
 * The chart's legend, which is also its table of figures: the whole run, or the hovered delve.
 * Clicking a row toggles its line; hovering brings it forward.
 */
class RunLegendPanel extends CounterList<RunLegendPanel.LineRow>
{
	/** The swatch beside each name, and the gap splitting a dashed line's in two. */
	private static final int SWATCH = 9;
	private static final int DASH_GAP = 3;

	/** How much of a switched-off counter's icon is drawn, as its name is drawn in grey. */
	private static final float OFF_ALPHA = 0.35f;

	private final JLabel heading = PanelStyle.caption("This run", SwingConstants.RIGHT);
	private final JPanel top = new JPanel(new BorderLayout());

	/** Lines clicked off, and lines clicked on while they were still at 0. */
	private final Set<CombatSeries> clickedOff = new HashSet<>();
	private final Set<CombatSeries> clickedOn = new HashSet<>();

	/** Lines off the chart, clicked off or empty, as the chart was last told. */
	private Set<CombatSeries> hidden = new HashSet<>();

	/** Whether the column has changed since the click in hand began - see {@link #stray}. */
	private boolean shifted;

	/** The line the chart was last told to bring forward, or null for none. */
	private CombatSeries emphasised;

	/** Whether the counters are folded into their headings - see {@link #setGrouped}. */
	private boolean grouped;

	private RunDetail detail = RunDetail.empty();

	/** The delve being read out, or 0 for the whole run. */
	private int delve;

	private Consumer<Set<CombatSeries>> onHiddenChanged = set ->
	{
	};

	private Consumer<CombatSeries> onEmphasis = metric ->
	{
	};

	RunLegendPanel()
	{
		super(PanelStyle.BACKGROUND);
		top.setBackground(PanelStyle.BACKGROUND);
		top.setBorder(new EmptyBorder(0, 5, 3, 5));
		top.add(heading, BorderLayout.EAST);

		List<CombatSeries> lines = new ArrayList<>(CombatMetric.DISPLAYED);
		lines.addAll(Arrays.asList(CombatMetric.Group.values()));
		build(lines);
		layOut();
		setHideEmpty(true);
	}

	@Override
	LineRow row(CombatSeries line)
	{
		return new LineRow(line);
	}

	/** @param onHiddenChanged handed the lines switched off, whenever that set changes */
	void setToggleListener(Consumer<Set<CombatSeries>> onHiddenChanged)
	{
		this.onHiddenChanged = onHiddenChanged;
		onHiddenChanged.accept(new HashSet<>(hidden));
	}

	/** @param onEmphasis handed the line being pointed at, or null when none is */
	void setEmphasisListener(Consumer<CombatSeries> onEmphasis)
	{
		this.onEmphasis = onEmphasis;
	}

	@Override
	void layOut()
	{
		Component[] before = getComponents();
		super.layOut();
		add(top, 0);
		shifted |= !Arrays.equals(before, getComponents());

		// A row taken down under the pointer is sent no mouseExited, so its line would stay forward.
		if (emphasised != null && rowOf(emphasised).getParent() != this)
		{
			emphasise(null);
		}
	}

	/**
	 * Whether a press is the tail of a double-click whose first press moved the rows, and so has
	 * landed on whichever row slid under the still pointer rather than on one the reader aimed at.
	 */
	private boolean stray(MouseEvent event)
	{
		if (event.getClickCount() <= 1)
		{
			shifted = false;
		}

		return shifted;
	}

	/** Tells the chart which line to bring forward, or null for none. */
	private void emphasise(CombatSeries line)
	{
		emphasised = line;
		onEmphasis.accept(line);
	}

	@Override
	boolean isGrouped()
	{
		return grouped;
	}

	void setGrouped(boolean grouped)
	{
		if (this.grouped != grouped)
		{
			this.grouped = grouped;
			layOut();
			refresh();
		}
	}

	void setDetail(RunDetail detail)
	{
		this.detail = detail;
		this.delve = 0;
		refresh();
	}

	/** @param delve the delve to read out, or 0 for the run as a whole */
	void setDelve(int delve)
	{
		if (this.delve != delve)
		{
			this.delve = delve;
			refresh();
		}
	}

	@Override
	void refresh()
	{
		updateHidden();

		List<CombatSeries> lines = CombatSeries.drawn(grouped);
		CombatTotals totals = totals();
		long[] largest = largest(lines.stream().filter(line -> !hidden.contains(line))
			.collect(Collectors.toList()), totals);

		for (CombatSeries line : lines)
		{
			rowOf(line).set(line.amount(totals), largest[line.unit().ordinal()],
				hidden.contains(line));
		}

		headings().forEach(each -> each.set(totals));

		RunDetail.Delve at = delve > 0 ? detail.at(delve) : null;
		heading.setText(delve <= 0 ? "This run"
			: at != null && !at.watched ? "Delve " + delve + " - not tracked" : "Delve " + delve);
	}

	/**
	 * Lines are off when clicked off, or when the run counted nothing on them and they weren't
	 * clicked back on. Tells the chart when that changes.
	 */
	private void updateHidden()
	{
		CombatTotals run = detail.totals();
		Set<CombatSeries> off = new HashSet<>();
		Set<CombatSeries> empty = new HashSet<>();

		for (CombatSeries line : CombatSeries.drawn(grouped))
		{
			// Asked of the run rather than the delve being read, so hovering moves no rows.
			if (hidesEmpty() && line.amount(run) <= 0 && !clickedOn.contains(line))
			{
				empty.add(line);
				off.add(line);
			}
			else if (clickedOff.contains(line))
			{
				off.add(line);
			}
		}

		if (!off.equals(hidden))
		{
			hidden = off;
			onHiddenChanged.accept(new HashSet<>(off));
		}

		setEmpty(empty);
	}

	/** What the column is reading: one delve's figures, or the run's. */
	private CombatTotals totals()
	{
		if (delve <= 0)
		{
			return detail.totals();
		}

		RunDetail.Delve at = detail.at(delve);
		return at == null ? new CombatTotals() : at.combat;
	}

	void toggle(CombatSeries line)
	{
		boolean on = hidden.contains(line);
		(on ? clickedOff : clickedOn).remove(line);
		(on ? clickedOn : clickedOff).add(line);
		refresh();

		// The clicked row is the hovered one, so its emphasis follows the toggle.
		emphasise(hidden.contains(line) ? null : line);
	}

	/** A line: its swatch, then its name and figure over a meter in the line's colour. */
	final class LineRow extends CounterList.Row
	{
		private boolean off;
		private BufferedImage icon;

		private LineRow(CombatSeries line)
		{
			super(line, line.seriesColor(), 4);
			name.setBorder(new EmptyBorder(3, 3, 3, 0));
			setBorder(new EmptyBorder(0, 5, 0, 0));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			add(new Swatch(), BorderLayout.WEST);

			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent event)
				{
					if (!stray(event))
					{
						toggle(line);
					}
				}

				@Override
				public void mouseEntered(MouseEvent event)
				{
					emphasise(off ? null : line);
				}

				@Override
				public void mouseExited(MouseEvent event)
				{
					emphasise(null);
				}
			});
		}

		private void set(long amount, long largest, boolean off)
		{
			if (this.off != off)
			{
				this.off = off;
				setIcon(icon);
			}

			setAmount(amount, off ? 0 : largest,
				off ? ColorScheme.LIGHT_GRAY_COLOR : ColorScheme.TEXT_COLOR);
			name.setForeground(off ? ColorScheme.MEDIUM_GRAY_COLOR : ColorScheme.TEXT_COLOR);

			// A heading's row, which has no counters under it, says which ones it adds up.
			List<String> from = line.sources();
			setToolTipText("<html>" + line.label() + "<br>" + (off
				? "Click to show this line on the chart"
				: DoomFormat.count(amount) + " " + line.unit().description()
					+ " - click to hide this line")
				+ (from.isEmpty() ? "" : "<br><br>Counted from:<br>" + String.join("<br>", from))
				+ "</html>");
		}

		/** Faded while the line is off, as its name is. */
		@Override
		void setIcon(BufferedImage icon)
		{
			this.icon = icon;
			super.setIcon(icon == null || !off ? icon : IconArt.fade(icon, OFF_ALPHA));
		}

		/** Filled while the line is on the chart, hollow once it is off; split for a dashed line. */
		private final class Swatch extends JPanel
		{
			private Swatch()
			{
				setOpaque(false);
				setPreferredSize(new Dimension(SWATCH, SWATCH));
			}

			@Override
			protected void paintComponent(Graphics g)
			{
				int y = (getHeight() - SWATCH) / 2;
				g.setColor(line.seriesColor());

				if (off)
				{
					g.drawRect(0, y, SWATCH - 1, SWATCH - 1);
				}
				else if (line.dashed())
				{
					int half = (SWATCH - DASH_GAP) / 2;
					g.fillRect(0, y, half, SWATCH);
					g.fillRect(SWATCH - half, y, half, SWATCH);
				}
				else
				{
					g.fillRect(0, y, SWATCH, SWATCH);
				}
			}
		}
	}
}
