package app.sideline.tv.sports

import app.sideline.tv.data.Channel
import org.junit.Assert.*
import org.junit.Test

class SportsDiscoveryTest {
    @Test fun matching() {
        val away = Competitor("1", "UTSA Roadrunners", "UTSA", "UTSA", null, null, "", false)
        val home = Competitor("2", "Air Force Falcons", "Air Force", "AFA", null, null, "", true)
        val schools = CollegeSearch.Schools(Game("g","ncaaf","",0L,"pre","",listOf(away,home),emptyList()))
        assertTrue(schools.both("USA | NCAAF 09: UTSA @ AFA"))
        assertTrue(schools.both("ESPN+ Texas San Antonio vs Air Force"))
        assertFalse(schools.both("UTSA vs Navy"))
        assertFalse(schools.both("UTSA vs AFAKE"))
        assertTrue(CollegeSearch.relevant("US | NCAAB 30", false))
        assertTrue(CollegeSearch.relevant("CA ACCN", false))
        assertTrue(CollegeSearch.relevant("US | CFB 03", true))
    }

    @Test fun multipleProviders() {
        val a = Channel("one",1,"",null,"id",null,false,0)
        val last = a.copy(accountId = "two")
        val channels = List(300) { a.copy(streamId = it) } + last
        val found = CollegeSearch.balanced(channels, 140)
        assertEquals(140, found.size)
        assertEquals(last, found[1])
    }

    @Test fun overallRankAndAliases() {
        val teams = (1..136).associate { it.toString() to it.toDouble() } + ("2" to 1.0)
        val ranks = TeamRanks.positions(teams, true)
        assertEquals(1, ranks["2"])
        assertEquals(3, ranks["3"])
        assertEquals(135, TeamRanks.positions(teams,false)["1"])
        assertTrue(TeamRanks.lowerIsBetter("opponentpassingyardspergame"))
        assertFalse(TeamRanks.lowerIsBetter("penaltykillpct"))
        assertTrue(TeamRanks.lowerIsBetter("goalsagainstaverage"))
        assertFalse(TeamRanks.lowerIsBetter("averageyards"))
        val r = TeamRanks.Ranks(mapOf("opponentpassingyardspergame" to 88, "avgshotsagainst" to 4),136)
        assertEquals(88, TeamRanks.rankOf(r,listOf("Pass Yards Allowed")))
        assertEquals(4, TeamRanks.rankOf(r,listOf("Shots Against per Game")))
        assertNull(TeamRanks.rankOf(r,listOf("Points")))
    }
}
