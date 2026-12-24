package com.rescanta.doommetrics;

import java.util.HashSet;
import java.util.Set;

/** The side panel's counters, their figures and meters in the colour of what they count. */
class CombatTablePanel extends CounterList<CombatTablePanel.MeterRow>
{
	private CombatTotals totals = new CombatTotals();

	CombatTablePanel()
	{
		super(PanelStyle.CARD);
		build(CombatMetric.DISPLAYED);

		// The card's tiles carry the totals, so a heading is a name and a fold.
		headings().forEach(GroupHeading::hideTotal);
		layOut();
		refresh();
	}

	@Override
	MeterRow row(CombatSeries line)
	{
		return new MeterRow(line);
	}

	/** Repaints every figure; a null tally reads as zeroes. */
	void setTotals(CombatTotals totals)
	{
		this.totals = totals == null ? new CombatTotals() : totals;
		refresh();
	}

	@Override
	void refresh()
	{
		long[] largest = largest(CombatMetric.DISPLAYED, totals);
		Set<CombatSeries> empty = new HashSet<>();

		for (CombatMetric metric : CombatMetric.DISPLAYED)
		{
			long amount = totals.get(metric);
			rowOf(metric).set(amount, largest[metric.unit().ordinal()]);

			if (hidesEmpty() && amount <= 0)
			{
				empty.add(metric);
			}
		}

		setEmpty(empty);
		headings().forEach(heading -> heading.set(totals));
	}

	static final class MeterRow extends CounterList.Row
	{
		private MeterRow(CombatSeries line)
		{
			super(line, line.unit().color(), 0);
			name.setBorder(PanelStyle.CELL_PADDING);

			// On the row rather than the name, so the gap beside a short name answers too. The
			// figure keeps its own, which Swing shows in preference while over it.
			setToolTipText(line.label());
		}

		private void set(long amount, long largest)
		{
			setAmount(amount, largest, line.unit().color());
			value.setToolTipText(amount > 0
				? DoomFormat.count(amount) + " " + line.unit().description()
				: "Nothing counted yet");
		}
	}
}
