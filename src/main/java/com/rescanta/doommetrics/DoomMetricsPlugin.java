package com.rescanta.doommetrics;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.FakeXpDrop;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GraphicChanged;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.NpcDespawned;
import net.runelite.api.events.NpcSpawned;
import net.runelite.api.events.ProjectileMoved;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.NpcID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.InfoBoxMenuClicked;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDependency;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.itemstats.ItemStatPlugin;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.infobox.InfoBoxManager;
import net.runelite.client.util.ImageUtil;

/**
 * Takes in every game event and hands it on: {@link RunWatcher} follows the trip,
 * {@link CombatRecorder} counts what the gear did in it, {@link Totals}, {@link MilestoneTracker}
 * and {@link RunArchive} keep what comes of it, and {@link PanelFeed} shows it.
 */
@Slf4j
@PluginDependency(ItemStatPlugin.class)
@PluginDescriptor(
	name = "Doom of Mokhaiotl Metrics",
	description = "Delve timer, pace, combat counters and lifetime stats for the Doom of"
		+ " Mokhaiotl",
	tags = {"doom", "mokhaiotl", "delve", "timer", "pace", "pvm", "metrics", "history", "stats"}
)
public class DoomMetricsPlugin extends Plugin implements RunWatcher.Listener
{
	/** The Doom varplayers are a contiguous block; all are logged under debug. */
	private static final int DOM_VARP_FIRST = VarPlayerID.DOM_LAST_DELVE_LEVEL;
	private static final int DOM_VARP_LAST = VarPlayerID.DOM_CURRENT_LEVEL_TEMP;

	/** Package-private so the infobox can carry the same option the overlay does. */
	static final String CLEAR_OPTION = "Clear";

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private DoomMetricsConfig config;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private DoomMetricsOverlay overlay;

	@Inject
	private InfoBoxManager infoBoxManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private ItemManager itemManager;

	@Inject
	private SpriteManager spriteManager;

	@Inject
	private Gson gson;

	@Inject
	private MilestoneStore milestoneStore;

	@Inject
	private TotalsStore totalsStore;

	@Inject
	private RunHistoryStore runHistoryStore;

	@Inject
	private GameItems items;

	/** Kept while the plugin is off, as it may be holding a run to carry on. */
	@Inject
	private RunWatcher runs;

	@Inject
	private RunArchive archive;

	// Built on start up.
	private CombatRecorder combat;
	private Totals totals;
	private MilestoneTracker milestones;
	private PanelFeed feed;

	private NavigationButton navButton;

	private DoomMetricsInfoBox infoBox;

	/** The picture the client last scaled for the infobox. */
	private BufferedImage infoBoxPicture;

	private volatile GameIcons icons;

