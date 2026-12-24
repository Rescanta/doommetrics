package com.rescanta.doommetrics;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;

/**
 * The counters as a column: a heading per unit that folds its rows away, and a row per counter with
 * a meter behind it. Counters at 0 can be left out, with a link under the column to show them.
 * Swing thread only.
 */
abstract class CounterList<R extends CounterList.Row> extends JPanel
{
	/** Every row and heading, built once and only retexted. */
	private final Map<CombatSeries, R> rows = new HashMap<>();
	private final Map<CombatMetric.Group, GroupHeading> headings =
		new EnumMap<>(CombatMetric.Group.class);

	/** The headings whose rows are folded away. */
	private final Set<CombatMetric.Group> folded = EnumSet.noneOf(CombatMetric.Group.class);

	private Consumer<Set<CombatMetric.Group>> onFoldChanged = groups ->
	{
	};

	/** Whether counters at 0 are left out - the overlay's Hide counters at 0. */
	private boolean hideEmpty;

	/** Whether the reader has asked for every row despite {@link #hideEmpty}. */
	private boolean showingAll;

	/** The rows left out for want of anything counted. */
	private final Set<CombatSeries> empty = new HashSet<>();

	private final JLabel showAll = PanelStyle.link(() -> setShowingAll(!showingAll));

	CounterList(Color background)
	{
		super(new DynamicGridLayout(0, 1, 0, 1));
		setBackground(background);
	}

	/** Builds what the column is made of. Called once, before anything is shown. */
	final void build(Collection<? extends CombatSeries> lines)
	{
		for (CombatMetric.Group group : CombatMetric.Group.values())
		{
			GroupHeading heading = new GroupHeading(group);
			heading.foldable(() -> toggleFold(group));
			headings.put(group, heading);
		}

		lines.forEach(line -> rows.put(line, row(line)));
	}

	abstract R row(CombatSeries line);

	/** Redraws every figure, and lays the column out again if it needs to be. */
	abstract void refresh();

	/** Whether there is a row per heading in place of the headings and their counters. */
	boolean isGrouped()
	{
		return false;
	}

	R rowOf(CombatSeries line)
	{
		return rows.get(line);
	}

	Collection<GroupHeading> headings()
	{
		return headings.values();
	}

	boolean hidesEmpty()
	{
		return hideEmpty;
	}

	/** Lays the column out again if other rows than before are at 0. */
	final void setEmpty(Set<CombatSeries> nowEmpty)
	{
		if (!nowEmpty.equals(empty))
		{
			empty.clear();
			empty.addAll(nowEmpty);
			layOut();
		}
	}

	/** Rows are removed rather than hidden, since the grid leaves a gap for a hidden component. */
	void layOut()
	{
		removeAll();

		int left = 0;
		int striped = 0;

		for (CombatMetric.Group group : CombatMetric.Group.values())
		{
			if (!isGrouped())
			{
				GroupHeading heading = headings.get(group);
				heading.setFolded(folded.contains(group));
				add(heading);

				// Restarted under each heading, so the stripes read as a block per group.
				striped = 0;
			}

			for (CombatSeries line : linesUnder(group))
			{
				if (empty.contains(line))
				{
					left++;

					if (!showingAll)
					{
						continue;
					}
				}

				Row row = rows.get(line);
				row.setStripe(striped++ % 2 == 0 ? PanelStyle.CARD : PanelStyle.STRIPE);
				add(row);
			}
		}

		if (left > 0)
		{
			showAll.setText(showingAll ? "Hide counters at 0" : "Show all (" + left + " at 0)");
			add(showAll);
		}

		revalidate();
		repaint();
	}

	private List<CombatSeries> linesUnder(CombatMetric.Group group)
	{
		if (isGrouped())
		{
			return Collections.singletonList(group);
		}

		List<CombatSeries> lines = new ArrayList<>();

		if (!folded.contains(group))
		{
			group.metrics().stream().filter(CombatMetric::displayed).forEach(lines::add);
		}

		return lines;
	}

