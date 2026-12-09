package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.partners.OptlRankings

class OptlRankingsTest {
    private val fixture = """[
      {"discordId":"a","minecraftUsername":"First","overallPoints":0,"overallTier":"Rookie","region":"EU","ranks":{"Sword":"HT3"}},
      {"discordId":"b","minecraftUsername":"SameName","overallPoints":50,"overallTier":"Combat Ace","region":"AS/AU","ranks":{"Mace":"RLT2","Sword":"LT3"}},
      {"discordId":"c","minecraftUsername":"SameName","overallPoints":50,"overallTier":"Combat Ace","region":"NA","ranks":{"Axe":"HT4"}},
      {"minecraftUsername":"MissingPoints","ranks":{}}
    ]"""
    @Test fun orderingAndDuplicateNamesFollowSource() {
        val list = OptlRankings.parse(fixture)
        assertEquals(listOf(1, 2, 3), list.map { it.position })
        assertEquals(listOf("SameName", "SameName", "First"), list.map { it.name })
        assertNotEquals(list[0].key, list[1].key)
        assertEquals("AS/AU", list[0].region)
    }
    @Test fun pointsAndRetiredRanksAreNotInventedOrRecalculated() {
        val list = OptlRankings.parse(fixture)
        assertEquals(0, list.last().points)
        assertEquals("RLT2", list.first().ranks["Mace"])
        assertEquals("Combat Ace", list.first().tier)
    }
    @Test fun searchAndFiltersPreserveOverallPosition() {
        val list = OptlRankings.parse(fixture)
        assertEquals(listOf(1, 2), OptlRankings.search(list, " samename ").map { it.position })
        assertEquals(3, OptlRankings.search(list, "fir").single().position)
        assertEquals(2, OptlRankings.search(list, "", region = "NA", mode = "Axe").single().position)
        assertTrue(OptlRankings.search(list, "not found").isEmpty())
    }
    @Test fun malformedAndOversizedDataDoNotBecomeFakeStandings() {
        assertFails { OptlRankings.parse("{}") }
        assertFails { OptlRankings.parse("[{}]") }
        assertFails { OptlRankings.parse("x".repeat(OptlRankings.MAX_BYTES + 1)) }
        assertTrue(OptlRankings.parse("[]").isEmpty())
    }
    @Test fun namesForSkinLookupCannotInjectUrlPaths() {
        assertTrue(OptlRankings.validMinecraftName("Some_Player12"))
        assertFalse(OptlRankings.validMinecraftName("../private"))
        assertFalse(OptlRankings.validMinecraftName("name?token=x"))
        assertFalse(OptlRankings.validMinecraftName("x".repeat(17)))
    }
}