	@Provides
	DoomMetricsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(DoomMetricsConfig.class);
	}

	@Override
	protected void startUp()
	{
		combat = new CombatRecorder(client, config, items, gson, () -> runs.run() != null,
			this::recordCombat);
		totals = new Totals(totalsStore, runHistoryStore, runs::profile, runs::run);
		milestones = new MilestoneTracker(client, milestoneStore, this::resetTarget,
			totals::lifetimeBelongsToRun, () -> feed.refreshTable());
		feed = new PanelFeed(this, config, totals, milestones);

		overlayManager.add(overlay);

		BufferedImage icon = ImageUtil.loadImageResource(DoomMetricsPlugin.class, "panel_icon.png");
		DoomMetricsPanel panel = feed.start(icon, () -> clientThread.invoke(this::resetSession));

		icons = new GameIcons(itemManager, spriteManager,
			() -> SwingUtilities.invokeLater(feed::iconsArrived));
		icons.preload();
		panel.setIcons(icons);
		navButton = NavigationButton.builder()
			.tooltip("Doom Metrics")
			.icon(icon)
			.priority(7)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);

		infoBox = new DoomMetricsInfoBox(icon, this, config);
		infoBoxManager.addInfoBox(infoBox);

		// Plugins start on the Swing thread; the run is the client thread's. Queued ahead of the
		// spawn events the client replays for a plugin starting, so they land on a clean slate.
		clientThread.invoke(() ->
		{
			runs.start(this);
			archive.reset();
			loadCharacter();
		});
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(overlay);
		infoBoxManager.removeInfoBox(infoBox);
		infoBox = null;
		clientToolbar.removeNavigation(navButton);
		navButton = null;
		icons = null;
		infoBoxPicture = null;
		feed.stop();

		// Plugins stop on the Swing thread; the run is the client thread's.
		Totals closing = totals;
		clientThread.invoke(() ->
		{
			closing.flushCombat();
			runs.stop();
			archive.reset();
		});
	}

	/** Closing the client does not shut plugins down, so a run still going is written here. */
	@Subscribe
	public void onClientShutdown(ClientShutdown event)
	{
		CompletableFuture<Void> written = new CompletableFuture<>();
		clientThread.invoke(() ->
		{
			try
			{
				runs.closeClient().whenComplete((ignored, error) -> written.complete(null));
			}
			catch (RuntimeException e)
			{
				log.warn("Could not record unfinished run on shutdown", e);
				written.complete(null);
			}
		});
		event.waitFor(written);
	}

	/** Puts up what is saved for the character logged in. */
	private void loadCharacter()
	{
		milestones.load();

		if (totals.load())
		{
			feed.refreshLive();
		}

		archive.load(feed::refreshLive);
	}

	/**
	 * The panel's reset button. The run in progress is thrown away, not ended; what it already
	 * banked to lifetime stays.
	 */
	void resetSession()
	{
		log.debug("Session reset from the panel");
		totals.flushCombat();
		runs.discard();
		archive.forgetEnded();
		totals.forgetSession();
		milestones.forgetSession();
		feed.forget();
		feed.refreshTable();
		feed.refreshLive();
	}

	/** Package-private so the preview harness can hand over its own. */
	Icons getIcons()
	{
		GameIcons held = icons;
		return held == null ? Icons.NONE : held;
	}

	/** The live run, or the last one while it lingers and has not been cleared. */
	DelveRun getDisplayRun()
	{
		DelveRun run = runs.run();
		return run != null ? run : archive.lingering(Duration.ofMinutes(config.resultLingerMinutes()));
	}

	/** The run the detail window's last-run tab shows: ignores linger and Clear. */
	DelveRun getDetailRun()
	{
		DelveRun run = runs.run();
		return run != null ? run : archive.last();
	}

	/** The run the detail window's best-run tab shows, or null for none yet. */
	DelveRun getBestRun()
	{
		return archive.best();
	}

	/** The target delve, or 0 when the target is switched off. */
	int targetDelve()
	{
		return config.showTargetDelve() ? config.targetDelve() : 0;
	}

	/**
	 * The milestone the resets card follows: the target delve rounded down to a row, whether or not
	 * the target is shown.
	 */
	int resetTarget()
	{
		return Math.max(MilestoneTable.INTERVAL, MilestoneTable.milestoneAtOrBelow(config.targetDelve()));
	}

	@Override
	public void runStarted(DelveRun run, Instant from)
	{
		archive.forgetEnded();
		combat.runStarted();
		totals.runStarted(from);
	}

	@Override
	public void delveCleared(DelveRun run, DelveRun.Split split)
	{
		totals.bankClear(run, split);

		int target = targetDelve();

		if (ChatAnnouncement.isDue(split.level, config.chatIntervalDelves(), target))
		{
			sendChat(ChatAnnouncement.delveCleared(run, split.level, target, config.paceMode()));
		}

		milestones.recordClear(split.level, run);
	}

	@Override
	public void timeAway(Instant from, Instant to)
	{
		totals.timeAway(from, to);
	}

	@Override
	public void runEnded(DelveRun run, String runProfile)
	{
		// Delves are already banked; this flushes the combat since the last one, abandoned or not.
		totals.flushCombat();

		if (run.getEndReason() == EndReason.ABANDONED)
		{
			return;
		}

		archive.add(run, runProfile);

		if (config.announceRunEnd() && run.lastLevel() > 0)
		{
			sendChat(ChatAnnouncement.runEnded(run, run.getEndReason(), config.paceMode()));
		}
	}

	@Override
	public CompletableFuture<Void> saveClosed(DelveRun run, String runProfile)
	{
		return archive.save(run, runProfile);
	}

	private void sendChat(ChatAnnouncement announcement)
	{
		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatAnnouncement.TYPE)
			.runeLiteFormattedMessage(announcement.formatted())
			.build());
	}

	/** Credits the run, the session and the lifetime buffer. */
	private void recordCombat(CombatMetric metric, int amount, int tick, String why)
	{
		DelveRun run = runs.run();

		if (run == null)
		{
			return;
		}

		run.recordCombat(metric, amount, Instant.now());
		totals.recordCombat(metric, amount);

		if (config.debugLogging())
		{
			log.debug("Counted {} to {} on delve {} at tick {}: {}", amount, metric.key(),
				run.creditLevel(), tick, why);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		runs.tick();
		combat.tickEnded();
		feed.refreshLive();
		refreshInfoBoxPicture();
	}

	/** The client only rescales an infobox picture when told to. */
	private void refreshInfoBoxPicture()
	{
		DoomMetricsInfoBox box = infoBox;

		if (box == null)
		{
			return;
		}

		BufferedImage picture = box.getImage();

		if (picture != infoBoxPicture)
		{
			infoBoxPicture = picture;
			infoBoxManager.updateInfoBoxImage(box);
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (combat.chatMessage(event.getMessage()) || event.getType() != ChatMessageType.GAMEMESSAGE)
		{
			return;
		}

		DelveMessage delve = DelveMessage.parse(event.getMessage());

		if (delve != null)
		{
			runs.delveMessage(delve);
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		int varpId = event.getVarpId();

		if (varpId < DOM_VARP_FIRST || varpId > DOM_VARP_LAST)
		{
			return;
		}

		if (config.debugLogging())
		{
			log.debug("Doom varp {} -> {}", varpId, event.getValue());
		}

		runs.varpChanged(varpId, event.getValue());

		// Arrives in the login varp flood, either side of the profile being ready.
		if (varpId == VarPlayerID.DOM_DEEPEST_LEVEL)
		{
			milestones.seedFromDeepestLevel();
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();

		if (state == GameState.LOGIN_SCREEN)
		{
			totals.loggedOut(Instant.now());
		}
		else if (state == GameState.CONNECTION_LOST)
		{
			totals.connectionLost(Instant.now());
		}
		else if (state == GameState.LOGGED_IN)
		{
			totals.loggedIn(Instant.now());

			// In case the varp flood landed before the profile was ready.
			milestones.seedFromDeepestLevel();
		}

		if (RunWatcher.loadsScene(state))
		{
			combat.sceneCleared();
		}

		runs.gameStateChanged(state);

		// Ticks stop at the login screen, so refresh now.
		feed.refreshLive();
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		runs.profileChanged();
		loadCharacter();
	}

	@Subscribe
	public void onNpcSpawned(NpcSpawned event)
	{
		if (isDoomBoss(event.getNpc().getId()))
		{
			combat.bossSpawned(event.getNpc());
			runs.bossSpawned();
		}
	}

	@Subscribe
	public void onNpcDespawned(NpcDespawned event)
	{
		if (isDoomBoss(event.getNpc().getId()))
		{
			runs.bossDespawned();
		}

		combat.npcDespawned(event.getNpc());
	}

	static boolean isDoomBoss(int npcId)
	{
		return npcId == NpcID.DOM_BOSS || npcId == NpcID.DOM_BOSS_SHIELDED
			|| npcId == NpcID.DOM_BOSS_BURROWED;
	}

	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		combat.actorDeath(event);

		if (event.getActor() == client.getLocalPlayer())
		{
			runs.playerDied();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		runs.claims.itemContainerChanged(event);
		combat.itemContainerChanged(event);
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		runs.claims.menuOptionClicked(event);
		combat.menuOptionClicked(event);
	}

	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		runs.claims.scriptPreFired(event);
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		combat.hitsplatApplied(event);
	}

	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		combat.animationChanged(event);
	}

	@Subscribe
	public void onGraphicChanged(GraphicChanged event)
	{
		combat.graphicChanged(event);
	}

	@Subscribe
	public void onProjectileMoved(ProjectileMoved event)
	{
		combat.projectileMoved(event);
	}

	@Subscribe
	public void onFakeXpDrop(FakeXpDrop event)
	{
		combat.fakeXpDrop(event);
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!DoomMetricsConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}

		// Config changes arrive on the thread that made them; the table and the run are the client
		// thread's.
		switch (event.getKey())
		{
			case "hideEmptyCounters":
				feed.hideEmptyChanged();
				break;

			// The milestone table marks the target's row and the resets card follows it.
			case "targetDelve":
				clientThread.invoke(feed::refreshTable);
				break;

			case "ignoreAfkTime":
			case "afkMinutes":
				clientThread.invoke(runs::afkChanged);
				break;

			default:
		}
	}

	/** The overlay's Clear, and the same one on the infobox for when the overlay is not drawn. */
	@Subscribe
	public void onOverlayMenuClicked(OverlayMenuClicked event)
	{
		if (event.getOverlay() == overlay && CLEAR_OPTION.equals(event.getEntry().getOption()))
		{
			archive.clear();
			feed.refreshLive();
		}
	}

	@Subscribe
	public void onInfoBoxMenuClicked(InfoBoxMenuClicked event)
	{
		if (event.getInfoBox() == infoBox && CLEAR_OPTION.equals(event.getEntry().getOption()))
		{
			archive.clear();
			feed.refreshLive();
		}
	}
}
