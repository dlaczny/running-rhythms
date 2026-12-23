package com.dlaczny.runningrhythms.host

import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** A change the AI may not make itself (goal, paces, run days): it asks, the user decides. */
data class Proposal(val id: Int, val at: String, val title: String, val details: String)

/** Proposals made during this server session, shown on the Host server screen. Not stored. */
class ProposalBox(private val now: () -> Instant = Instant::now) {
    private val items = MutableStateFlow<List<Proposal>>(emptyList())
    private var nextId = 1

    val proposals: StateFlow<List<Proposal>> get() = items

    @Synchronized
    fun add(title: String, details: String): Proposal {
        val p = Proposal(nextId++, now().toString(), title, details)
        items.update { it + p }
        return p
    }

    fun dismiss(id: Int) = items.update { list -> list.filterNot { it.id == id } }

    fun clear() = items.update { emptyList() }
}
