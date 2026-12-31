# Doom of Mokhaiotl Metrics

Times every delve in a Doom of Mokhaiotl run, shows your deep delve completions per hour, counts
what your gear gave back while you were down there, breaks a run down delve by delve in a window
of its own, and keeps a lifetime record of every tenth delve you have reached.

## How delves are timed

The game announces both ends of every delve in chat, with the delve number and the fight length to
a tenth of a second. The plugin works from those lines, so its times agree with the game's own.

- **A run starts** when you drop into delve 1, at the moment the game starts its own clock.
- **A delve's time** runs from the previous clear to this one. Restocking and dropping down the
  hole count towards the delve they come before, so the delves add up to the run time.
- **A run ends** when you die, claim the loot, or leave. Its time is the time through the last
  delve you cleared: dying part way into a delve costs you nothing already done.
- **A lost connection** does not end the run. Back within a few seconds, it carries on. Gone
  longer, the game puts you outside and the run ends where you were last seen.
- **Turning the plugin off and on** in the middle of a run carries it on too.

A run the plugin joined part way through labels its timer `Time*`, because its start is a guess.
The delve it joined on is left out of the pace.

### The two paces

| Mode | Formula | Answers |
|---|---|---|
| **Deep pace** (default) | `3600 / mean(delve 9+ times)` | How fast are my deep delves right now |
| **Full pace** | `deep delves (8+) / total run time` | How many deep delves an hour am I actually completing |

Delve 8 counts as deep for Full pace, but is left out of the Deep pace average because the boss has
a different amount of health there.

Take a run to delve 20 where delves 1-7 took 8:00, delve 8 took 2:00 and delves 9-20 took 18:00.
Deep pace is `40.0/hr`: twelve delves at 1:30 each. Full pace is `27.9/hr`: thirteen deep delves
over the full 28:00.

### Time away

With **Ignore AFK time** on, a wait for the boss of **AFK after** minutes or more (3 by default) is
counted as 1 minute. The wait runs from a clear, or from walking in, until the next boss appears. A
fight is never a wait, however long it takes. The run time, both paces, the prediction and the side
panel's session time all leave the same time out.

## Overlay

```
Doom Metrics
Delve             14
Time           21:40
Deep pace    40.0/hr
Target            50
Total        1:15:40
[=====---------------]
```

Each row can be turned off. When the run ends the overlay stays for 30 minutes, and a death is
written in red. Right click it and pick **Clear** to dismiss it early.

**Display** set to `Infobox` replaces the overlay with one square and one figure, picked with
**Infobox figure**: the delve, the run timer, the pace, the time to your target, the predicted run
time, any counter, or a heading's total. Long figures are shortened, and the tooltip has them in
full. `Off` draws nothing over the game; everything is still timed and counted.

### The delve you are aiming for

**Show target delve** adds the delve you set and a prediction for it, on the overlay and in the
side panel. `Total` is what the whole run will have taken when it gets there, `To go` is how much
longer that is; **Prediction** picks which are shown.

The prediction goes by this run's average delve 9+ time, so it reads `-` until you clear delve 9.
Delves get slower the deeper they go, so a distant target reads short. Reaching the target is always
announced in chat.

## Counters

The plugin counts what your gear and spellbook gave back, under three headings. The side panel and
the run detail window always have them; the overlay draws only what you ask of it.

| Heading | Counters |
|---|---|
| Healing | Blood barrage, ancient godsword, blowpipe, Saradomin godsword |
| Prayer restored | Eldritch staff, Saradomin godsword |
| Spec & punish damage | Zaryte crossbow, scythe of vitur, noxious halberd, crystal halberd |

Other healing spells, other specs and punishes with other melee weapons have no counter of their
own, but are part of their **heading's total**. The heading's tooltip says how much of it they are.

**Healing**, **Prayer** and **Damage** each pick how their heading is drawn on the overlay: `Off`,
`Total` for one line, or `Each` for a line per counter. **Counter style** leads the lines with names
or icons, or puts two icons to a line. A counter that has just gained shows the gain for five ticks
before going back to its total. A counter still at 0 is left out unless you untick **Hide counters
at 0**.

### How things are counted

The game does not say what caused a hit or a heal, but it is consistent about when each one comes.
The plugin writes down every attack as you make it, with the tick its hits are due, and credits a
hit or a heal only to something that was due then. **What nothing explains is left out**, so every
figure is a floor: never more than your gear really gave you.

