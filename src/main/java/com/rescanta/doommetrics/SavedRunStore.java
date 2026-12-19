package com.rescanta.doommetrics;

import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BiConsumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.RuneLite;

/**
 * Each character's last and best run, whole, in a file apiece beside its history file. Disk access
 * runs on the shared executor, which is single threaded, so a save never overtakes a load.
 */
@Slf4j
@Singleton
class SavedRunStore
{
	private static final String LAST = ".last.json";
	private static final String BEST = ".best.json";

	private final Gson gson;
	private final ScheduledExecutorService executor;
	private final File directory;

	@Inject
	SavedRunStore(Gson gson, ScheduledExecutorService executor)
	{
		this(gson, executor, new File(RuneLite.RUNELITE_DIR, RunHistoryStore.DIRECTORY));
	}

	SavedRunStore(Gson gson, ScheduledExecutorService executor, File directory)
	{
		this.gson = gson;
		this.executor = executor;
		this.directory = directory;
	}

	/**
	 * Whether a run can be the best one: it ended in a way that was seen, past at least one clear.
	 * A run joined part way counts, as its depth is real.
	 */
	static boolean canBeBest(SavedRun run)
	{
		return run != null && (run.end == EndReason.FINISHED || run.end == EndReason.DIED)
			&& run.deepest() > 0;
	}

	/**
	 * The better of two best runs: the deeper, or on a tie the one that ended later. {@code other}
	 * wins an exact tie, so a run being offered replaces its twin.
	 */
	static SavedRun better(SavedRun one, SavedRun other)
	{
		if (one == null || other == null)
		{
			return one == null ? other : one;
		}

		if (one.deepest() != other.deepest())
		{
			return one.deepest() > other.deepest() ? one : other;
		}

		return one.ended > other.ended ? one : other;
	}

	/** Reads a character's last and best run, either null if there is none, on the executor. */
	void load(String profileKey, BiConsumer<SavedRun, SavedRun> callback)
	{
		executor.execute(() ->
		{
			if (profileKey == null)
			{
				callback.accept(null, null);
				return;
			}

			callback.accept(read(file(profileKey, LAST)), read(file(profileKey, BEST)));
		});
	}

	/**
	 * Writes an ended run as the character's last, and as their best if it is at least as deep as
	 * the one on disk.
	 */
	CompletableFuture<Void> save(String profileKey, SavedRun run)
	{
		if (profileKey == null || run == null)
		{
			return CompletableFuture.completedFuture(null);
		}

		String json = gson.toJson(run);
		return CompletableFuture.runAsync(() ->
		{
			write(file(profileKey, LAST), json);

			if (!canBeBest(run))
			{
				return;
			}

			// Checked against the file rather than what the plugin holds, which a run ending before
			// its load came back would not know of.
			File bestFile = file(profileKey, BEST);
			SavedRun best = read(bestFile);

			if (best == null || better(best, run) == run)
			{
				write(bestFile, json);
				log.debug("Saved the run to delve {} as the best", run.deepest());
			}
		}, executor);
	}

	private File file(String profileKey, String suffix)
	{
		return new File(directory, RunHistoryStore.baseName(profileKey) + suffix);
	}

	SavedRun read(File file)
	{
		if (!file.exists())
		{
			return null;
		}

		try
		{
			SavedRun run = decode(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));

			if (run == null)
			{
				log.warn("Ignoring an unreadable saved run in {}", file);
			}

			return run;
		}
		catch (IOException e)
		{
			log.warn("Could not read a saved run from {}", file, e);
			return null;
		}
	}

	/** Parses a saved run, or null if it holds nothing the window could draw. */
	SavedRun decode(String json)
	{
		try
		{
			SavedRun run = gson.fromJson(json, SavedRun.class);
			return run != null && run.isUsable() ? run : null;
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	/** Through a temporary file, so a crash mid-write leaves the old run rather than half of one. */
	private void write(File file, String json)
	{
		Path target = file.toPath();
		Path temporary = target.resolveSibling(file.getName() + ".tmp");

		try
		{
			Files.createDirectories(directory.toPath());
			Files.write(temporary, json.getBytes(StandardCharsets.UTF_8));

			try
			{
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING,
					StandardCopyOption.ATOMIC_MOVE);
			}
			catch (AtomicMoveNotSupportedException e)
			{
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (IOException | RuntimeException e)
		{
			log.warn("Could not save a run to {}", file, e);
		}
	}
}
