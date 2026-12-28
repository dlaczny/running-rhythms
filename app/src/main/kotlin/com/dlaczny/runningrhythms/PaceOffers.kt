package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.ChangeAuthor
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.PaceInsights
import com.dlaczny.runningrhythms.domain.PaceOffer
import com.dlaczny.runningrhythms.domain.RaceOffer
import com.dlaczny.runningrhythms.domain.RaceResults
import java.time.Instant

/**
 * Accepting or declining a Pace Insights offer, for the app and for the AI alike. Accepting moves
 * the source's base time and rebuilds the plan from today (logged, so it can be undone); either
 * way monitoring of that source restarts.
 */
class PaceOffers(private val repo: Repository, private val replanner: Replanner) {

    suspend fun accept(offer: PaceOffer, by: ChangeAuthor, summary: String): String {
        val plan = repo.plan() ?: return Txt.s(R.string.replan_need_plan)
        val message = replanner.regenerate(by, summary, null, true, paceShift = mapOf(offer.source to offer.vdotDelta))
        val now = Instant.now().toString()
        repo.saveInsightsState(PaceInsights.afterDecision(plan, repo.insightsState(), offer, "accepted", by, now, Dates.today()))
        return message
    }

    /** Accepts what a race or time trial showed: the raced source moves, and the other one as far as it has to. */
    suspend fun accept(offer: RaceOffer, by: ChangeAuthor, summary: String): String {
        val plan = repo.plan() ?: return Txt.s(R.string.replan_need_plan)
        val message = replanner.regenerate(by, summary, null, true, paceShift = offer.shifts)
        repo.saveInsightsState(RaceResults.afterDecision(plan, repo.insightsState(), offer, true, by, Instant.now().toString(), Dates.today()))
        return message
    }

    suspend fun decline(offer: RaceOffer, by: ChangeAuthor) {
        val plan = repo.plan() ?: return
        repo.saveInsightsState(RaceResults.afterDecision(plan, repo.insightsState(), offer, false, by, Instant.now().toString(), Dates.today()))
    }

    suspend fun decline(offer: PaceOffer, by: ChangeAuthor, reason: String) {
        val plan = repo.plan() ?: return
        val now = Instant.now().toString()
        repo.saveInsightsState(PaceInsights.afterDecision(plan, repo.insightsState(), offer, "declined", by, now, Dates.today(), reason))
    }
}