**Specs.** What the special attack itself hit for, on the boss only, standing or burrowed. A spec
into its shield, a larva or volatile earth adds no damage. Auto-attacks before and after are not
counted. Burns from a spec are, for as long as they last.

**Punishes.** When the boss prays against magic and ranged, or begins its beam, the melee swing that
answers it is counted in full under the weapon that swung, specs included. A swing into the prayer
also brings one bonus hit for each of its own, sized by your strength bonus, and those are counted
too. Two other things hurt the boss with the same kind of hitsplat and are not: a larva going off
next to it, and the damage its shield stored up, which lands in one go shortly after the shield
drops.

**Heals and prayer.** Credited on the tick they are due after the spell or spec. Food and potions
taken on the same tick are taken out by what they give at your levels, and so are natural
regeneration, the prayer regeneration potion and the Falador shield's prayer refill.

## Chat

```
Doom delve 20 cleared, run time: 28:00, deep pace: 40.0/hr.
Doom target delve 50 reached! Run time: 1:14:20, deep pace: 38.4/hr.
Doom run over (died): cleared delve 20 in 28:00, full pace: 27.9/hr.
```

**Chat every N delves** posts the first on every multiple of N from delve 8 on; 0 turns it off.
**Announce run end** posts the last, which always gives the run's full pace.

## Side panel

- **Current run** - the overlay's figures, and whether the run is live, ended or died.
- **Session & lifetime** - your full pace and deep delves this session and over everything the
  character has ever done, with a bar to compare the two. A session lasts until you close the
  client, change character or press **Reset session**. Time logged out is not part of it.
- **Combat** - the counters, for the session or for the character's lifetime. Click a heading to
  fold it down to its total. **Show all** brings back the counters still at 0.
- **Delve runs** - how your runs to one milestone are going: your **Target delve** rounded down to a
  multiple of 10. It shows the average and best time to clear it, how many runs did, how many this
  session, and how the latest ten compare with the average.
- **Milestones** - every tenth delve you have cleared, with how often (**KC**) and the shortest time
  from the start of a run (**PB**). A best beaten since the client started is green.
- **Last run** and **Best run** - open the run detail window.
- **Reset session** - starts the session over and drops the run in progress, after asking. Lifetime
  figures and milestones stay, including delves that run already cleared.

Lifetime figures and milestones are kept for each character, and are added to at every clear, so
closing the client in the middle of a run loses nothing already cleared.

Rows up to the deepest delve the game remembers are filled in without a KC or PB the first time a
character logs in. A run joined part way through still counts towards KC, but its time is measured
from your login, which can only make it too long: it never sets a best you did not earn.

## Run detail

One run in a window of its own: the one you are on or the last one that ended, or your deepest.
Both are kept on disk, so they are still there after a restart.

The upper plot has a line for each counter over the delves of the run. The strip under it has each
delve's full time and kill time. Point at a delve to read its figures in the column on the left.

- **Sources** draws a line for each counter, **Grouped** one for each heading.
- Point at a counter's name to bring its line forward. Click it to take the line off.
- Past eighty delves each line becomes a rolling average, with the exact line faint behind it.

Here a delve is the kill and then getting ready for the next one, so the wait after a kill is on
the delve just killed. Everywhere else it counts towards the next delve, so that a delve's time is
known the moment it is cleared. Over a run the two come to the same.

## Files

Finished runs are written to `.runelite/doommetrics/`, one file per character with a line per run:
when it ended and how, how deep it got, how long it took and what the counters recorded. Nothing
reads that history back; it is there because a run cannot be recovered once it is over. The last
and best runs are kept beside it in full.

## Development

```
./gradlew check          run the suite
./gradlew preview        the overlay, panel, detail window and chat, with no game under them
./gradlew previewShots   a picture of every one of those states, into build/preview
```

Everything the fight is judged by is gathered into one plain record a tick, `FightTick`, and the
counting reads nothing else. **Debug logging** writes each record to the client log, so any fight
can be put through the counters again without the game:

- `src/test/resources/fights` holds stretches of real fights, and what they should come to.
- `SimulatedFightTest` makes up fights where the answer is known and checks that nothing is ever
  counted that should not be.
- `src/test/resources/logs` holds the game's own messages from several trips, and what each Doom
  varplayer means.

## License

BSD-2-Clause.
