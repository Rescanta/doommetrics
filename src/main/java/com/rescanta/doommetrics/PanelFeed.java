package com.rescanta.doommetrics;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import javax.swing.SwingUtilities;

/**
 * Pushes snapshots from the client thread to the side panel and the run detail window, only when
 * something they draw has changed. The window has a tab for the last run and one for the best.
 */
class PanelFeed
{
	/** A session shorter than this has no resets-per-hour yet: one quick reset is not a rate. */
	private static final Duration MIN_RATE_SPAN = Duration.ofMinutes(10);

	private static final RunDetailWindow.View[] VIEWS = RunDetailWindow.View.values();

	private final DoomMetricsPlugin plugin;
	private final DoomMetricsConfig config;
	private final Totals totals;
	private final MilestoneTracker milestones;

	private volatile DoomMetricsPanel panel;

	/** The plugin's icon, for the detail window's taskbar entry. */
	private volatile BufferedImage icon;

	// Swing thread only: each tab's run, kept for a window not yet opened.
	private RunDetailWindow detailWindow;
	private final RunDetail[] windowDetails = new RunDetail[VIEWS.length];
	private final Instant[] windowEndedAts = new Instant[VIEWS.length];
	private final DoomMetricsPanel.Live[] windowLives = new DoomMetricsPanel.Live[VIEWS.length];

	// Client thread only: what was last pushed, so an unchanged tick pushes nothing.
	private String lastLiveKey;
	private final String[] lastDetailKeys = new String[VIEWS.length];

	PanelFeed(DoomMetricsPlugin plugin, DoomMetricsConfig config, Totals totals,
		MilestoneTracker milestones)
	{
		this.plugin = plugin;
		this.config = config;
		this.totals = totals;
		this.milestones = milestones;
		Arrays.fill(windowDetails, RunDetail.empty());
	}

	/**
	 * Builds the side panel.
	 *
	 * @param onReset invoked on the Swing thread once a session reset has been confirmed
	 */
	DoomMetricsPanel start(BufferedImage icon, Runnable onReset)
	{
		this.icon = icon;
		panel = new DoomMetricsPanel(() -> openDetailWindow(RunDetailWindow.View.LAST),
			() -> openDetailWindow(RunDetailWindow.View.BEST), onReset);
		panel.setCombatFolding(GroupHeading.parseFolded(config.foldedCombatGroups()),
			folded -> config.foldedCombatGroups(GroupHeading.formatFolded(folded)));
		panel.setHideEmpty(config.hideEmptyCounters());
		return panel;
	}

	void stop()
	{
		panel = null;
		icon = null;
		SwingUtilities.invokeLater(this::closeDetailWindow);
	}

	/** Forgets what was pushed, so the next refresh pushes everything. */
	void forget()
	{
		lastLiveKey = null;
		Arrays.fill(lastDetailKeys, null);
	}

	/** Swing thread. */
	void iconsArrived()
	{
		DoomMetricsPanel shown = panel;

		if (shown != null)
		{
			shown.setIcons(plugin.getIcons());
		}

		if (detailWindow != null)
		{
			detailWindow.setIcons(plugin.getIcons());
		}
	}

	/** The overlay reads the setting every frame; the panel and the window only when told. */
	void hideEmptyChanged()
	{
		boolean hideEmpty = config.hideEmptyCounters();
		DoomMetricsPanel shown = panel;

		SwingUtilities.invokeLater(() ->
		{
			if (shown != null)
			{
				shown.setHideEmpty(hideEmpty);
			}

			if (detailWindow != null)
			{
				detailWindow.setHideEmpty(hideEmpty);
			}
		});
	}

