package com.rescanta.doommetrics;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.callback.ClientThread;

/**
 * The runs that are over. Each is written to its character's history, and the last and the best are
 * kept whole, in memory and on disk, for the overlay and the detail window. Client thread only.
 */
@Slf4j
class RunArchive
{
	private final ClientThread clientThread;
	private final RunHistoryStore history;
	private final SavedRunStore store;

	/** The last run that ended this session, until the next one starts. */
	private DelveRun ended;

	/** Clear took {@link #ended} off the game screen (the detail window still shows it). */
	private boolean cleared;

	/** The character the two below belong to. They are the disk's, so a session reset keeps them. */
	private String profile;

	/** The last run that ended past a clear. */
	private DelveRun last;

	/** The deepest run that ended past a clear - see {@link SavedRunStore#canBeBest}. */
	private DelveRun best;
	private SavedRun bestRecord;

	@Inject
	RunArchive(ClientThread clientThread, RunHistoryStore history, SavedRunStore store)
	{
		this.clientThread = clientThread;
		this.history = history;
		this.store = store;
	}

	/** Drops everything held in memory. What is saved stays on disk. */
	void reset()
	{
		forgetEnded();
		profile = null;
		last = null;
		best = null;
		bestRecord = null;
	}

	/** A run started, or the session was reset. */
	void forgetEnded()
	{
		ended = null;
		cleared = false;
	}

	/** Takes the ended run off the game screen. */
	void clear()
	{
		cleared = true;
	}

	/** Files a run that ended. */
	void add(DelveRun run, String runProfile)
	{
		ended = run;
		cleared = false;
		history.append(RunRecord.of(run, run.getEndedAt(), run.getEndReason(), run.getDiedOnLevel()),
			runProfile);

		if (run.lastLevel() == 0)
		{
			return;
		}

		SavedRun saved = run.save();
		store.save(runProfile, saved);

		if (Objects.equals(runProfile, profile))
		{
			last = run;

			if (SavedRunStore.canBeBest(saved) && SavedRunStore.better(bestRecord, saved) == saved)
			{
				best = run;
				bestRecord = saved;
			}
		}
	}

	/** Writes a finished run's last/best files on client shutdown. */
	CompletableFuture<Void> save(DelveRun run, String runProfile)
	{
		return run == null || run.lastLevel() == 0
			? CompletableFuture.completedFuture(null)
			: store.save(runProfile, run.save());
	}

	/**
	 * Reads the character's last and best runs. Logged out, the runs on show stay up until someone
	 * logs in.
	 *
	 * @param onChanged told when other runs are held than before
	 */
	void load(Runnable onChanged)
	{
		String current = history.currentProfile();

		if (current == null || current.equals(profile))
		{
			return;
		}

		reset();
		profile = current;
		onChanged.run();

		store.load(current, (savedLast, savedBest) -> clientThread.invoke(() ->
		{
			if (!current.equals(profile))
			{
				return;
			}

			// A run that ended while this was being read is newer than anything on disk.
			if (last == null)
			{
				last = DelveRun.restore(savedLast);
			}

			if (savedBest != null && SavedRunStore.better(bestRecord, savedBest) == savedBest)
			{
				best = DelveRun.restore(savedBest);
				bestRecord = savedBest;
			}

			log.debug("Loaded saved runs: last to delve {}, best to delve {}",
				last == null ? 0 : last.lastLevel(), best == null ? 0 : best.lastLevel());
			onChanged.run();
		}));
	}

	/** The run that ended last, while it is to stay on the game screen, or null. */
	DelveRun lingering(Duration linger)
	{
		return ended != null && !cleared
			&& Duration.between(ended.getEndedAt(), Instant.now()).compareTo(linger) < 0 ? ended : null;
	}

	/**
	 * The last run, however long ago. A walk in and straight back out ends a run too, but leaves
	 * nothing to look at.
	 */
	DelveRun last()
	{
		return ended != null && (ended.lastLevel() > 0 || last == null) ? ended : last;
	}

	/** The deepest run, or null for none yet. */
	DelveRun best()
	{
		return best;
	}
}
