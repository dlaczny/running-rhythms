package com.dlaczny.runningrhythms.domain

/** The English text of [Guide]; the Polish text stays in Guide.kt. Same section ids, same numbers. */
internal val guideEn: List<GuideSection> = listOf(
    GuideSection(
        "idea", "How it works", "Continuous training from one race to the next.",
        listOf(
            "Running Rhythms builds a running plan around your races and carries you from one to the next. After a race there is a short spell of easier running, then preparation for the next one.",
            "Everything lives on your phone: the plan, your runs and your settings. There is no account and no server. Garmin is used to pull in your runs and fitness and to send workouts to your watch.",
            "The plan adapts to you in three places: when it is built (your fitness and your days), whenever your races change (regeneration), and when you move or skip a workout.",
        ),
    ),
    GuideSection(
        "races", "Races", "Goal races or training races. The plan is built around the goal races.",
        listOf(
            "The Races tab holds all your races: 5 km, 10 km, half marathon and marathon. You mark each one as a \"goal race\" or a \"training race\".",
            "• Goal race: the plan builds your fitness for that race and finishes with a taper. You can set a goal time as a minimum plan: when it is faster than your fitness, you train at goal pace, and when it is slower, at the pace your fitness gives.",
            "• Training race: no dedicated preparation. It replaces the long run in its week. A few days before (at least 4) there is a short session at race pace (Race Pace Primer), the last days before the race are easy, and after it there is only easy running. The week after a training half marathon or marathon is a lighter one.",
            "• A training half marathon is run mostly at marathon pace, with the last 5 km at half marathon pace if you feel good. A training marathon is run at marathon pace. 5 and 10 km as hard as you feel like.",
            "The plan covers at most 104 weeks (2 years). A race beyond that waits in the list as \"outside the plan\" and joins the plan when you regenerate and it is closer.",
            "There can be one race in a week.",
        ),
    ),
    GuideSection(
        "regenerate", "Regenerating the plan", "After every change to your races the plan has to be recalculated.",
        listOf(
            "When you add, change or delete a race, a \"Regenerate\" bar appears at the bottom. Until you recalculate, the plan stays as it was.",
            "Regenerating changes only the days from today on. Completed runs and history stay. If today's workout is already done, the new plan starts tomorrow.",
            "Workouts that were already on your watch are removed from your Garmin calendar by the app, and new ones are sent in their place for the same days.",
            "On regeneration the paces come from your current fitness in the plan, not from your fitness months ago.",
            "When no upcoming race is left, the app suggests a target to improve on: you choose a distance and it offers a time about 2.5% faster than your current one (e.g. half marathon 1:45:00 → 1:42:30) with a date 8–16 weeks of preparation away.",
        ),
    ),
    GuideSection(
        "cycle", "Cycle phases", "Base, build, peak, taper, then recovery.",
        listOf(
            "Every cycle towards a goal race has these phases:",
            "• Base: easy running, strides, some steady running and hills once a week (a hill session one week, short hill sprints after an easy run the next). About 40% of the weeks before the taper (25% in later cycles, because fitness carries over from the previous one).",
            "• Build: threshold paces, intervals and race pace are added. Hills stay as short sprints every few weeks.",
            "• Peak: about 20% of the weeks, the training most specific to the distance.",
            "• Taper: 1 week for 5 km, 2 weeks for 10 km and half marathon, 3 weeks for the marathon. Volume drops, one short session a week at race pace stays.",
            "• Recovery after a race, easy running only: one week after 10 km, two after a half marathon, three after a marathon (no running in the first three days). After 5 km you carry straight on. When the next race is close, recovery is shorter.",
        ),
    ),
    GuideSection(
        "volume", "Mileage", "At most +10% a week, a lighter week every 4th week.",
        listOf(
            "It starts from your current weekly mileage from the wizard (at least 10 km).",
            "• Each building week is at most +10% over the previous one.",
            "• Every 4th week is lighter, about 80% of the volume. The weeks are counted back from the taper, so the last three hard weeks are never cut short.",
            "• The peak depends on distance and level (Beginner / Regular / Advanced): 5 km 28/40/55 km, 10 km 32/45/65 km, half marathon 38/52/72 km, marathon 42/50/80 km. The workouts of a week add up to its planned mileage.",
            "• Taper as a share of peak volume: 5 km 60%; 10 km 70% and 55%; half marathon 75% and 50%; marathon 80%, 65% and 45%.",
            "• Recovery: 70% after 10 km, 60% and 80% after a half marathon, 30%, 50% and 70% after a marathon. The next cycle starts at 90% of the level before the race and returns to all of it.",
            "The long run grows by at most 10% and 1.5 km a week. It stays under half the week (58% late in marathon preparation) and under about 3 hours. Limits: 5 km 12 km, 10 km 16 km, half marathon 21 km, marathon 32 km (about 30 km for beginners).",
            "After time off or a break, the first week has about 80% of the volume and easy running only.",
        ),
    ),
    GuideSection(
        "paces", "Paces and VDOT", "All paces come from your times.",
        listOf(
            "VDOT is coach Jack Daniels' fitness index: a single number (usually 30–85) calculated from a result at any distance. All the pace zones follow from it.",
            "• Easy (E), marathon (M), half marathon, threshold (T), 10 km, 5 km, interval (I) and fast reps (R).",
            "The app keeps two sources of fitness:",
            "• Speed, from a 5 or 10 km result: sets threshold, 10 km, 5 km, interval and rep paces.",
            "• Endurance, from a half marathon or marathon: sets easy, marathon and half marathon paces.",
            "If you give only one time, I work out the other source from the same VDOT. That way a fast 10 km does not inflate marathon pace without the mileage to back it up.",
            "Across the plan I assume steady progress: each building week adds +0.15 VDOT for a beginner, +0.1 for \"Regular\", +0.06 for advanced, at most +4 in total. Paces get slightly faster from week to week.",
            "A goal time is a minimum plan. If it is faster than your fitness, race pace in that cycle is the goal pace. If your fitness already gives a faster pace, the plan stays with your fitness and does not slow down to the goal. The other zones are always calculated from fitness.",
            "Limitations: VDOT assumes you are prepared for the distance. It does not account for heat, elevation or fatigue, so on such days run by feel.",
            "Predictions on the Today screen: \"today\" is the time from your current fitness, and \"on race day\" is the estimate after completing the plan. For the marathon I take the slower of two results: VDOT or the Tandy formula (2011), which works out the time from your average mileage and pace over the 8 weeks before the race. VDOT assumes high mileage, so with low volume it would be too optimistic. The marathon forecast also has a range of ±4%, because both formulas can miss by several minutes or more.",
        ),
    ),
    GuideSection(
        "level", "Experience level", "Changes volume and the number of hard sessions, not paces.",
        listOf(
            "The wizard suggests a level from Garmin: advanced means 50+ km and 5+ runs a week on average, beginner means under 15 km or under 2.5 runs.",
            "• Peak mileage: see \"Mileage\".",
            "• Hard sessions: beginners at most 1 a week, everyone else at most 2. A long run with faster parts counts as a hard session.",
            "• The length of hard sessions follows the week's mileage, so it grows with it. For a beginner it is 20% smaller.",
            "• Beginners get a shorter warm-up (1.5 instead of 2 km), a shortest run of 3 instead of 5 km and a shorter longest run up to the marathon.",
            "Level does not change paces: those always come from your times.",
        ),
    ),
    GuideSection(
        "week", "Training week", "Hard days are not next to each other, the long run on your chosen day.",
        listOf(
            "You choose your running days and the long run day. Hard sessions land on days away from the long run and from each other, the rest is easy running. At most about 20% of the kilometres are faster than easy in the base phase, 25% in the build and 30% in the peak before a half marathon or marathon. Below 15 km a week there are only easy runs with strides.",
            "The weekly summary (Progress → Weekly summary) shows what you did and missed, planned and actual mileage, deviations from the plan according to Garmin and the change in the marathon forecast. It is a forecast from the plan model, not a measurement.",
            "You can run differently every other week, e.g. alternating 4 and 3 days. The long run is in every week. In a week with fewer days the volume is a bit lower (about 80% with 3 days instead of 4) and there may be fewer hard sessions.",
            "Easy runs sometimes have strides or short hill sprints at the end. In the build and peak some long runs have faster parts or a stronger finish; the others are easy throughout.",
            "You can move a workout to another day (if something is already there, they swap places) or skip it. A Garmin run links itself to the workout of that day.",
        ),
    ),
    GuideSection(
        "best-hour", "Best hour for a run", "When to go out: weather, daylight and your calendar.",
        listOf(
            "The workout notification suggests an hour. First I rule out busy times in your calendar and storms, then I look for a dry hour in daylight. In the heat I pick cooler hours, preferably around sunset.",
            "• Start by entering your town: Settings → Best hour for a run. GPS is not needed.",
            "• When early morning is clearly best, I tell you the evening before, at the time of the “Tomorrow's workout” notification, even when that one is off.",
            "• The calendar is off by default and needs Android's permission. I read only the times of events, never their titles.",
            "• Without internet I use the last forecast if it is less than 14 hours old. Forecasts come from Open-Meteo.com (CC BY 4.0).",
        ),
    ),
    GuideSection(
        "garmin", "Garmin", "Runs, fitness and sending workouts to your watch.",
        listOf(
            "You log in once. The app does not store your password, only a login token, encrypted on your phone.",
            "• New runs download by themselves when you open the app (at most once an hour), before the weekly plan check and, on workout days, in the background about every hour until 10 pm until your run arrives. The background check works while the “Workout done” notification is on. You can also use Sync in Settings.",
            "• From Garmin I pull your runs (distance, time, heart rate), the watch's race predictions, VO2max, personal records and heart rate zones.",
            "• From the runs of recent weeks the wizard works out your mileage, number of runs, longest run and best times. The watch's predictions are used automatically only when you have not run the race distance in the last 6 months, because they can be optimistic.",
            "• Personal records from your whole Garmin history show in the wizard and in Progress, but they do not feed into level and paces: only the last six months count.",
            "• You send workouts to the watch one at a time or a whole week. They land in your Garmin Connect calendar with steps and paces. When the plan changes, workouts already sent are updated by themselves. In the Garmin settings you can turn on sending the coming days automatically.",
        ),
    ),
    GuideSection(
        "support", "Strength and mobility", "Short sessions beside your running, matched to your equipment.",
        listOf(
            "Two sessions a week, about 20 minutes each: strength and mobility. They go on days where they do not get in the way of hard workouts and the long run. You can turn them off in Settings.",
            "• Mark what you have at home (bands, dumbbells, kettlebell, step, roller) and the exercises follow. Without equipment everything uses your body weight.",
            "• Every exercise has an animation, cues and a button that searches for a video on YouTube. The animations work offline.",
            "• Swap an exercise that does not suit you for another one from the same group. Changed and completed sessions are kept when the plan is recalculated.",
        ),
    ),
    GuideSection(
        "ai", "AI and Host server", "AI can read and change the plan when you turn the server on.",
        listOf(
            "The Host server runs only while its screen is open, on your Wi-Fi network, with a secret token. It gives AI (e.g. Claude on your computer) access through MCP and an API.",
            "• AI can change future workouts, races and goals, and regenerate the plan.",
            "• AI also changes training settings: running days, level, current result (paces) and time off. The plan is then recalculated from today.",
            "• AI compares a completed workout with the Garmin run (distance, paces, steps), sees skipped workouts and can move them to a free day or skip them.",
            "• AI reads the weekly summary: what was done and missed, planned and actual mileage and the change in the marathon forecast.",
            "• Workouts changed by hand (swaps, edits) are kept when the plan is recalculated; the app and AI ask before overwriting them.",
            "• Completed runs, history and the Garmin connection are read-only.",
            "Every AI change goes into the change history (Settings, Change history), and so do your own regenerated plans and moves. You can undo any entry: that also undoes all later changes.",
        ),
    ),
    GuideSection(
        "data", "Your data", "Everything stays on your phone.",
        listOf(
            "The plan, runs, races and settings are only on your phone. The app has no account and sends nothing anywhere except Garmin (and AI, when you turn on the Host server yourself).",
            "A Google Drive backup is planned.",
        ),
    ),
)
