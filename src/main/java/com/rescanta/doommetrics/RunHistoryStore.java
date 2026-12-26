package com.rescanta.doommetrics;

import com.google.gson.Gson;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.RuneLite;
import net.runelite.client.config.ConfigManager;

/**
 * Finished runs, one JSON line each, in a file per character under {@code .runelite/doommetrics/}.
 * Not in config: values are size-capped and rewritten whole. Written for the player to keep: the
 * plugin reads none of it back. The last and best runs, whole, are kept beside it by
 * {@link SavedRunStore}. Disk access runs on the shared executor.
 */
@Slf4j
@Singleton
class RunHistoryStore
{
	static final String DIRECTORY = "doommetrics";

	/** Config key for a record held back while its run might still be carried on. */
	private static final String KEY_PENDING = "pendingRun";

	private static final class Pending
	{
		private String profile;
		private RunRecord run;
	}

	private final Gson gson;
	private final ScheduledExecutorService executor;
	private final ConfigManager configManager;
	private final File directory;

	@Inject
	RunHistoryStore(Gson gson, ScheduledExecutorService executor, ConfigManager configManager)
	{
		this(gson, executor, configManager, new File(RuneLite.RUNELITE_DIR, DIRECTORY));
	}

	RunHistoryStore(Gson gson, ScheduledExecutorService executor, ConfigManager configManager,
		File directory)
	{
		this.gson = gson;
		this.executor = executor;
		this.configManager = configManager;
		this.directory = directory;
	}

	/** The character the client is on, or null when nobody is logged in. */
	String currentProfile()
	{
		return configManager.getRSProfileKey();
	}

	/**
	 * Appends one run to the named character's history - the one who made it, not whoever is logged
	 * in now.
	 */
	CompletableFuture<Void> append(RunRecord record, String profileKey)
	{
		File file = fileFor(profileKey);

		if (file == null)
		{
			log.debug("No profile to record a run against, dropping it");
			return CompletableFuture.completedFuture(null);
		}

		String line = encode(record);
		return CompletableFuture.runAsync(() -> appendLine(file, line), executor);
	}

	/**
	 * Holds a record back from the file, in config so it survives the client closing. Replaces,
	 * and writes out, any record already held.
	 */
	void holdPending(RunRecord record, String profileKey)
	{
		releasePending();

		Pending pending = new Pending();
		pending.profile = profileKey;
		pending.run = record;
		configManager.setConfiguration(DoomMetricsConfig.GROUP, KEY_PENDING, gson.toJson(pending));
	}

	/** Writes the held record to its file, if there is one. */
	CompletableFuture<Void> releasePending()
	{
		Pending pending = takePending();
		return pending == null || pending.run == null
			? CompletableFuture.completedFuture(null)
			: append(pending.run, pending.profile);
	}

	/** Forgets the held record: its run carried on and will be written whole. */
	void dropPending()
	{
		takePending();
	}

	private Pending takePending()
	{
		String stored = configManager.getConfiguration(DoomMetricsConfig.GROUP, KEY_PENDING);

		if (stored == null)
		{
			return null;
		}

		configManager.unsetConfiguration(DoomMetricsConfig.GROUP, KEY_PENDING);

		try
		{
			return gson.fromJson(stored, Pending.class);
		}
		catch (RuntimeException e)
		{
			log.debug("Dropping an unreadable held run: {}", stored);
			return null;
		}
	}

	private File fileFor(String profileKey)
	{
		return profileKey == null ? null : new File(directory, fileName(profileKey));
	}

	private void appendLine(File file, String line)
	{
		try
		{
			Files.createDirectories(directory.toPath());
			Files.write(file.toPath(), Collections.singletonList(line), StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException | RuntimeException e)
		{
			log.warn("Could not append a run to {}", file, e);
		}
	}

	String encode(RunRecord record)
	{
		// Newlines in the JSON would break the one-record-per-line contract. Gson does not emit
		// them unless asked for pretty printing, which the injected instance is not.
		return gson.toJson(record).replace('\n', ' ');
	}

	/** The profile key (account hash or display name), made safe for a filename. */
	static String fileName(String profileKey)
	{
		return baseName(profileKey) + ".jsonl";
	}

	/** {@link #fileName} without its extension, which the character's other files share. */
	static String baseName(String profileKey)
	{
		// Trimming the separators matters as much as folding them: it is what turns a key with
		// nothing usable in it into "unknown" rather than a file called "_".
		String safe = profileKey.toLowerCase()
			.replaceAll("[^a-z0-9]+", "_")
			.replaceAll("^_+|_+$", "");

		return safe.isEmpty() ? "unknown" : safe;
	}
}
