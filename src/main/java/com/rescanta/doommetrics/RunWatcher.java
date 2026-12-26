package com.rescanta.doommetrics;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.callback.ClientThread;

/**
 * Follows the trip the player is on: when a run starts, which delve it is on and when it is over.
 * A run is carried across a lost connection, and across the plugin being turned off and on. Client
 * thread only.
 */
@Slf4j
class RunWatcher
{
	/** What becomes of a run. */
	interface Listener
	{
		/** @param from when the run is watched from: now, for one carried on */
		void runStarted(DelveRun run, Instant from);

		void delveCleared(DelveRun run, DelveRun.Split split);

		/** A wait was long enough to be time away, and this much of it is left out of the run. */
		void timeAway(Instant from, Instant to);

		void runEnded(DelveRun run, String profile);

		/** Writes a run that ended just as the client closed to its last/best files. */
		default CompletableFuture<Void> saveClosed(DelveRun run, String profile)
		{
			return CompletableFuture.completedFuture(null);
		}
	}

	/**
	 * Ticks without the boss before a run with no clears is given up on, counted from a scene load:
	 * leaving the cave loads one, while delve 1's jump prompt holds the boss back for as long as it
	 * is left open.
	 */
	static final int ABANDON_TICKS = 100;

	/** Ticks a run is held open after a death, for the clear of a boss that died with the player. */
	static final int DEATH_SETTLE_TICKS = 10;

	private final Client client;
	private final DoomMetricsConfig config;
	private final RunHistoryStore history;

	/** Notices the player claiming the loot and leaving. */
	final ClaimWatcher claims;

	private Listener listener;

	private DelveRun run;

	/** The character {@link #run} was started on. */
	private String profile;

	/** Set while {@link #run} is held open across a lost connection. */
	private ResumeCheck resumeCheck;

	/**
	 * A run the plugin was turned off during, kept to carry on if it is turned back on in the same
	 * trip. Its incomplete record is held by {@link RunHistoryStore#holdPending} meanwhile.
	 */
	private DelveRun suspended;
	private String suspendedProfile;

	/** {@code TOTAL_DOM_LEVELS} when {@link #suspended} was: it goes up one per delve cleared. */
	private int suspendedClears;

	/** The first login seen since the plugin started - see {@link LoginBound}. */
	private Instant loginAt;

	/** Tells a login's LOGGED_IN from a loading screen's. */
	private boolean loggingIn;

	/** Pick up a player already in the cave on the next tick - see {@link #pickUp}. */
	private boolean pickUpPending;

	private int bossCount;
	private int ticksWithoutBoss;

	/** Whether the scene has loaded since the run started - see {@link #ABANDON_TICKS}. */
	private boolean sceneLoadedInRun;

	/** The delve the player died on while {@link #run} is held open after it, or -1. */
	private int deathLevel = -1;
	private int ticksSinceDeath;

	@Inject
	RunWatcher(Client client, ClientThread clientThread, DoomMetricsConfig config,
		RunHistoryStore history)
	{
		this.client = client;
		this.config = config;
		this.history = history;
		this.claims = new ClaimWatcher(clientThread, () -> run, () -> end(EndReason.FINISHED, -1));
	}

	/** The run in progress, or null for none. */
	DelveRun run()
	{
		return run;
	}

	/** The character the run belongs to: the one it started on, or whoever is logged in. */
	String profile()
	{
		return profile != null ? profile : history.currentProfile();
	}

	/** The plugin was turned on, or started with the client. */
	void start(Listener listener)
	{
		this.listener = listener;
		reset();

		// Held by a run from before the client last closed, which cannot be carried on now.
		if (suspended == null)
		{
			history.releasePending();
		}
	}

	/** The plugin is being turned off. */
	void stop()
	{
		suspend();
		reset();
	}

	private void reset()
	{
		forget();
		loginAt = null;
		loggingIn = false;
		bossCount = 0;
	}

	/** Throws the run away, and picks the player up afresh if they are in the cave. */
	void discard()
	{
		settleSuspended();
		forget();
	}

	private void forget()
	{
		run = null;
		profile = null;
		resumeCheck = null;
		pickUpPending = true;
		ticksWithoutBoss = 0;
		deathLevel = -1;
		claims.reset();
	}

