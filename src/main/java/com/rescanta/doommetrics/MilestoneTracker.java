package com.rescanta.doommetrics;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.gameval.VarPlayerID;

/**
 * Keeps the character's milestone table: banks milestone clears, loads and seeds it.
 */
@Slf4j
class MilestoneTracker
{
	private final Client client;
	private final MilestoneStore milestoneStore;

	/** Told whenever the table's rows change. */
	private final Runnable onChanged;

	private final MilestoneTable milestones = new MilestoneTable();

	/** The milestone the delve runs card follows: the target delve, rounded down to a row. */
	private final IntSupplier resetTarget;

	/**
	 * Whether the run in progress belongs to the character logged in. A run held open across a
	 * lost connection can end after the client comes back as an alt, and saving then would write
	 * this character's table over the alt's.
	 */
	private final BooleanSupplier belongsToRun;

	/** Milestones whose personal best has been beaten since the client started. */
	private final Set<Integer> improvedThisSession = new HashSet<>();

	/** Clears of each milestone this session, by delve. */
	private final Map<Integer, Integer> sessionClears = new HashMap<>();

	MilestoneTracker(Client client, MilestoneStore milestoneStore, IntSupplier resetTarget,
		BooleanSupplier belongsToRun, Runnable onChanged)
	{
		this.client = client;
		this.milestoneStore = milestoneStore;
		this.resetTarget = resetTarget;
		this.belongsToRun = belongsToRun;
		this.onChanged = onChanged;
	}

	void reset()
	{
		milestones.replaceAll(null);
		improvedThisSession.clear();
		sessionClears.clear();
	}

	void forgetSession()
	{
		improvedThisSession.clear();
		sessionClears.clear();
	}

	/** Reads the logged in character's table; while logged out the last one stays on show. */
	void load()
	{
		if (!milestoneStore.hasProfile())
		{
			return;
		}

		milestones.replaceAll(milestoneStore.load());
		// Another character's session: its clears are not this one's.
		improvedThisSession.clear();
		sessionClears.clear();
		seedFromDeepestLevel();
		onChanged.run();
	}

	void recordClear(int level, DelveRun run)
	{
		if (!MilestoneTable.isMilestone(level) || !belongsToRun.getAsBoolean())
		{
			return;
		}

		Duration elapsed = run.pbElapsed();
		int ticks = elapsed == null ? 0 : DoomFormat.toTicks(elapsed);
		// A joined run's time is an upper bound: fair as a best it failed to beat, not an average.
		boolean whole = !run.isPartial();

		if (milestones.record(level, ticks, whole))
		{
			improvedThisSession.add(level);
			log.debug("Delve {} personal best is now {} ticks", level, ticks);
		}

		sessionClears.merge(level, 1, Integer::sum);
		milestoneStore.save(milestones);
		onChanged.run();
	}

	/** The delve runs card's figures, for the current target. */
	ResetSummary summary()
	{
		int target = resetTarget.getAsInt();
		return milestones.summary(target, sessionClears.getOrDefault(target, 0));
	}

	/** Pre-fills the reached milestone rows from the game's deepest delve, once per character. */
	void seedFromDeepestLevel()
	{
		if (client.getGameState() != GameState.LOGGED_IN || !milestoneStore.hasProfile()
			|| milestoneStore.isSeeded())
		{
			return;
		}

		int deepest = client.getVarpValue(VarPlayerID.DOM_DEEPEST_LEVEL);

		if (deepest <= 0)
		{
			// The varp flood has not landed yet; the change event will bring us back here.
			return;
		}

		if (milestones.seedReached(deepest))
		{
			milestoneStore.save(milestones);
			onChanged.run();
			log.debug("Seeded milestones up to delve {} from the game's deepest level", deepest);
		}

		milestoneStore.setSeeded();
	}

	List<MilestoneTablePanel.Row> rows()
	{
		List<MilestoneTablePanel.Row> rows = new ArrayList<>();
		int target = resetTarget.getAsInt();
		milestones.getRows().forEach((delve, row) -> rows.add(new MilestoneTablePanel.Row(
			delve, row.kc, row.pbTicks, improvedThisSession.contains(delve), delve == target)));
		return rows;
	}
}