	/** @param hideEmpty whether counters at 0 are left out; the link under the column shows them */
	void setHideEmpty(boolean hideEmpty)
	{
		if (this.hideEmpty != hideEmpty)
		{
			this.hideEmpty = hideEmpty;
			refresh();
		}
	}

	/** Every row despite {@link #setHideEmpty}, or back to leaving the ones at 0 out. */
	void setShowingAll(boolean showingAll)
	{
		this.showingAll = showingAll;
		layOut();
	}

	/** The headings to fold, as last left. Tells no listener. */
	void setFolded(Set<CombatMetric.Group> groups)
	{
		folded.clear();
		folded.addAll(groups);
		layOut();
	}

	/** @param onFoldChanged handed the headings folded down, whenever a click changes them */
	void setFoldListener(Consumer<Set<CombatMetric.Group>> onFoldChanged)
	{
		this.onFoldChanged = onFoldChanged;
	}

	/** Folds a heading's rows away, or brings them back. */
	void toggleFold(CombatMetric.Group group)
	{
		if (!folded.remove(group))
		{
			folded.add(group);
		}

		layOut();
		onFoldChanged.accept(EnumSet.copyOf(folded));
	}

	void setIcons(Icons icons)
	{
		rows.values().forEach(row -> row.setIcon(row.line.icon(icons)));
		headings.values().forEach(heading -> heading.setIcons(icons));
	}

	/** One counter: its name, its figure, and a painted meter behind both. */
	abstract static class Row extends JPanel
	{
		final CombatSeries line;
		final JLabel name;
		final JLabel value = PanelStyle.body("0", SwingConstants.RIGHT);

		private final Color meter;
		private Color stripe = PanelStyle.CARD;

		/** How much of the row the meter fills, up to {@link PanelStyle#METER_WIDTH}. */
		private double fill;

		/** The picture the name was last drawn with, so one that has not changed is left alone. */
		private BufferedImage shownIcon;

		Row(CombatSeries line, Color meter, int gap)
		{
			super(new BorderLayout(gap, 0));
			this.line = line;
			this.meter = PanelStyle.meterFill(meter);
			this.name = PanelStyle.body(line.label(), SwingConstants.LEFT);
			value.setBorder(PanelStyle.CELL_PADDING);

			// A narrow row squeezes the name rather than clipping the figure.
			add(name, BorderLayout.CENTER);
			add(value, BorderLayout.EAST);
		}

		/** Its place in the alternation, which moves as the rows around it are left out. */
		private void setStripe(Color stripe)
		{
			this.stripe = stripe;
			setBackground(stripe);
		}

		void setIcon(BufferedImage icon)
		{
			if (icon != shownIcon)
			{
				shownIcon = icon;
				PanelStyle.nameAndIcon(name, line.label(), icon);
			}
		}

		/** @param largest the most counted in the same unit, which fills the meter */
		final void setAmount(long amount, long largest, Color color)
		{
			value.setText(DoomFormat.count(amount));
			value.setForeground(amount > 0 ? color : ColorScheme.LIGHT_GRAY_COLOR);
			fill = amount > 0 && largest > 0 ? (double) amount / largest : 0;
			repaint();
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			g.setColor(stripe);
			g.fillRect(0, 0, getWidth(), getHeight());

			if (fill > 0)
			{
				g.setColor(meter);
				g.fillRect(0, 0, (int) (getWidth() * PanelStyle.METER_WIDTH * fill), getHeight());
			}
		}
	}

	/** The most any of these lines counted in each unit, by its ordinal. */
	static long[] largest(Collection<? extends CombatSeries> lines, CombatTotals totals)
	{
		long[] largest = new long[CombatMetric.Unit.values().length];

		for (CombatSeries line : lines)
		{
			int unit = line.unit().ordinal();
			largest[unit] = Math.max(largest[unit], line.amount(totals));
		}

		return largest;
	}
}
