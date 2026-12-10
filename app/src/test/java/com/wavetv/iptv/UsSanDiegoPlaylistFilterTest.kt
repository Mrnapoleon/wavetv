package com.wavetv.iptv

import com.wavetv.iptv.data.parser.ParsedM3uChannel
import com.wavetv.iptv.data.parser.UsSanDiegoPlaylistFilter
import com.wavetv.iptv.data.repository.IptvRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UsSanDiegoPlaylistFilterTest {

    private fun ch(
        num: Int,
        name: String,
        tvgId: String = "",
        group: String = UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP,
        url: String = "http://stream.test/$num.ts",
        logoUrl: String = ""
    ) = ParsedM3uChannel(
        channelNumber = num,
        name = name,
        tvgId = tvgId,
        tvgName = name,
        logoUrl = logoUrl,
        groupTitle = group,
        streamUrl = url,
        userAgentOverride = ""
    )

    @Test
    fun keepsOnlySanDiegoLocalsAndCuratedUsChannels() {
        val filter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.SAN_DIEGO)
        val inputs = listOf(
            ch(1, "### LOCAL NETWORKS ###"),
            ch(2, "NBC [Scranton] 1080p", "wbredt.us"),
            ch(3, "NBC 7 (KNSD) SAN DIEGO (A)", "knsd.us", "📺 NBC Network (Local Affiliates)"),
            ch(4, "CBS 8 (kfmb) San Diego", "kfmb.us", "📺 CBS Network (Local Affiliates)"),
            ch(5, "ABC 10 (kgTV) San Diego", "kgtv.us", "📺 ABC Network (Local Affiliates)"),
            ch(6, "FOX 5 [San Diego]", "kswbdt.us", "📺 FOX Network (Local Affiliates)"),
            ch(7, "PBS San Diego (KPBS)", "kpbsdt.us", "📺 CW Network (Local Affiliates)"),
            ch(8, "CBS (Las Vegas)", "klas.us", "🏈 NFL Sunday Ticket"),
            ch(9, "### SPORTS ###"),
            ch(10, "ESPN", "espn.us"),
            ch(11, "Sky Sports Main Event", "sky.uk"),
            ch(12, "TSN 1", "tsn1.ca"),
            ch(13, "### NEWS NETWORKS ###"),
            ch(14, "CNN", "cnn.us"),
            ch(15, "BBC News", "bbc.uk"),
            ch(16, "### KIDS ###"),
            ch(17, "Disney Channel", "disney.us"),
            ch(18, "Disney Channel (Canada)", "disney.ca"),
            ch(19, "### ENTERTAINMENT ###"),
            ch(20, "FX", "fx.us"),
            ch(21, "HBO", "hbo.us"),
            ch(22, "MLB 01: No Game Today", "", "⚾️ MLB.tv"),
            ch(23, "MLB Network", "mlbn.us", "⚾️ MLB.tv"),
            ch(24, "24/7 Friends", "", "24/7 Channels"),
            ch(25, "BBC One", "bbc1.uk", "🇬🇧 TV Guide (UK)")
        )

        val kept = inputs.mapNotNull { filter.accept(it) }
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        assertEquals(12, kept.size)

        val sdChannels = kept.filter { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_SAN_DIEGO }
        assertEquals(5, sdChannels.size)
        assertEquals("NBC 7 (KNSD) SAN DIEGO (A)", kept.first().name)

        assertTrue(kept.any { it.name == "CBS (Las Vegas)" && it.groupTitle == "NFL Sunday Ticket" })
        assertTrue(kept.any { it.name == "ESPN" && it.groupTitle == "US Sports" })
        assertTrue(kept.any { it.name == "CNN" && it.groupTitle == "US News" })
        assertTrue(kept.any { it.name == "Disney Channel" && it.groupTitle == "US Kids" })
        assertTrue(kept.any { it.name == "FX" && it.groupTitle == "US Entertainment" })
        assertTrue(kept.any { it.name == "HBO" && it.groupTitle == "US Movies" })
        assertTrue(kept.any { it.name == "MLB Network" && it.groupTitle == "MLB.tv" })

        val keptNames = kept.map { it.name }.toSet()
        assertTrue("NBC [Scranton] 1080p" !in keptNames)
        assertTrue("Sky Sports Main Event" !in keptNames)
        assertTrue("TSN 1" !in keptNames)
        assertTrue("BBC News" !in keptNames)
        assertTrue("Disney Channel (Canada)" !in keptNames)
        assertTrue("MLB 01: No Game Today" !in keptNames)
        assertTrue("24/7 Friends" !in keptNames)
        assertTrue("BBC One" !in keptNames)
    }

    @Test
    fun keepsOnlyMainTennisChannelUnderUsSports() {
        val filter = UsSanDiegoPlaylistFilter()
        val inputs = listOf(
            ch(1, "Tennis Channel", "TennisChannel.us", "🌀 Sling TV", "http://stream.test/tc1.ts"),
            ch(2, "Tennis Channel 2", "TennisChannel2.us", "🌀 Sling TV", "http://stream.test/tc2.ts"),
            ch(3, "Tennis Channel", "tennischannel.us", "🏈 Sport Networks", "http://stream.test/tc_bak.ts"),
            ch(4, "Science Channel", "TennisChannel.us", "🥏 DirecTV", "http://stream.test/wrong_sci.ts"),
            ch(5, "Tennis Channel Plus 1", "tennistv_event1.p13", "🏈 Sport Networks", "http://stream.test/tcp1.ts"),
            ch(6, "TV: TENNIS CHANNEL ᴿᴬᵂ", "TennisChannel.us", "🎾 Tennis", "http://stream.test/tc1.ts"),
            ch(7, "Sky Sports Tennis", "skysportstennis.uk", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/sky_t.ts"),
            ch(8, "Czech Republic vs Canada @ Nov 24 16:00 PM - Davis Cup :Tennis  01", "dummy-713302", "🎾 Tennis", "http://stream.test/davis1.ts"),
            ch(9, ":Tennis  02", "dummy-713303", "🎾 Tennis", "http://stream.test/empty2.ts")
        )

        val kept = inputs.mapNotNull { filter.accept(it) }
        assertEquals(1, kept.size)

        val mainTc = kept.first()
        assertEquals("Tennis Channel", mainTc.name)
        assertEquals("US Sports", mainTc.groupTitle)
        assertEquals("TennisChannel.us", mainTc.tvgId)
    }

    @Test
    fun enforcesUsChannelsAcrossAllGroupsAndUpgradesHgtvAndGolf() {
        val filter = UsSanDiegoPlaylistFilter()
        val inputs = listOf(
            ch(1, "### SPORTS ###", "", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP),
            ch(2, "Golf Channel", "golfchannel.ca", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/414163.ts"),
            ch(3, "### ENTERTAINMENT ###", "", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP),
            ch(4, "HGTV", "hgtv.us", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/325791.ts"),
            ch(5, "NFL Redzone (UK)", "skysportsmix.uk", "🏈 NFL Sunday Ticket", "http://stream.test/rz_uk.ts"),
            ch(6, "NFL Redzone (Netherlands)", "ESPN4.nl", "🏈 NFL Sunday Ticket", "http://stream.test/rz_nl.ts"),
            ch(7, "Sky Sports Main Event", "skysportsmainevent.uk", "🏈 NFL Sunday Ticket", "http://stream.test/sky_nfl.ts"),
            ch(8, "TSN", "tsn1.ca", "🏈 NFL Sunday Ticket", "http://stream.test/tsn_nfl.ts"),
            ch(9, "Green Bay Packers", "local.gr", "🏈 NFL Sunday Ticket", "http://stream.test/gbp.ts"),
            ch(10, "Sportsnet One 4K", "Sportsnet.4K.ca2", "🏒 NHL Center Ice", "http://stream.test/sn_4k.ts"),
            ch(11, "NOW: SKY SPORTS GOLF ᴿᴬᵂ", "skysportsgolf.uk", "⛳️ Golf", "http://stream.test/sky_golf.ts"),
            ch(12, "CA EN: GOLF CHANNEL HD", "golfchannel.ca", "⛳️ Golf", "http://stream.test/ca_golf.ts"),
            ch(13, "US: TNT SPORTS BOX OFFICE HD", "dummy-2441", "🎟️ PPV Event", "http://stream.test/tnt_bo.ts"),
            ch(14, "LIVE EVENT 03 - NO EVENT", "dummy-2455", "🎟️ PPV Event", "http://stream.test/empty_ppv.ts"),
            ch(15, "Hgtv", "HGTV.us", "🌀 Sling TV", "http://stream.test/2161970.ts"),
            ch(16, "Golf Channel", "GolfChannel.us", "🌀 Sling TV", "http://stream.test/2161989.ts")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        assertEquals(3, kept.size)

        val hgtvList = kept.filter { it.tvgId.equals("hgtv.us", ignoreCase = true) }
        assertEquals(1, hgtvList.size)
        assertEquals("HGTV", hgtvList.first().name)
        assertEquals("US Entertainment", hgtvList.first().groupTitle)
        assertEquals("hgtv.us", hgtvList.first().tvgId)
        assertEquals("http://stream.test/2161970.ts", hgtvList.first().streamUrl)

        val golfList = kept.filter { it.tvgId.equals("golfchannel.us", ignoreCase = true) }
        assertEquals(1, golfList.size)
        assertEquals("Golf Channel", golfList.first().name)
        assertEquals("US Sports", golfList.first().groupTitle)
        assertEquals("golfchannel.us", golfList.first().tvgId)
        assertEquals("http://stream.test/2161989.ts", golfList.first().streamUrl)

        assertTrue(kept.any { it.name == "Green Bay Packers" && it.tvgId == "local.gr" && it.groupTitle == "NFL Sunday Ticket" })

        val keptNames = kept.map { it.name }.toSet()
        assertTrue("NFL Redzone (UK)" !in keptNames)
        assertTrue("NFL Redzone (Netherlands)" !in keptNames)
        assertTrue("Sky Sports Main Event" !in keptNames)
        assertTrue("TSN" !in keptNames)
        assertTrue("Sportsnet One 4K" !in keptNames)
        assertTrue("NOW: SKY SPORTS GOLF ᴿᴬᵂ" !in keptNames)
        assertTrue("CA EN: GOLF CHANNEL HD" !in keptNames)
        assertTrue("US: TNT SPORTS BOX OFFICE HD" !in keptNames)
        assertTrue("LIVE EVENT 03 - NO EVENT" !in keptNames)
    }

    @Test
    fun curatesUkAndInternationalSportsIntoOwnCategoryInPriorityOrder() {
        val filter = UsSanDiegoPlaylistFilter()
        // Intentionally put Canada Sports before EPL / Hub Premier / La Liga / UEFA to verify priority sorting
        val inputs = listOf(
            ch(1, "### NATIONAL NETWORKS ###", "", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(2, "BBC One", "bbconelondon.uk", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(3, "### SPORTS ###", "", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(4, "Sky Sports Premier League", "skysportspremierleague.uk", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(5, "TNT Sports 1", "tntsports1.uk", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(6, "Premier Sports 1", "PremierSports1.ie", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(7, "LaLiga TV", "laligatv.uk", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(8, "beIN Sports 1", "beINSPORTS.sg", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(9, "Billiard TV", "billiardtv.us", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(10, "### SKY NETWORKS ###", "", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(11, "Sky Cinema Action", "skycinemaaction.uk", UsSanDiegoPlaylistFilter.UK_GUIDE_GROUP),
            ch(12, "### SPORTS ###", "", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(13, "TSN", "tsn1.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(14, "Sportsnet One", "sportsnetone.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(15, "Bein Sports", "beinsports.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(16, "One Soccer", "onesoccer.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(17, "TNT", "tnt.us", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(18, "NBA TV", "nbatv.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(19, "RDS", "rds.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(20, "### NEWS ###", "", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(21, "CBC News", "cbcnews.ca", UsSanDiegoPlaylistFilter.CANADA_GUIDE_GROUP),
            ch(22, "####### UEFA PPV #######", "", "⚽️ UEFA"),
            ch(23, "UEFA | 09 - Real Madrid vs PSV 8:00pm", "dummy-2651", "⚽️ UEFA"),
            ch(24, "UEFA | 11 -", "dummy-2653", "⚽️ UEFA"),
            ch(25, "No Match Today", "dsx-dummy-epl", "⚽️ EPL Premier League"),
            ch(26, "##### PREMIER LEAGUE #####", "", "⚽️ EPL Premier League"),
            ch(27, "[4K] EPL 1", "dummy-6165498", "⚽️ EPL Premier League"),
            ch(28, "Arsenal", "Arsenal.epl", "⚽️ EPL Premier League"),
            ch(29, "### HUB PREMIER ###", "", "UK| HUB PREMIER"),
            ch(30, "Hub Premier 1", "hubpremier1.sg", "UK| HUB PREMIER"),
            ch(31, "### LA LIGA TEAM PPV ###", "", "UK| LA LIGA TEAM PPV"),
            ch(32, "Real Madrid", "RealMadrid.laliga", "UK| LA LIGA TEAM PPV"),
            ch(33, "Barcelona", "Barcelona.laliga", "UK| LA LIGA TEAM PPV")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        assertTrue(kept.all { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS })
        assertEquals(
            listOf(
                "Sky Sports Premier League",
                "TNT Sports 1",
                "Premier Sports 1",
                "LaLiga TV",
                "beIN Sports 1",
                "[4K] EPL 1",
                "Arsenal",
                "Hub Premier 1",
                "Real Madrid",
                "Barcelona",
                "UEFA | 09 - Real Madrid vs PSV 8:00pm",
                "TSN",
                "Sportsnet One",
                "Bein Sports",
                "One Soccer"
            ),
            kept.map { it.name }
        )
    }

    @Test
    fun bayAreaModeReplacesSanDiegoLocalsWithNormalizedBayAreaChannels() {
        val filter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.BAY_AREA)
        val inputs = listOf(
            ch(1, "NBC 7 (KNSD) SAN DIEGO (A)", "knsd.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/sd_nbc.ts"),
            ch(2, "NBC 11 (KNTV) CONCORD (H) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/concord_nbc.ts"),
            ch(3, "NBC 11 (KNTV) SAN FRANCISCO (D) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/aff_nbc_d.ts"),
            ch(4, "NBC 11 (KNTV) SAN FRANCISCO (S) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/aff_nbc_s.ts"),
            ch(5, "CA (D) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/bare_ca_nbc.ts"),
            ch(6, "FOX (kTVu) Oakland California", "ktvu.us", "📺 FOX Network (Local Affiliates)", "http://stream.test/oak_fox.ts"),
            ch(7, "ABC 7 (kgo) San Francisco", "kgo.us", "📺 ABC Network (Local Affiliates)", "http://stream.test/aff_abc_1.ts"),
            ch(8, "ABC (kgo) San Francisco California", "kgo.us", "📺 ABC Network (Local Affiliates)", "http://stream.test/aff_abc_2.ts"),
            ch(9, "CBS (kpix) San Francisco California", "kpix.us", "📺 CBS Network (Local Affiliates)", "http://stream.test/aff_cbs.ts"),
            ch(10, "Cw 36 (kicu) San Jose", "kicu.us", "📺 CW Network (Local Affiliates)", "http://stream.test/bay_cw36.ts"),
            ch(11, "Cw 44[san Francisco]", "wtogdt.us", "📺 CW Network (Local Affiliates)", "http://stream.test/bay_cw44_bad.ts"),
            ch(12, "Cbs News Bay Area", "CBSNewsBayArea.us", "🥏 DirecTV", "http://stream.test/bay_cbsnews.ts"),
            ch(13, "Abc7 Bay Area San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "abckgosanfrancisco.us", "🌀 Sling TV", "http://stream.test/bay_abc_noepg.ts"),
            ch(14, "Ca Kgo Abc 7 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "kgo.us", "🌀 Sling TV", "http://stream.test/sling_kgo.ts"),
            ch(15, "Ca Kntv Nbc 11 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "kntv.us", "🌀 Sling TV", "http://stream.test/sling_kntv.ts"),
            ch(16, "Ca Kpix Cbs 5 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "kpix.us", "🌀 Sling TV", "http://stream.test/sling_kpix.ts"),
            ch(17, "Ca Kqed Pbs 9 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "kqed.us", "🌀 Sling TV", "http://stream.test/sling_kqed.ts"),
            ch(18, "Ca Krcb Pbs 22 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "krcb.us", "🌀 Sling TV", "http://stream.test/sling_krcb.ts"),
            ch(19, "Ca Ktvu Fox 2 A3 Hd San Francisco ᶜᶦᵗʸ ᴿᴬᵂ", "ktvu.us", "🌀 Sling TV", "http://stream.test/sling_ktvu.ts"),
            ch(20, "### SPORTS ###", "", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/hdr.ts"),
            ch(21, "NBC Sports Bay Area", "nbcsportsbayarea.us", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/nbcsba.ts")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        val bayLocals = kept.filter { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_BAY_AREA }
        assertEquals(5, bayLocals.size)
        assertEquals(
            listOf(
                "NBC 11 (KNTV) San Francisco HD",
                "CBS 5 (KPIX) San Francisco HD",
                "ABC 7 (KGO) San Francisco HD",
                "FOX 2 (KTVU) San Francisco HD",
                "PBS 9 (KQED) San Francisco HD"
            ),
            bayLocals.map { it.name }
        )
        assertEquals(
            listOf(
                "http://stream.test/sling_kntv.ts",
                "http://stream.test/sling_kpix.ts",
                "http://stream.test/sling_kgo.ts",
                "http://stream.test/sling_ktvu.ts",
                "http://stream.test/sling_kqed.ts"
            ),
            bayLocals.map { it.streamUrl }
        )

        // Excludes San Diego locals, non-SF affiliates (Concord/Oakland/San Jose), and duplicate/bad-EPG feeds
        val keptUrls = kept.map { it.streamUrl }.toSet()
        assertTrue(kept.none { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_SAN_DIEGO })
        assertTrue(kept.none { it.tvgId == "wtogdt.us" || it.tvgId == "abckgosanfrancisco.us" || it.tvgId == "kicu.us" || it.tvgId == "krcb.us" || it.tvgId == "CBSNewsBayArea.us" })
        assertTrue("http://stream.test/concord_nbc.ts" !in keptUrls)
        assertTrue("http://stream.test/oak_fox.ts" !in keptUrls)

        // NBC Sports Bay Area remains under US Sports
        assertTrue(kept.any { it.name == "NBC Sports Bay Area" && it.groupTitle == "US Sports" })
        assertEquals(0, UsSanDiegoPlaylistFilter.groupPriority(UsSanDiegoPlaylistFilter.GROUP_BAY_AREA))
    }

    @Test
    fun bayAreaModeFallsBackToBestSanFranciscoLocalAffiliateWhenSlingAbsent() {
        val filter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.BAY_AREA)
        val inputs = listOf(
            ch(1, "NBC 11 (KNTV) CONCORD (H) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/concord_nbc.ts"),
            ch(2, "NBC 11 (KNTV) SAN FRANCISCO (S)", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/aff_nbc_plain.ts"),
            ch(3, "NBC 11 (KNTV) SAN FRANCISCO (D) ᴿᴬᵂ", "kntv.us", "📺 NBC Network (Local Affiliates)", "http://stream.test/aff_nbc_raw_d.ts"),
            ch(4, "ABC (kgo) San Francisco California", "kgo.us", "📺 ABC Network (Local Affiliates)", "http://stream.test/aff_abc_plain.ts"),
            ch(5, "ABC 7 (kgo) San Francisco HD", "kgo.us", "📺 ABC Network (Local Affiliates)", "http://stream.test/aff_abc_hd.ts"),
            ch(6, "FOX (kTVu) Oakland California", "ktvu.us", "📺 FOX Network (Local Affiliates)", "http://stream.test/oak_fox.ts")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        val bayLocals = kept.filter { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_BAY_AREA }
        assertEquals(2, bayLocals.size)
        assertEquals(
            listOf("NBC 11 (KNTV) San Francisco HD", "ABC 7 (KGO) San Francisco HD"),
            bayLocals.map { it.name }
        )
        assertEquals(
            listOf("http://stream.test/aff_nbc_raw_d.ts", "http://stream.test/aff_abc_hd.ts"),
            bayLocals.map { it.streamUrl }
        )
    }

    @Test
    fun curatesPickleballPbtvPickleTvAndTntAcrossSportsAndEntertainment() {
        val filter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.SAN_DIEGO)
        val inputs = listOf(
            ch(1, "### SPORTS ###", "", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP),
            ch(2, "TNT", "tnt.us", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/2162582.ts"),
            ch(3, "Pickleball TV", "pickleballtv.us", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/1005880.ts", "https://logo.test/pickleball.png"),
            ch(4, "### ENTERTAINMENT ###", "", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP),
            ch(5, "TNT", "tnt.us", UsSanDiegoPlaylistFilter.USA_GUIDE_GROUP, "http://stream.test/2162582.ts"),
            ch(6, "Pickletv", "PickleTV.us", "🥏 DirecTV", "http://stream.test/2162764.ts", "https://logo.test/pickletv.png"),
            ch(7, "Pickleball Tv", "dummy-1714533", "📺 Roku Channels", "http://stream.test/1476196.ts"),
            ch(8, "Tnt Sd", "tnt.us", "🤣 Entertainment Channels", "http://stream.test/325800.ts"),
            ch(9, "Pickleball(pbTV)", "pickleballtv.us", "🏈 Sport Networks", "http://stream.test/1005880.ts"),
            ch(10, "Pickleball Tv", "PickleballTV.us", "🌀 Sling TV", "http://stream.test/2161875.ts", "http://photo-tmdb.com/broken.png"),
            ch(11, "Tnt", "TNT.us", "🌀 Sling TV", "http://stream.test/2161776.ts"),
            ch(12, "Tnt West", "TNTPacific.us", "🌀 Sling TV", "http://stream.test/2161775.ts")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }

        assertEquals(6, kept.size)

        val tntSports = kept.single { it.name == "TNT" && it.groupTitle == "US Sports" }
        assertEquals("tnt.us", tntSports.tvgId)
        assertEquals("http://stream.test/2162582.ts", tntSports.streamUrl)

        val tntWest = kept.single { it.name == "TNT (West)" && it.groupTitle == "US Sports" }
        assertEquals("TNTPacific.us", tntWest.tvgId)
        assertEquals("http://stream.test/2161775.ts", tntWest.streamUrl)

        val tntEnt = kept.single { it.name == "TNT" && it.groupTitle == "US Entertainment" }
        assertEquals("tnt.us", tntEnt.tvgId)
        assertEquals("http://stream.test/2161776.ts", tntEnt.streamUrl)

        val pbtvMain = kept.single { it.name == "Pickleball TV (PBTV)" && it.groupTitle == "US Sports" }
        assertEquals("pickleballtv.us", pbtvMain.tvgId)
        assertEquals("http://stream.test/1005880.ts", pbtvMain.streamUrl)
        assertEquals("https://logo.test/pickleball.png", pbtvMain.logoUrl)

        val pbtvBackup = kept.single { it.name == "Pickleball TV (PBTV Backup)" && it.groupTitle == "US Sports" }
        assertEquals("pickleballtv.us", pbtvBackup.tvgId)
        assertEquals("http://stream.test/2161875.ts", pbtvBackup.streamUrl)
        assertEquals("https://logo.test/pickleball.png", pbtvBackup.logoUrl)

        val pickletv = kept.single { it.name == "PickleTV" && it.groupTitle == "US Sports" }
        assertEquals("pickletv.us", pickletv.tvgId)
        assertEquals("http://stream.test/2162764.ts", pickletv.streamUrl)
        assertEquals("https://logo.test/pickletv.png", pickletv.logoUrl)
    }

    @Test
    fun fallsBackToSlingForTntAndPbtvWhenAbsentFromUsaGuide() {
        val filter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.SAN_DIEGO)
        val inputs = listOf(
            ch(1, "Pickleball Tv", "PickleballTV.us", "🌀 Sling TV", "http://stream.test/2161875.ts", "http://photo-tmdb.com/broken.png"),
            ch(2, "Tnt", "TNT.us", "🌀 Sling TV", "http://stream.test/2161776.ts")
        )

        val kept = filter.finalizeEntries(inputs.mapNotNull { filter.accept(it) })
        assertEquals(2, kept.size)

        val pbtv = kept.single { it.name == "Pickleball TV (PBTV)" }
        assertEquals("US Sports", pbtv.groupTitle)
        assertEquals("pickleballtv.us", pbtv.tvgId)

        val tnt = kept.single { it.name == "TNT" }
        assertEquals("US Sports", tnt.groupTitle)
        assertEquals("tnt.us", tnt.tvgId)
    }

    @Test
    fun passesThroughSelfHostedPrecuratedChannelsByMarketAndDropsOtherLocals() {
        val precuratedInputs = listOf(
            ch(1, "NBC 7 (KNSD) San Diego HD", "knsd.us", UsSanDiegoPlaylistFilter.GROUP_SAN_DIEGO, "http://stream.example.com/live/u/p/1820261.ts"),
            ch(2, "NBC 11 (KNTV) San Francisco HD", "kntv.us", UsSanDiegoPlaylistFilter.GROUP_BAY_AREA, "http://stream.example.com/live/u/p/2162209.ts"),
            ch(3, "TNT", "tnt.us", "US Sports", "http://stream.example.com/live/u/p/2162582.ts"),
            ch(4, "TNT", "tnt.us", "US Sports", "http://stream.example.com/live/u/p/2162582.ts"),
            ch(5, "Sky Sports Main Event", "skysportsmainevent.uk", UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS, "http://stream.example.com/live/u/p/950402.ts"),
            ch(6, "TNT Sports 1", "tntsports1.uk", UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS, "http://stream.example.com/live/u/p/1527617.ts"),
            ch(7, "TSN 1", "tsn1.ca", UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS, "http://stream.example.com/live/u/p/777001.ts"),
            ch(8, "MLB 01: No Game Today", "", "MLB.tv", "http://stream.example.com/live/u/p/999001.ts"),
            ch(9, "ABC 7 (KABC) Los Angeles HD", "kabc.us", UsSanDiegoPlaylistFilter.GROUP_US_LOCALS, "http://stream.example.com/live/u/p/1820269.ts")
        )

        val defaultFilter = UsSanDiegoPlaylistFilter()
        val defaultKept = defaultFilter.finalizeEntries(precuratedInputs.mapNotNull { defaultFilter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }
        assertEquals(7, defaultKept.size)
        assertTrue(defaultKept.any { it.name == "ABC 7 (KABC) Los Angeles HD" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_US_LOCALS })

        val sdFilter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.SAN_DIEGO)
        val sdKept = sdFilter.finalizeEntries(precuratedInputs.mapNotNull { sdFilter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }
        assertEquals(6, sdKept.size)
        assertTrue(sdKept.any { it.name == "NBC 7 (KNSD) San Diego HD" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_SAN_DIEGO })
        assertTrue(sdKept.none { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_BAY_AREA })
        assertTrue(sdKept.any { it.name == "Sky Sports Main Event" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS })
        assertTrue(sdKept.any { it.name == "TNT Sports 1" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS })
        assertTrue(sdKept.any { it.name == "TSN 1" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_INTL_SPORTS })

        val baFilter = UsSanDiegoPlaylistFilter(UsSanDiegoPlaylistFilter.LocalMarket.BAY_AREA)
        val baKept = baFilter.finalizeEntries(precuratedInputs.mapNotNull { baFilter.accept(it) })
            .sortedBy { UsSanDiegoPlaylistFilter.groupPriority(it.groupTitle) }
        assertEquals(6, baKept.size)
        assertTrue(baKept.any { it.name == "NBC 11 (KNTV) San Francisco HD" && it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_BAY_AREA })
        assertTrue(baKept.none { it.groupTitle == UsSanDiegoPlaylistFilter.GROUP_SAN_DIEGO })
    }

    @Test
    fun repositoryDetectsDisabledStubAndPreventsLineupWipeout() {
        assertTrue(IptvRepository.isCuratedDefaultPlaylistUrl(IptvRepository.DEFAULT_PLAYLIST_URL))
        assertTrue(IptvRepository.DEFAULT_PLAYLIST_URL.startsWith("https://raw.githubusercontent.com/Mrnapoleon/wavetv/"))
        assertFalse(IptvRepository.isCuratedDefaultPlaylistUrl("https://example.com/custom.m3u"))

        val stub = listOf(ch(1, "Playlist disabled. Contact your IPTV provider.", "", "Notice"))
        assertTrue(IptvRepository.isDisabledOrErrorStub(stub))

        val normal = (1..60).map { i -> ch(i, "Channel $i", "ch$i.us", "US Sports") }
        assertFalse(IptvRepository.isDisabledOrErrorStub(normal))

        // Rejects 1-channel wipeout of 686 channels even when allowLargeDrop=true
        assertThrows(IOException::class.java) {
            IptvRepository.validateChannelCount(newCount = 1, previousCount = 686, allowLargeDrop = true, isCuratedDefault = true)
        }
        // Rejects sub-minimum curated playlists even during fresh/migration sync
        assertThrows(IOException::class.java) {
            IptvRepository.validateChannelCount(newCount = 12, previousCount = 0, allowLargeDrop = true, isCuratedDefault = true)
        }
        // Allows full recovery from a 1-channel broken state back up to 650 channels
        IptvRepository.validateChannelCount(newCount = 650, previousCount = 1, allowLargeDrop = true, isCuratedDefault = true)
    }
}
