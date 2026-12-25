package com.dlaczny.runningrhythms.domain

import com.dlaczny.runningrhythms.domain.motion.Motions
import com.dlaczny.runningrhythms.domain.motion.Muscle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Things to train with that the runner may have at home. Without any, every session is bodyweight only. */
@Serializable
enum class Equipment(val key: String, private val en: String, private val pl: String) {
    @SerialName("mini_band") MINI_BAND("mini_band", "Mini band (loop)", "Mini guma (pętla)"),
    @SerialName("long_band") LONG_BAND("long_band", "Long resistance band", "Długa guma oporowa"),
    @SerialName("dumbbells") DUMBBELLS("dumbbells", "Dumbbells", "Hantle"),
    @SerialName("kettlebell") KETTLEBELL("kettlebell", "Kettlebell", "Kettlebell"),
    @SerialName("step") STEP("step", "Step, bench or sturdy box", "Stopień, ławka lub skrzynia"),
    @SerialName("roller") ROLLER("roller", "Foam roller", "Wałek (roller)");

    fun label(lang: Lang): String = if (lang == Lang.PL) pl else en

    companion object {
        fun of(key: String): Equipment? = entries.firstOrNull { it.key == key }
    }
}

/** The part of a session an exercise fills. A session takes one exercise per slot. */
enum class Slot { SQUAT, LUNGE, HINGE, GLUTES, CALVES, CORE, STABILITY, HIPS, UPPER, SPINE, HIP_FRONT, THIGHS, HAMSTRINGS, ANKLES, HIP_OPENER }

/** Whether the numbers count for one leg, one side or the whole body. */
enum class Per { BODY, LEG, SIDE }

/** One exercise of the catalogue. Its animation is [Motions.of] its [id]. */
class ExerciseDef internal constructor(
    val id: String,
    val kind: SupportKind,
    val slot: Slot,
    private val en: String,
    private val pl: String,
    val sets: Int,
    /** Repetitions, or null when it is held for [seconds]. */
    val reps: Int?,
    val seconds: Int?,
    val per: Per,
    /** Any one of these is enough; empty means bodyweight. */
    val needs: Set<Equipment>,
    /** The bodyweight version this one replaces when the runner has the equipment. */
    val replaces: String?,
    private val cuesEn: List<String>,
    private val cuesPl: List<String>,
) {
    fun name(lang: Lang): String = if (lang == Lang.PL) pl else en
    /** How to do it, step by step; [singleWeight] for a runner who has one weight and not a pair. */
    fun cues(lang: Lang, singleWeight: Boolean = false): List<String> {
        val cues = if (lang == Lang.PL) cuesPl else cuesEn
        val one = Exercises.withOneWeight[id]?.takeIf { singleWeight } ?: return cues
        return cues.mapIndexed { i, c -> if (i == one.step) (if (lang == Lang.PL) one.pl else one.en) else c }
    }
    val muscles: Set<Muscle> get() = Motions.of(id)?.muscles.orEmpty()
    fun fits(have: Collection<Equipment>): Boolean = needs.isEmpty() || needs.any { it in have }

    /** "3 × 12 per leg", with [setCount] sets. */
    fun dose(lang: Lang, setCount: Int = sets): String {
        val size = if (reps != null) "$reps" else "$seconds s"
        val each = when (per) {
            Per.BODY -> ""
            Per.LEG -> if (lang == Lang.PL) " na nogę" else " per leg"
            Per.SIDE -> if (lang == Lang.PL) " na stronę" else " per side"
        }
        return "$setCount × $size$each"
    }

    /** Roughly how long it takes with the breaks, seconds. */
    fun estimate(setCount: Int = sets): Int {
        val once = (reps?.let { it * 3 } ?: seconds ?: 30) * (if (per == Per.BODY) 1 else 2)
        return setCount * (once + if (kind == SupportKind.STRENGTH) 40 else 15) + 20
    }

    /** A video search for this exercise, for "watch a video". */
    fun videoUrl(lang: Lang): String =
        "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(name(lang) + if (lang == Lang.PL) " ćwiczenie technika" else " exercise technique", "UTF-8")
}

