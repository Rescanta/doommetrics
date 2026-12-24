package com.rescanta.doommetrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

/**
 * Ten minutes at a time of real fights, as the plugin logged them, put through the counters. What
 * is counted has to stay what it was checked to be, and the damage has to be what the game paid
 * hitpoints experience for, which the counters don't look at.
 */
@RunWith(Parameterized.class)
public class RecordedFightTest
{
	/** By the most hitpoints the boss has on a delve: hitpoints experience for a point of damage. */
	private static final Map<Integer, Double> RATES = new HashMap<>();

	static
	{
		double[][] rates = {{525, 1.625}, {550, 1.65}, {575, 1.65}, {600, 1.675}, {625, 1.675},
			{650, 1.7}, {675, 1.7}};

		for (double[] rate : rates)
		{
			RATES.put((int) rate[0], rate[1] * 4 / 3);
		}
	}

	private static final Pattern MADE = Pattern.compile("made at (\\d+)$");

	@Parameterized.Parameters(name = "{0}")
	public static Object[] fights()
	{
		return new Object[]{"scythe", "staves-and-blowpipe", "godsword-and-halberd", "burns",
			"shield-storage"};
	}

	private final String name;
	private final Map<Integer, FightTick> ticks = new HashMap<>();
	private final List<String> counted = new ArrayList<>();

	/** The damage counted for each attack, by the tick it was made on. */
	private final Map<Integer, Integer> damage = new HashMap<>();

	/** Attacks with a hit on a tick the boss died on, which is cut down to what it had left. */
	private final Set<Integer> cutShort = new HashSet<>();

	public RecordedFightTest(String name) throws IOException
	{
		this.name = name;

		CombatTracker tracker = new CombatTracker(this::count);
		Gson gson = new Gson();

		for (String line : lines(new GZIPInputStream(resource(name + ".jsonl.gz"))))
		{
			FightTick tick = gson.fromJson(line, FightTick.class);
			ticks.put(tick.tick, tick);
			tracker.next(tick);
		}
	}

	private void count(CombatMetric metric, int amount, int tick, String why)
	{
		counted.add(tick + " " + metric.key() + " " + amount);

		Matcher made = MADE.matcher(why);
		boolean bonus = why.startsWith("punish") && !why.endsWith("made at " + (tick - 1));

		// Neither a bonus hit nor Blood Sacrifice earns any.
		if (metric.unit() == CombatMetric.Unit.DAMAGE && made.find() && !bonus
			&& !why.contains("sacrifice"))
		{
			int from = Integer.parseInt(made.group(1));
			damage.merge(from, amount, Integer::sum);

			if (!ticks.get(tick).deaths.isEmpty())
			{
				cutShort.add(from);
			}
		}
	}

	private static List<String> lines(InputStream file) throws IOException
	{
		try (BufferedReader reader = new BufferedReader(
			new InputStreamReader(file, StandardCharsets.UTF_8)))
		{
			return reader.lines().collect(Collectors.toList());
		}
	}

	private static InputStream resource(String file)
	{
		return RecordedFightTest.class.getResourceAsStream("/fights/" + file);
	}

	@Test
	public void theCountStaysWhatItWas() throws IOException
	{
		assertEquals(String.join("\n", lines(resource(name + ".txt"))), String.join("\n", counted));
	}

	@Test
	public void theDamageIsWhatExperienceWasPaidFor()
	{
		assertTrue("nothing to check", damage.size() > cutShort.size());

		damage.forEach((made, amount) ->
		{
			FightTick tick = ticks.get(made);
			double paid = tick.experience / RATES.get(tick.bossHitpoints);

			assertTrue(made + ": " + amount + " for " + paid, amount <= paid + 1);
			assertTrue(made + ": " + amount + " for " + paid,
				amount >= paid - 1 || cutShort.contains(made));
		});
	}
}