	void refreshLive()
	{
		DoomMetricsPanel target = panel;

		if (target == null)
		{
			return;
		}

		DelveRun display = plugin.getDisplayRun();
		DoomMetricsPanel.Live live = display == null ? null : liveOf(display);

		// The window keeps drawing a run the overlay's linger has taken down.
		DoomMetricsPanel.Live[] windowLive = new DoomMetricsPanel.Live[VIEWS.length];
		StringBuilder windowKey = new StringBuilder();

		for (RunDetailWindow.View view : VIEWS)
		{
			DelveRun shown = runFor(view);
			refreshDetail(view, shown);
			windowLive[view.ordinal()] = shown == display ? live : (shown == null ? null : liveOf(shown));
			windowKey.append('|').append(windowLive[view.ordinal()] == null
				? "" : windowLive[view.ordinal()].key());
		}

		Instant now = Instant.now();
		DoomMetricsPanel.Stats stats = totals.stats(now);
		ResetSummary resets = milestones.summary();
		Double resetsPerHour = perHour(resets.sessionResets, totals.sessionElapsed(now));
		String key = (live == null ? "" : live.key())
			+ "|" + stats.key() + "|" + totals.combatKey()
			+ "|" + resets.key() + "|" + DoomFormat.pace(resetsPerHour) + windowKey;

		if (key.equals(lastLiveKey))
		{
			return;
		}

		lastLiveKey = key;

		CombatTotals combat = totals.sessionCombat();
		CombatTotals lifetimeShown = totals.lifetimeCombat();

		SwingUtilities.invokeLater(() ->
		{
			target.setLive(live);
			target.setStats(stats);
			target.setCombat(combat, lifetimeShown);
			target.setResets(resets, resetsPerHour);

			for (RunDetailWindow.View view : VIEWS)
			{
				windowLives[view.ordinal()] = windowLive[view.ordinal()];

				if (detailWindow != null)
				{
					detailWindow.setLive(view, windowLive[view.ordinal()]);
				}
			}
		});
	}

	private DoomMetricsPanel.Live liveOf(DelveRun run)
	{
		return DoomMetricsPanel.Live.of(run, config.paceMode(), plugin.targetDelve(),
			config.targetPrediction());
	}

	private DelveRun runFor(RunDetailWindow.View view)
	{
		return view == RunDetailWindow.View.BEST ? plugin.getBestRun() : plugin.getDetailRun();
	}

	/** A count over the session as an hourly rate, or null while the session is too short to say. */
	private static Double perHour(int count, Duration elapsed)
	{
		if (count == 0 || elapsed == null || elapsed.compareTo(MIN_RATE_SPAN) < 0)
		{
			return null;
		}

		return count * 3600.0 / elapsed.getSeconds();
	}

	void refreshTable()
	{
		DoomMetricsPanel target = panel;

		if (target == null)
		{
			return;
		}

		List<MilestoneTablePanel.Row> rows = milestones.rows();
		SwingUtilities.invokeLater(() -> target.setRows(rows));
	}

	private void refreshDetail(RunDetailWindow.View view, DelveRun target)
	{
		String key = RunDetail.keyFor(target);

		if (key.equals(lastDetailKeys[view.ordinal()]))
		{
			return;
		}

		lastDetailKeys[view.ordinal()] = key;

		// Built on the client thread, which owns the run, and immutable once built.
		RunDetail detail = RunDetail.of(target);
		Instant endedAt = target == null ? null : target.getEndedAt();

		SwingUtilities.invokeLater(() ->
		{
			windowDetails[view.ordinal()] = detail;
			windowEndedAts[view.ordinal()] = endedAt;

			if (detailWindow != null)
			{
				detailWindow.setDetail(view, detail, endedAt);
			}
		});
	}

	/** Swing thread. */
	private void openDetailWindow(RunDetailWindow.View view)
	{
		if (detailWindow == null)
		{
			detailWindow = new RunDetailWindow(icon, () -> detailWindow = null);
			detailWindow.setIcons(plugin.getIcons());
			detailWindow.setHideEmpty(config.hideEmptyCounters());
			detailWindow.setFolding(GroupHeading.parseFolded(config.foldedDetailGroups()),
				folded -> config.foldedDetailGroups(GroupHeading.formatFolded(folded)));
			for (RunDetailWindow.View each : VIEWS)
			{
				detailWindow.setDetail(each, windowDetails[each.ordinal()],
					windowEndedAts[each.ordinal()]);
				detailWindow.setLive(each, windowLives[each.ordinal()]);
			}
		}

		detailWindow.open(SwingUtilities.getWindowAncestor(panel), view);
	}

	/** Shutdown only; a window the reader closes keeps its data for reopening. */
	private void closeDetailWindow()
	{
		RunDetailWindow window = detailWindow;

		detailWindow = null;
		Arrays.fill(windowDetails, RunDetail.empty());
		Arrays.fill(windowEndedAts, null);
		Arrays.fill(windowLives, null);

		if (window != null)
		{
			window.dispose();
		}
	}
}