fun Muscle.label(lang: Lang): String = when (this) {
    Muscle.QUADS -> if (lang == Lang.PL) "przód uda" else "quads"
    Muscle.HAMSTRINGS -> if (lang == Lang.PL) "tył uda" else "hamstrings"
    Muscle.GLUTES -> if (lang == Lang.PL) "pośladki" else "glutes"
    Muscle.HIP_SIDE -> if (lang == Lang.PL) "bok biodra" else "side of the hip"
    Muscle.ADDUCTORS -> if (lang == Lang.PL) "przywodziciele" else "inner thigh"
    Muscle.HIP_FLEXORS -> if (lang == Lang.PL) "zginacze biodra" else "hip flexors"
    Muscle.CALVES -> if (lang == Lang.PL) "łydki" else "calves"
    Muscle.SHINS -> if (lang == Lang.PL) "piszczele" else "shins"
    Muscle.CORE -> if (lang == Lang.PL) "brzuch" else "core"
    Muscle.OBLIQUES -> if (lang == Lang.PL) "skośne brzucha" else "obliques"
    Muscle.LOWER_BACK -> if (lang == Lang.PL) "dolne plecy" else "lower back"
    Muscle.UPPER_BACK -> if (lang == Lang.PL) "górne plecy" else "upper back"
    Muscle.CHEST -> if (lang == Lang.PL) "klatka piersiowa" else "chest"
    Muscle.SHOULDERS -> if (lang == Lang.PL) "barki" else "shoulders"
    Muscle.ARMS -> if (lang == Lang.PL) "ramiona" else "arms"
}

/** Strength and mobility exercises picked for runners, each with an animation, instructions and what it needs. */
object Exercises {
    fun find(id: String?): ExerciseDef? = byId[id]

    /** Every exercise of [kind] that can be done with [have]. */
    fun available(kind: SupportKind, have: Collection<Equipment>): List<ExerciseDef> = all.filter { it.kind == kind && it.fits(have) }

    /**
     * The exercises to rotate through in [slot]: those that use the runner's equipment first, and without
     * the easier versions they replace.
     */
    fun rotation(slot: Slot, have: Collection<Equipment>): List<ExerciseDef> {
        val fit = all.filter { it.slot == slot && it.fits(have) }
        val replaced = fit.mapNotNull { it.replaces }.toSet()
        return fit.filter { it.id !in replaced }.sortedBy { it.needs.isEmpty() }
    }

    /** What could be done instead of [id] with [have]: the same slot first, then the rest that works the same muscles. */
    fun alternatives(id: String, have: Collection<Equipment>): List<ExerciseDef> {
        val e = find(id) ?: return emptyList()
        val others = available(e.kind, have).filter { it.id != id }
        val same = others.filter { it.slot == e.slot }
        return same + others.filter { it.slot != e.slot && it.muscles.any { m -> m in e.muscles } }.sortedByDescending { it.muscles.count { m -> m in e.muscles } }.take((6 - same.size).coerceAtLeast(0))
    }

    private fun s(
        id: String, slot: Slot, en: String, pl: String, sets: Int, reps: Int?, sec: Int?, per: Per, cuesEn: List<String>, cuesPl: List<String>,
        needs: Set<Equipment> = emptySet(), replaces: String? = null,
    ) = ExerciseDef(id, SupportKind.STRENGTH, slot, en, pl, sets, reps, sec, per, needs, replaces, cuesEn, cuesPl)

    private fun m(
        id: String, slot: Slot, en: String, pl: String, sets: Int, reps: Int?, sec: Int?, per: Per, cuesEn: List<String>, cuesPl: List<String>,
        needs: Set<Equipment> = emptySet(), replaces: String? = null,
    ) = ExerciseDef(id, SupportKind.MOBILITY, slot, en, pl, sets, reps, sec, per, needs, replaces, cuesEn, cuesPl)

    /** For exercises shown with a pair of weights: the step that differs with just one. */
    internal class OneWeight(val step: Int, val en: String, val pl: String)

