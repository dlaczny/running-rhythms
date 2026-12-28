package com.dlaczny.runningrhythms.data

import com.dlaczny.runningrhythms.domain.Generator
import com.dlaczny.runningrhythms.domain.Level
import com.dlaczny.runningrhythms.domain.Profile
import com.dlaczny.runningrhythms.domain.Race
import com.dlaczny.runningrhythms.domain.RaceDistance
import com.dlaczny.runningrhythms.domain.RacePriority
import com.dlaczny.runningrhythms.domain.RecentRace
import com.dlaczny.runningrhythms.domain.Snapshot
import com.dlaczny.runningrhythms.domain.WatchSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BackupFormatTest {
    private val races = listOf(Race(id = "h1", date = "2027-04-18", distance = RaceDistance.HALF, priority = RacePriority.A))
    private val plan = Generator.generatePlan(Profile(
        name = "Test", races = races, recentRace = RecentRace(10.0, 2880.0), currentWeeklyKm = 25.0, longestRecentRunKm = 12.0,
        runDays = listOf(1, 3, 4, 6), longRunDay = 6, level = Level.INTERMEDIATE, startDate = "2026-12-16",
    ))

    @Test
    fun `a backup reads back the same, defaults written out`() {
        val b = Backup(BACKUP_FORMAT_VERSION, "2027-01-01T10:00:00Z", "1.3.0", plan, races, watch = WatchSettings())
        val text = BackupFormat.encode(b)
        assertEquals(b, BackupFormat.decode(text))
        assertTrue(text.contains("\"autoSend\":false"))
        assertEquals(b, BackupFormat.decode("\uFEFF$text"))
    }

    @Test
    fun `other files and newer backups are refused`() {
        fun reason(text: String) = assertThrows<BackupException> { BackupFormat.decode(text) }.reason
        for (t in listOf("", "hello", "[]", "{}", """{"formatVersion":1}""", """{"formatVersion":{}}""")) assertEquals(BackupException.Reason.NOT_A_BACKUP, reason(t), t)
        assertEquals(BackupException.Reason.TOO_NEW, reason("""{"formatVersion":99}"""))
    }

    @Test
    fun `a change log entry is packed small and old plain ones still open`() {
        val s = Snapshot(plan = plan, races = races)
        val plain = RrJson.encodeToString(Snapshot.serializer(), s)
        val packed = SnapshotCodec.encode(s)
        assertTrue(packed.length * 4 < plain.length)
        assertEquals(plain, SnapshotCodec.unpack(packed))
        assertEquals(plain, SnapshotCodec.unpack(plain))
    }
}