	/**
	 * The client is closing: a run still going is written to the history as incomplete, its depth a
	 * floor. One with no clear yet is dropped, as it would be at any other ending.
	 */
	CompletableFuture<Void> closeClient()
	{
		DelveRun unfinished = run;
		String runProfile = profile();
		int died = deathLevel;

		if (unfinished == null || unfinished.lastLevel() == 0)
		{
			return CompletableFuture.completedFuture(null);
		}

		run = null;
		profile = null;
		deathLevel = -1;

		// Died a moment ago: the run is over, not unfinished.
		if (died >= 0)
		{
			Instant endedAt = Instant.now();
			unfinished.end(EndReason.DIED, endedAt, died);
			CompletableFuture<Void> logged = history.append(
				RunRecord.of(unfinished, endedAt, EndReason.DIED, died), runProfile);
			return listener == null ? logged
				: CompletableFuture.allOf(logged, listener.saveClosed(unfinished, runProfile));
		}

		log.debug("Recording the run on delve {} as incomplete", unfinished.currentLevel());
		return history.append(RunRecord.incomplete(unfinished), runProfile);
	}

	/** Keeps the run to carry on, and holds its record as incomplete in case it is not. */
	private void suspend()
	{
		if (run == null)
		{
			return;
		}

		// The player respawns outside, so there is nothing to carry on - a death on delve 1 too.
		if (deathLevel >= 0)
		{
			end(EndReason.DIED, deathLevel);
			return;
		}

		if (run.lastLevel() == 0)
		{
			return;
		}

		history.holdPending(RunRecord.incomplete(run), profile());

		// Logged out, the delve counter cannot be read, so the run could never be matched again.
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			suspended = run;
			suspendedProfile = profile();
			suspendedClears = client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS);
			log.debug("Suspending the run on delve {}", run.currentLevel());
		}
	}

	/**
	 * Carries the suspended run on if the player on {@code level} is still in it: nothing else fits
	 * the delves cleared since. Otherwise it stays suspended.
	 */
	private boolean resume(int level)
	{
		if (suspended == null || suspendedProfile == null
			|| !suspendedProfile.equals(history.currentProfile()))
		{
			return false;
		}

		int clearsSince = client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS) - suspendedClears;

		// A clear's time is kept from the clear until the next delve's varps move; the trip's
		// total is zeroed on the way into a new trip.
		boolean betweenDelves = client.getVarpValue(VarPlayerID.DOM_LAST_LEVEL_DURATION) > 0
			&& client.getVarpValue(VarPlayerID.DOM_TOTAL_DURATION) > 0;

		if (!suspended.continuesAt(level, clearsSince, betweenDelves))
		{
			return false;
		}

		DelveRun resumed = suspended;
		suspended = null;
		history.dropPending();

		Instant now = Instant.now();
		resumed.resumeOn(level, now, clearsSince);
		watch(resumed, suspendedProfile, now);
		log.debug("Carried the run on at delve {}, {} delves cleared unwatched", level, clearsSince);
		return true;
	}

	/** The suspended run was not carried on, so its held record goes to the history. */
	private void settleSuspended()
	{
		if (suspended != null)
		{
			log.debug("The run suspended on delve {} was not carried on", suspended.currentLevel());
			suspended = null;
			history.releasePending();
		}
	}

	private void begin(Instant startedAt, int level, boolean partial)
	{
		settleSuspended();
		watch(new DelveRun(startedAt, level, partial, partial ? sessionAnchor() : null),
			history.currentProfile(), startedAt);
		log.debug("Doom run started on delve {} (partial={})", level, partial);
	}

	/** Makes {@code started} the run in progress. */
	private void watch(DelveRun started, String startedOn, Instant from)
	{
		run = started;
		profile = startedOn;
		afkChanged();

		// Its spawn was not seen, so there is no wait to measure.
		if (bossCount > 0)
		{
			started.bossPresent();
		}

		resumeCheck = null;
		pickUpPending = false;
		ticksWithoutBoss = 0;
		sceneLoadedInRun = false;
		deathLevel = -1;
		claims.reset();
		listener.runStarted(started, from);
	}

	private void end(EndReason reason, int diedOnLevel)
	{
		DelveRun ended = run;
		String endedProfile = profile();
		int died = deathLevel;
		run = null;
		resumeCheck = null;
		deathLevel = -1;
		claims.reset();

		if (ended == null)
		{
			profile = null;
			return;
		}

		// However a run the player died in comes to an end, it ended in the death.
		ended.end(died >= 0 ? EndReason.DIED : reason, Instant.now(), died >= 0 ? died : diedOnLevel);
		Instant awayFrom = ended.afkFrom(ended.getEndedAt());

		// Left during a wait long enough to be time away.
		if (awayFrom != null)
		{
			listener.timeAway(awayFrom, ended.getEndedAt());
		}

		log.debug("Doom run ended: {} after {} delves", ended.getEndReason(), ended.lastLevel());

		try
		{
			listener.runEnded(ended, endedProfile);
		}
		finally
		{
			if (run == null)
			{
				profile = null;
			}
		}
	}

	/** The earliest a joined run can have started, or null - see {@link LoginBound}. */
	private Instant sessionAnchor()
	{
		int ticks = client.getGameState() == GameState.LOGGED_IN ? client.getTickCount() : -1;
		Instant anchor = LoginBound.of(Instant.now(), ticks, loginAt);
		log.debug("Joined run bounded by login at {} (seen login {}, {} ticks)", anchor, loginAt, ticks);
		return anchor;
	}

	/** The game's own lines for a delve starting and one cleared. */
	void delveMessage(DelveMessage message)
	{
		if (message.isCleared())
		{
			delveCleared(message.getLevel(), message.getFight());
		}
		else
		{
			delveStarted(message.getLevel());
		}
	}

	/** Delve 1 always starts a fresh run; a deeper delve with no run starts a joined one. */
	private void delveStarted(int level)
	{
		Instant now = Instant.now();

		if (level > 1 && run != null)
		{
			run.enterLevel(level, now);
			claims.reset();
			log.debug("Delve {} started", level);
			return;
		}

		if (level <= 1 && run != null)
		{
			end(run.lastLevel() > 0 ? EndReason.FINISHED : EndReason.ABANDONED, -1);
		}

		if (level <= 1 || !resume(level))
		{
			begin(now, level, level > 1);
		}

		if (level > 1)
		{
			run.watchedFromDelveStart(now);
		}
	}

	private void delveCleared(int level, Duration fight)
	{
		if (run == null && !resume(level))
		{
			// First thing we saw was a clear, so back-date the start to when that fight began.
			begin(Instant.now().minus(fight), level, true);
		}

		if (level <= run.lastLevel())
		{
			log.debug("Ignoring repeat completion for delve {}", level);
			return;
		}

		DelveRun.Split split = run.complete(level, Instant.now(), fight);
		log.debug("Delve {} cleared in {} (segment {})",
			level, DoomFormat.preciseDuration(fight), DoomFormat.duration(split.segment));
		listener.delveCleared(run, split);
	}

	/** A boss the same ticks' hits killed is cleared a few ticks later, so the run waits for it. */
	void playerDied()
	{
		if (run != null && deathLevel < 0)
		{
			deathLevel = run.currentLevel();
			ticksSinceDeath = 0;
			log.debug("Died on delve {}, holding the run open for a clear", deathLevel);
		}
	}

	void varpChanged(int varpId, int value)
	{
		// Held across a lost connection, the login flood sends every Doom varp as 0 and then its
		// value again; ResumeCheck settles the run instead.
		if (run == null || resumeCheck != null)
		{
			return;
		}

		// The game's own delve clock start, so our first segment matches its reported time.
		if (varpId == VarPlayerID.DOM_LEVEL_START_TIME && run.reanchorStart(Instant.now()))
		{
			log.debug("Run start moved onto the delve {} start the game reported", run.currentLevel());
		}

		if (varpId != VarPlayerID.DOM_CURRENT_LEVEL_TEMP)
		{
			return;
		}

		if (value > 0)
		{
			// Picked up in the seconds between a delve's chat line and the varp moving.
			if (run.caughtUpTo(value + 1))
			{
				log.debug("Run moved up to delve {}, whose start it missed", value + 1);
			}
		}
		else if (run.lastLevel() > 0)
		{
			// Backstop for an exit that skipped the end level panel. Never fires on delve 1.
			end(EndReason.FINISHED, -1);
		}
	}

	/** A run held open across a lost connection ends where it was if we come back as an alt. */
	void profileChanged()
	{
		if (resumeCheck != null && run != null && profile != null
			&& !profile.equals(history.currentProfile()))
		{
			log.debug("Back as another character, closing the run held open on the previous one");
			end(EndReason.FINISHED, -1);
		}
	}

	/** Ends the run's wait for the boss, which is left out of its time if it was time away. */
	void bossSpawned()
	{
		bossCount++;
		ticksWithoutBoss = 0;

		Instant now = Instant.now();
		Instant awayFrom = run == null ? null : run.bossAppeared(now);

		if (awayFrom != null)
		{
			listener.timeAway(awayFrom, now);
			log.debug("Waited for the boss on delve {} long enough to be away, leaving {} out",
				run.currentLevel(), DoomFormat.duration(Duration.between(awayFrom, now)));
		}
	}

	void bossDespawned()
	{
		bossCount = Math.max(0, bossCount - 1);
	}

	/** The AFK settings changed, or a run started that is to go by them. */
	void afkChanged()
	{
		if (run != null)
		{
			run.setAfkAfter(config.ignoreAfkTime() ? Duration.ofMinutes(config.afkMinutes()) : null);
		}
	}

	void gameStateChanged(GameState state)
	{
		if (state == GameState.LOGGING_IN)
		{
			loggingIn = true;
		}
		else if (state == GameState.LOGGED_IN || state == GameState.LOGIN_SCREEN)
		{
			if (state == GameState.LOGGED_IN && loggingIn && loginAt == null)
			{
				loginAt = Instant.now();
			}

			loggingIn = false;
		}

		// Despawns are not delivered across a scene load. A lost connection picked up again in a
		// few seconds carries on in the same scene, so it keeps them.
		if (loadsScene(state))
		{
			bossCount = 0;
			ticksWithoutBoss = 0;
			sceneLoadedInRun = true;
		}

		// A clean hop or logout has already ended the run via the varp; what reaches here is a
		// lost connection, which is held open until ResumeCheck can see where we are.
		if (run != null && resumeCheck == null && (state == GameState.LOGIN_SCREEN
			|| state == GameState.HOPPING || state == GameState.CONNECTION_LOST))
		{
			resumeCheck = new ResumeCheck();
			log.debug("Left the world on delve {}, holding the run open", run.currentLevel());
		}
	}

	static boolean loadsScene(GameState state)
	{
		return state == GameState.LOADING || state == GameState.LOGIN_SCREEN
			|| state == GameState.HOPPING;
	}

	void tick()
	{
		// The time for a clear after a death has gone by.
		if (deathLevel >= 0 && ++ticksSinceDeath >= DEATH_SETTLE_TICKS)
		{
			end(EndReason.DIED, deathLevel);
		}

		checkResume();
		pickUp();
		checkAbandoned();
	}

	/** Settles a run held open across a lost connection, once ticks arrive again. */
	private void checkResume()
	{
		if (resumeCheck == null || run == null)
		{
			return;
		}

		ResumeCheck.Verdict verdict = resumeCheck.onTick(
			client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP), run.lastLevel());

		if (verdict == ResumeCheck.Verdict.INSIDE)
		{
			resumeCheck = null;
			log.debug("Back inside on delve {}, the run carries on", run.currentLevel());
		}
		else if (verdict == ResumeCheck.Verdict.OUTSIDE)
		{
			log.debug("Back outside the cave, ending the run that was held open");
			end(EndReason.FINISHED, -1);
		}
	}

	/**
	 * Picks up a player already in the cave after start up or a reset. The varp reads one less
	 * than the delve and zero on delve 1, where the boss being there is the signal.
	 */
	private void pickUp()
	{
		if (!pickUpPending || run != null)
		{
			return;
		}

		int descended = client.getVarpValue(VarPlayerID.DOM_CURRENT_LEVEL_TEMP);

		if (descended <= 0 && bossCount == 0)
		{
			return;
		}

		// The delve counter arrives with the login varps; until then a match cannot be judged.
		if (suspended != null && client.getVarpValue(VarPlayerID.TOTAL_DOM_LEVELS) <= 0)
		{
			return;
		}

		if (!resume(descended + 1))
		{
			begin(Instant.now(), descended + 1, true);
		}
	}

	private void checkAbandoned()
	{
		if (bossCount > 0 || !sceneLoadedInRun)
		{
			ticksWithoutBoss = 0;
		}
		else if (ticksWithoutBoss < ABANDON_TICKS)
		{
			ticksWithoutBoss++;
		}
		else if (run != null && run.lastLevel() == 0)
		{
			log.debug("Abandoning delve {} - no boss for {} ticks", run.currentLevel(), ABANDON_TICKS);
			end(EndReason.ABANDONED, -1);
		}
	}
}