    internal val withOneWeight = mapOf(
        "weighted_lunge" to OneWeight(0, "Hold the weight with both hands at your chest, elbows down.", "Trzymaj ciężar oburącz przy klatce, łokcie w dole."),
        "romanian_deadlift" to OneWeight(1, "Hold the weight with both hands and keep it close to your legs down to the shins.", "Trzymaj ciężar oburącz i prowadź go blisko nóg, do wysokości goleni."),
    )

    private val WEIGHT = setOf(Equipment.DUMBBELLS, Equipment.KETTLEBELL)

    val all: List<ExerciseDef> = listOf(
        // ---------- strength ----------
        s("squat", Slot.SQUAT, "Squat", "Przysiad", 3, 15, null, Per.BODY,
            listOf("Feet hip-width apart, toes slightly out.", "Sit back and down until your thighs are level with the floor.", "Heels stay down, knees follow the toes."),
            listOf("Stopy na szerokość bioder, palce lekko na zewnątrz.", "Schodź biodrami w tył i w dół, aż uda będą równolegle do podłogi.", "Pięty zostają na ziemi, kolana idą w stronę palców.")),
        s("goblet_squat", Slot.SQUAT, "Goblet squat", "Przysiad z ciężarem przy klatce", 3, 10, null, Per.BODY,
            listOf("Hold the weight upright against your chest.", "Go down slowly for two to three seconds, elbows between the knees.", "Push the floor away and stand up tall."),
            listOf("Trzymaj ciężar pionowo przy klatce piersiowej.", "Schodź powoli przez 2–3 sekundy, łokcie między kolana.", "Odepchnij podłogę i wyprostuj się do końca."), WEIGHT, "squat"),
        s("wall_sit", Slot.SQUAT, "Wall sit", "Krzesełko przy ścianie", 3, null, 40, Per.BODY,
            listOf("Back flat against the wall, knees at a right angle.", "Knees over the ankles, weight on the whole foot.", "Breathe calmly and hold."),
            listOf("Plecy płasko przy ścianie, kolana pod kątem prostym.", "Kolana nad kostkami, ciężar na całych stopach.", "Oddychaj spokojnie i trzymaj.")),
        s("reverse_lunge", Slot.LUNGE, "Reverse lunge", "Wykrok w tył", 3, 10, null, Per.LEG,
            listOf("Step back and lower the back knee just above the floor.", "The front shin stays nearly upright.", "Push through the front heel to come back."),
            listOf("Zrób krok w tył i opuść tylne kolano tuż nad podłogę.", "Przednia goleń zostaje prawie pionowo.", "Wróć, odpychając się przednią piętą.")),
        s("weighted_lunge", Slot.LUNGE, "Reverse lunge with weights", "Wykrok w tył z ciężarem", 3, 8, null, Per.LEG,
            listOf("Two weights hang at your sides; hold a single one with both hands at your chest.", "Step back and lower the back knee just above the floor.", "Push through the front heel to come back."),
            listOf("Dwa ciężary wiszą po bokach, a jeden trzymaj oburącz przy klatce.", "Zrób krok w tył i opuść tylne kolano tuż nad podłogę.", "Wróć, odpychając się przednią piętą."), WEIGHT, "reverse_lunge"),
        s("split_squat", Slot.LUNGE, "Bulgarian split squat", "Przysiad bułgarski", 3, 8, null, Per.LEG,
            listOf("Rest the top of the back foot on the bench.", "Lower straight down until the back knee is near the floor.", "Keep the weight on the front leg."),
            listOf("Oprzyj grzbiet tylnej stopy na ławce.", "Schodź pionowo w dół, aż tylne kolano będzie blisko podłogi.", "Ciężar trzymaj na przedniej nodze."), setOf(Equipment.STEP)),
        s("step_up", Slot.LUNGE, "Step-up with knee drive", "Wejście na stopień z kolanem w górę", 3, 10, null, Per.LEG,
            listOf("Put the whole foot on the step.", "Stand up with the front leg, do not push off the back foot.", "Drive the other knee up, then step down slowly."),
            listOf("Postaw całą stopę na stopniu.", "Wstań siłą przedniej nogi, nie odbijaj się tylną.", "Unieś drugie kolano, potem zejdź powoli."), setOf(Equipment.STEP)),
        s("lateral_lunge", Slot.LUNGE, "Lateral lunge", "Wykrok w bok", 3, 8, null, Per.SIDE,
            listOf("Take a wide step to the side and sit back into that hip.", "The other leg stays straight, both feet flat.", "Push off to return to the middle."),
            listOf("Zrób szeroki krok w bok i usiądź w tym biodrze.", "Druga noga zostaje prosta, obie stopy płasko.", "Odepchnij się i wróć do środka.")),
        s("single_leg_deadlift", Slot.HINGE, "Single-leg deadlift", "Martwy ciąg na jednej nodze", 3, 10, null, Per.LEG,
            listOf("Stand on one leg with a soft knee.", "Tip forward from the hip, the back leg rises in line with your body.", "Hips stay level, back stays flat."),
            listOf("Stań na jednej nodze z lekko ugiętym kolanem.", "Pochyl się z biodra, tylna noga unosi się w linii z tułowiem.", "Biodra równo, plecy proste.")),
        s("romanian_deadlift", Slot.HINGE, "Romanian deadlift", "Rumuński martwy ciąg", 3, 10, null, Per.BODY,
            listOf("Push the hips back, knees only slightly bent.", "The weights slide close to your legs down to the shins; hold a single one with both hands.", "Flat back all the way; squeeze the glutes at the top."),
            listOf("Cofaj biodra, kolana tylko lekko ugięte.", "Ciężary prowadź blisko nóg, do wysokości goleni; jeden trzymaj oburącz.", "Plecy cały czas proste, na górze napnij pośladki."), WEIGHT),
        s("band_deadlift", Slot.HINGE, "Deadlift with a band", "Martwy ciąg z gumą", 3, 12, null, Per.BODY,
            listOf("Stand on the band and hold its ends.", "Push the hips back with a flat back.", "Stand up against the band and squeeze the glutes."),
            listOf("Stań na gumie i złap jej końce.", "Cofnij biodra, plecy proste.", "Wyprostuj się przeciw gumie i napnij pośladki."), setOf(Equipment.LONG_BAND)),
        s("kettlebell_swing", Slot.HINGE, "Kettlebell swing", "Swing z kettlebellem", 4, 12, null, Per.BODY,
            listOf("Hike the bell back between your legs, flat back.", "Snap the hips forward; the arms only guide the bell.", "Stop at chest height and let it swing back."),
            listOf("Zamachnij odważnik w tył między nogi, plecy proste.", "Wyrzuć biodra w przód, ręce tylko prowadzą odważnik.", "Zatrzymaj go na wysokości klatki i pozwól mu opaść."), setOf(Equipment.KETTLEBELL)),
        s("glute_bridge", Slot.GLUTES, "Glute bridge", "Mostek biodrowy", 3, 15, null, Per.BODY,
            listOf("Lie on your back, heels close to your hips.", "Lift until shoulders, hips and knees make a line.", "Squeeze the glutes for a second at the top."),
            listOf("Połóż się na plecach, pięty blisko pośladków.", "Unieś biodra, aż barki, biodra i kolana będą w linii.", "Na górze napnij pośladki na sekundę.")),
        s("band_bridge", Slot.GLUTES, "Glute bridge with a band", "Mostek biodrowy z gumą", 3, 15, null, Per.BODY,
            listOf("Band just above the knees.", "Press the knees out against the band the whole time.", "Lift the hips and hold for a second."),
            listOf("Guma tuż nad kolanami.", "Cały czas rozpychaj gumę kolanami.", "Unieś biodra i przytrzymaj sekundę."), setOf(Equipment.MINI_BAND), "glute_bridge"),
        s("single_leg_bridge", Slot.GLUTES, "Single-leg glute bridge", "Mostek na jednej nodze", 3, 10, null, Per.LEG,
            listOf("One foot on the floor, the other leg straight.", "Lift the hips without letting one side drop.", "Lower slowly."),
            listOf("Jedna stopa na podłodze, druga noga wyprostowana.", "Unieś biodra tak, by żadna strona nie opadała.", "Opuszczaj powoli.")),
        s("calf_raise", Slot.CALVES, "Single-leg calf raise", "Wspięcia na jednej nodze", 3, 15, null, Per.LEG,
            listOf("Stand on one leg, fingers on the wall for balance.", "Rise as high as you can and pause.", "Lower for three seconds."),
            listOf("Stań na jednej nodze, palce na ścianie dla równowagi.", "Wejdź na palce jak najwyżej i zatrzymaj.", "Opuszczaj piętę przez 3 sekundy.")),
        s("calf_raise_step", Slot.CALVES, "Calf raise off a step", "Wspięcia na stopniu", 3, 12, null, Per.LEG,
            listOf("Ball of the foot on the edge of the step.", "Let the heel sink below the edge.", "Rise high, pause, lower for three seconds."),
            listOf("Przód stopy na krawędzi stopnia.", "Pozwól pięcie zejść poniżej krawędzi.", "Wejdź wysoko, zatrzymaj, opuszczaj przez 3 sekundy."), setOf(Equipment.STEP), "calf_raise"),
        s("soleus_raise", Slot.CALVES, "Bent-knee calf raise", "Wspięcia na ugiętych nogach", 3, 20, null, Per.BODY,
            listOf("Bend the knees and keep them bent.", "Raise the heels without straightening the legs.", "Works the deep calf muscle that carries you on long runs."),
            listOf("Ugnij kolana i utrzymaj ten kąt.", "Unoś pięty bez prostowania nóg.", "Pracuje głęboki mięsień łydki, ważny na długich biegach.")),
        s("tibialis_raise", Slot.CALVES, "Toe raise at the wall", "Unoszenie palców przy ścianie", 3, 20, null, Per.BODY,
            listOf("Lean your back on the wall, feet a step in front.", "Pull the toes up as high as you can.", "Lower slowly. Helps prevent shin pain."),
            listOf("Oprzyj plecy o ścianę, stopy krok przed nią.", "Unieś palce stóp jak najwyżej.", "Opuszczaj powoli. Pomaga zapobiegać bólom piszczeli.")),
        s("plank", Slot.CORE, "Plank", "Deska", 3, null, 40, Per.BODY,
            listOf("Elbows under the shoulders.", "One straight line from head to heels.", "Tighten the stomach and glutes, keep breathing."),
            listOf("Łokcie pod barkami.", "Jedna prosta linia od głowy do pięt.", "Napnij brzuch i pośladki, oddychaj.")),
        s("dead_bug", Slot.CORE, "Dead bug", "Martwy robak (dead bug)", 3, 8, null, Per.SIDE,
            listOf("Press the lower back into the floor.", "Slowly lower the opposite arm and leg.", "Only go as low as the back stays down."),
            listOf("Dociśnij dolne plecy do podłogi.", "Powoli opuszczaj przeciwną rękę i nogę.", "Schodź tylko tak nisko, jak plecy leżą na ziemi.")),
        s("hollow_hold", Slot.CORE, "Hollow hold", "Kołyska (hollow hold)", 3, null, 20, Per.BODY,
            listOf("Press the lower back down.", "Lift shoulders and straight legs a little off the floor.", "Too hard? Bend the knees."),
            listOf("Dociśnij dolne plecy.", "Unieś lekko barki i proste nogi.", "Za trudno? Ugnij kolana.")),
        s("side_plank", Slot.STABILITY, "Side plank", "Deska bokiem", 3, null, 30, Per.SIDE,
            listOf("Elbow under the shoulder, feet stacked.", "Lift the hips into a straight line.", "Do not let them sink."),
            listOf("Łokieć pod barkiem, stopy jedna na drugiej.", "Unieś biodra do prostej linii.", "Nie pozwól im opadać.")),
        s("bird_dog", Slot.STABILITY, "Bird dog", "Ptak–pies (bird dog)", 3, 8, null, Per.SIDE,
            listOf("On all fours, back flat like a table.", "Stretch out the opposite arm and leg.", "Pause for a second, hips level."),
            listOf("Klęk podparty, plecy płaskie jak stół.", "Wyprostuj przeciwną rękę i nogę.", "Zatrzymaj na sekundę, biodra równo.")),
        s("side_leg_raise", Slot.HIPS, "Side leg raise", "Unoszenie nogi w leżeniu bokiem", 3, 15, null, Per.SIDE,
            listOf("Lie on your side in one line.", "Lift the top leg, toes pointing forward.", "Lower slowly without rolling back."),
            listOf("Połóż się na boku w jednej linii.", "Unieś górną nogę, palce skierowane w przód.", "Opuszczaj powoli, nie odchylaj się w tył.")),
        s("clamshell", Slot.HIPS, "Clamshell", "Muszla", 3, 15, null, Per.SIDE,
            listOf("Lie on your side, knees bent, heels together.", "Open the top knee without rolling the hips.", "Close slowly."),
            listOf("Połóż się na boku, kolana ugięte, pięty razem.", "Otwórz górne kolano, nie obracając bioder.", "Zamykaj powoli.")),
        s("band_clamshell", Slot.HIPS, "Clamshell with a band", "Muszla z gumą", 3, 12, null, Per.SIDE,
            listOf("Band just above the knees.", "Open the top knee against the band.", "Pause at the top, close slowly."),
            listOf("Guma tuż nad kolanami.", "Otwórz górne kolano przeciw gumie.", "Zatrzymaj na górze, zamykaj powoli."), setOf(Equipment.MINI_BAND), "clamshell"),
        s("band_walk", Slot.HIPS, "Side steps with a band", "Kroki w bok z gumą", 3, 10, null, Per.SIDE,
            listOf("Band just above the knees, slight squat.", "Step to the side and keep the band tight.", "Knees stay over the feet, do not sway."),
            listOf("Guma tuż nad kolanami, lekki przysiad.", "Stawiaj kroki w bok i nie luzuj gumy.", "Kolana nad stopami, nie kołysz tułowiem."), setOf(Equipment.MINI_BAND), "side_leg_raise"),
        s("push_up", Slot.UPPER, "Push-up", "Pompka", 3, 10, null, Per.BODY,
            listOf("Hands under the shoulders, body in one line.", "Lower the chest close to the floor, elbows back.", "Too hard? Put your hands on a bench or the wall."),
            listOf("Dłonie pod barkami, ciało w jednej linii.", "Opuść klatkę blisko podłogi, łokcie w tył.", "Za trudno? Oprzyj dłonie o ławkę albo ścianę.")),
        s("band_row", Slot.UPPER, "Seated row with a band", "Wiosłowanie gumą w siadzie", 3, 12, null, Per.BODY,
            listOf("Sit tall, band around the soles.", "Pull the hands to your ribs, shoulder blades together.", "Let go slowly."),
            listOf("Usiądź prosto, guma wokół stóp.", "Przyciągnij dłonie do żeber, ściągnij łopatki.", "Wracaj powoli."), setOf(Equipment.LONG_BAND)),
        s("dumbbell_row", Slot.UPPER, "One-arm row", "Wiosłowanie jedną ręką", 3, 10, null, Per.SIDE,
            listOf("Lean forward, free hand on the thigh, flat back.", "Pull the weight to your hip.", "Lower until the arm is straight."),
            listOf("Pochyl się, wolna ręka na udzie, plecy proste.", "Przyciągnij ciężar do biodra.", "Opuszczaj do wyprostu ręki."), WEIGHT),

        // ---------- mobility ----------
        m("cat_cow", Slot.SPINE, "Cat–cow", "Koci grzbiet", 2, 10, null, Per.BODY,
            listOf("On all fours, hands under the shoulders.", "Breathe in: chest forward, look up.", "Breathe out: round the back, chin to chest."),
            listOf("Klęk podparty, dłonie pod barkami.", "Wdech: klatka w przód, spójrz w górę.", "Wydech: zaokrąglij plecy, broda do klatki.")),
        m("thoracic_rotation", Slot.SPINE, "Upper back rotation", "Rotacje w klęku podpartym", 2, 8, null, Per.SIDE,
            listOf("On all fours, hips stay still.", "Open one arm up to the ceiling.", "Follow the hand with your eyes."),
            listOf("Klęk podparty, biodra nieruchomo.", "Otwórz jedną rękę do sufitu.", "Prowadź wzrok za dłonią.")),
        m("cobra", Slot.SPINE, "Cobra", "Kobra", 2, 8, null, Per.BODY,
            listOf("Lie face down, hands under the shoulders.", "Push the chest up, hips stay on the floor.", "Shoulders away from the ears."),
            listOf("Połóż się na brzuchu, dłonie pod barkami.", "Unieś klatkę, biodra zostają na podłodze.", "Barki z dala od uszu.")),
        m("child_pose", Slot.SPINE, "Child's pose", "Pozycja dziecka", 2, null, 45, Per.BODY,
            listOf("From all fours sit back on your heels.", "Hands stay far in front.", "Breathe into the lower back."),
            listOf("Z klęku podpartego usiądź na piętach.", "Dłonie zostają daleko z przodu.", "Oddychaj w dolne plecy.")),
        m("roller_back", Slot.SPINE, "Upper back on the roller", "Rolowanie górnych pleców", 2, null, 60, Per.BODY,
            listOf("Roller under the shoulder blades, hands behind the head.", "Roll slowly between the shoulders and the ribs.", "Do not roll the lower back."),
            listOf("Wałek pod łopatkami, dłonie za głową.", "Roluj powoli od barków do żeber.", "Nie roluj dolnych pleców."), setOf(Equipment.ROLLER)),
        m("hip_flexor_stretch", Slot.HIP_FRONT, "Hip flexor stretch", "Rozciąganie zginaczy biodra", 2, null, 40, Per.SIDE,
            listOf("Kneel on one knee, squeeze that glute.", "Push the hips forward, body upright.", "You should feel the front of the hip."),
            listOf("Klęknij na jednym kolanie, napnij pośladek po tej stronie.", "Wypchnij biodra w przód, tułów prosto.", "Poczujesz przód biodra.")),
        m("worlds_greatest_stretch", Slot.HIP_FRONT, "World's greatest stretch", "Wykrok z rotacją tułowia", 2, 5, null, Per.SIDE,
            listOf("Long lunge, one hand on the floor by the front foot.", "Open the other arm to the ceiling.", "Keep the back leg straight."),
            listOf("Długi wykrok, jedna dłoń na podłodze przy stopie.", "Drugą rękę otwórz do sufitu.", "Tylna noga prosta.")),
        m("quad_stretch", Slot.THIGHS, "Standing quad stretch", "Rozciąganie przodu uda", 2, null, 30, Per.LEG,
            listOf("Hold on to a wall and pull the heel to your glutes.", "Knees together, hips forward.", "Stand tall."),
            listOf("Oprzyj się o ścianę i przyciągnij piętę do pośladka.", "Kolana razem, biodra w przód.", "Stój prosto.")),
        m("roller_quads", Slot.THIGHS, "Quads on the roller", "Rolowanie przodu ud", 2, null, 60, Per.BODY,
            listOf("Face down, roller under the thighs.", "Roll slowly from the hips to just above the knees.", "Stop for a few breaths on tender spots."),
            listOf("Przodem do podłogi, wałek pod udami.", "Roluj powoli od bioder do miejsca nad kolanami.", "Na bolesnych miejscach zatrzymaj się na kilka oddechów."), setOf(Equipment.ROLLER)),
        m("hamstring_stretch", Slot.HAMSTRINGS, "Hamstring stretch", "Rozciąganie tyłu uda", 2, null, 40, Per.LEG,
            listOf("One heel in front, toes up, leg straight.", "Push the hips back with a long back.", "Stop where you feel a clear pull."),
            listOf("Jedna pięta z przodu, palce w górę, noga prosta.", "Cofnij biodra, plecy długie.", "Zatrzymaj się tam, gdzie czujesz wyraźne ciągnięcie.")),
        m("band_hamstring_stretch", Slot.HAMSTRINGS, "Hamstring stretch with a band", "Rozciąganie tyłu uda z gumą", 2, null, 45, Per.LEG,
            listOf("Lie on your back, band around one foot.", "Pull the straight leg up.", "The other leg stays on the floor."),
            listOf("Połóż się na plecach, guma wokół stopy.", "Przyciągnij prostą nogę do góry.", "Druga noga leży na podłodze."), setOf(Equipment.LONG_BAND), "hamstring_stretch"),
        m("downward_dog", Slot.HAMSTRINGS, "Walking downward dog", "Pies z głową w dół", 2, 10, null, Per.SIDE,
            listOf("Hips high, arms and back in one line.", "Press one heel down, bend the other knee.", "Switch sides slowly."),
            listOf("Biodra wysoko, ręce i plecy w jednej linii.", "Dociśnij jedną piętę, drugie kolano ugnij.", "Powoli zmieniaj strony.")),
        m("leg_swings", Slot.HAMSTRINGS, "Leg swings", "Wymachy nogi", 2, 12, null, Per.LEG,
            listOf("Hold on to a wall and stand tall.", "Swing one leg forward and back, relaxed.", "Make the swing bigger bit by bit."),
            listOf("Oprzyj się o ścianę i stój prosto.", "Luźno wymachuj nogą w przód i w tył.", "Stopniowo zwiększaj zakres.")),
        m("calf_stretch", Slot.ANKLES, "Calf stretch at the wall", "Rozciąganie łydki przy ścianie", 2, null, 40, Per.LEG,
            listOf("Hands on the wall, one leg far behind.", "Back leg straight, heel down.", "Lean forward from the ankle."),
            listOf("Dłonie na ścianie, jedna noga daleko z tyłu.", "Tylna noga prosta, pięta na ziemi.", "Pochyl się całym ciałem w przód.")),
        m("ankle_rocks", Slot.ANKLES, "Knee-to-wall ankle rocks", "Kolano do ściany", 2, 12, null, Per.LEG,
            listOf("Half kneeling, front foot a hand's width from the wall.", "Push the knee towards the wall over the toes.", "The heel stays on the floor."),
            listOf("Klęk na jednym kolanie, przednia stopa o dłoń od ściany.", "Prowadź kolano do ściany nad palcami.", "Pięta zostaje na podłodze.")),
        m("roller_calf", Slot.ANKLES, "Calves on the roller", "Rolowanie łydek", 2, null, 45, Per.LEG,
            listOf("Sit with one calf on the roller, the other leg on top.", "Lift the hips and roll from the ankle to the knee.", "Turn the foot in and out to reach the sides."),
            listOf("Usiądź z łydką na wałku, druga noga na wierzchu.", "Unieś biodra i roluj od kostki do kolana.", "Obracaj stopę, by dotrzeć do boków łydki."), setOf(Equipment.ROLLER)),
        m("figure_four", Slot.HIP_OPENER, "Figure-four stretch", "Rozciąganie pośladka w leżeniu", 2, null, 40, Per.SIDE,
            listOf("On your back, one ankle over the other knee.", "Pull the thigh towards you.", "Keep the hips on the floor."),
            listOf("Na plecach, kostka na drugim kolanie.", "Przyciągnij udo do siebie.", "Biodra zostają na podłodze.")),
        m("deep_squat", Slot.HIP_OPENER, "Deep squat hold", "Głęboki przysiad", 2, null, 45, Per.BODY,
            listOf("Feet a little wider than the hips, sit low.", "Press the knees out with your elbows.", "Shift gently from side to side."),
            listOf("Stopy trochę szerzej niż biodra, usiądź nisko.", "Łokciami rozpychaj kolana na boki.", "Delikatnie przenoś ciężar z boku na bok.")),
    )

    private val byId = all.associateBy { it.id }
}
