/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NewFeaturesCoreTest {

    @Test
    fun `signal path detects bit clean lossless, shaped DSP, and DRM paths`() {
        val flac = Track(ProviderId.LOCAL, "/music/test.flac", "Song", "Artist", durationMs = 200_000L)
        val rawInfo = AudioSignalInfo(
            codec = "FLAC",
            container = "FLAC",
            bitrateKbps = 980,
            sampleRateHz = 96_000,
            bitDepth = 24,
            channels = 2,
            lossless = true,
            sourceType = SignalSourceType.LOCAL_FILE,
            outputSink = "ffplay · SDL audio",
        )
        val clean = SignalPathBuilder.build(
            track = flac,
            signal = rawInfo,
            effects = SoundEffects.FLAT,
            effectSupport = EffectSupport.Full,
            volume = 1f,
            crossfadeMs = 0,
        )
        assertEquals(SignalVerdict.BIT_CLEAN, clean.verdict)
        assertFalse(clean.effectsActive)
        assertEquals("FLAC · 24-bit · 96 kHz", rawInfo.compactLabel())
        assertTrue(clean.stages.any { it.title == "DSP bypassed" })

        val shaped = SignalPathBuilder.build(
            track = flac,
            signal = rawInfo.copy(loudnessDb = -8.5f),
            effects = SoundEffects(
                on = true,
                normalizeVolume = true,
                reverb = 0.3f,
                parametricEq = ParametricEq(
                    enabled = true,
                    bands = listOf(ParametricBand(EqFilterType.PEAKING, 1000f, 3f, 1.4f)),
                ),
            ),
            effectSupport = EffectSupport.Full,
            volume = 0.8f,
            crossfadeMs = 5_000,
        )
        assertEquals(SignalVerdict.SHAPED, shaped.verdict)
        assertTrue(shaped.effectsActive)
        assertTrue(shaped.stages.any { it.title == "Parametric equalizer" })
        assertTrue(shaped.stages.any { it.title == "Loudness normalization" })
        assertTrue(shaped.stages.any { it.title == "Spatial processing" })

        val spotify = Track(ProviderId.SPOTIFY, "sp1", "Track", "Band")
        val drm = SignalPathBuilder.build(
            track = spotify,
            signal = null,
            effects = SoundEffects(on = true, bass = 4f),
            effectSupport = EffectSupport.None("DRM"),
            volume = 1f,
            crossfadeMs = 0,
        )
        assertEquals(SignalVerdict.PROTECTED, drm.verdict)
        assertFalse(drm.effectsActive)
    }

    @Test
    fun `romanizer handles Hangul, Japanese kana, Cyrillic, and Greek offline`() {
        assertTrue(Romanizer.needsRomanization("안녕하세요"))
        assertFalse(Romanizer.needsRomanization("Hello world"))
        assertFalse(Romanizer.needsNetworkRomanization("안녕하세요"))
        assertTrue(Romanizer.needsNetworkRomanization("東京タワー"))

        val ko = Romanizer.romanizeOffline("사랑해")
        assertEquals("saranghae", ko)

        val ja = Romanizer.romanizeOffline("さくら が さいた")
        assertEquals("sakura ga saita", ja)

        val jaSokuon = Romanizer.romanizeOffline("きっと コーヒー")
        assertEquals("kitto koohii", jaSokuon)

        val ru = Romanizer.romanizeOffline("Привет мир")
        assertEquals("Privet mir", ru)

        val el = Romanizer.romanizeOffline("Μουσική")
        assertEquals("Mousiki", el)
    }

    @Test
    fun `ab loop normalizes bounds and detects wrap point`() {
        val reversed = AbLoop("k", startMs = 40_000L, endMs = 20_000L).normalized(120_000L)
        assertEquals(20_000L, reversed.startMs)
        assertEquals(40_000L, reversed.endMs)
        assertTrue(reversed.isActive)
        assertFalse(reversed.shouldWrap(39_000L))
        assertTrue(reversed.shouldWrap(39_850L))
        assertTrue(reversed.shouldWrap(40_500L))

        val tooShort = AbLoop("k", startMs = 10_000L, endMs = 10_200L)
        assertFalse(tooShort.isActive)
    }

    @Test
    fun `smart rule evaluator filters with ALL and ANY logic and sorts by plays`() {
        val t1 = Track(ProviderId.YOUTUBE_MUSIC, "1", "Midnight City", "M83", "Hurry Up", durationMs = 243_000L)
        val t2 = Track(ProviderId.LOCAL, "/a/b.flac", "Nightcall", "Kavinsky", "OutRun", durationMs = 258_000L)
        val t3 = Track(ProviderId.SOUNDCLOUD, "3", "Short Skit", "Other", durationMs = 45_000L)
        val stats = ListeningStats(ListeningStore.None)
        repeat(5) { stats.count(t1, 15_000L, null, false) }
        repeat(2) { stats.count(t2, 15_000L, null, false) }

        val ruleSet = SmartRuleSet(
            matchMode = RuleMatchMode.ALL,
            rules = listOf(
                SmartRule(RuleField.DURATION_SEC, RuleOp.GREATER_THAN, "120"),
                SmartRule(RuleField.LIKED, RuleOp.IS_TRUE),
            ),
            sortBy = ListOrder.PlayCount,
            reversed = true,
            limit = 10,
        )
        val liked = setOf(recordingKey(t1.title, t1.artist), recordingKey(t2.title, t2.artist))
        val out = SmartRuleEvaluator.evaluate(ruleSet, listOf(t1, t2, t3), stats, liked, emptySet())
        assertEquals(listOf("1", "/a/b.flac"), out.map { it.id })

        val anyRule = SmartRuleSet(
            matchMode = RuleMatchMode.ANY,
            rules = listOf(
                SmartRule(RuleField.SOURCE, RuleOp.EQUALS, "LOCAL"),
                SmartRule(RuleField.ARTIST, RuleOp.CONTAINS, "m83"),
            ),
            sortBy = ListOrder.Title,
            reversed = false,
        )
        val anyOut = SmartRuleEvaluator.evaluate(anyRule, listOf(t1, t2, t3), stats, liked, emptySet())
        assertEquals(listOf("Midnight City", "Nightcall"), anyOut.map { it.title })
    }

    @Test
    fun `folder filter prefs supports blacklist defaults and whitelist ancestors`() {
        val bl = FolderFilterPrefs()
        assertFalse(bl.allows("/storage/emulated/0/Alarms"))
        assertFalse(bl.allows("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp Audio"))
        assertTrue(bl.allows("/storage/emulated/0/Music/Daft Punk"))

        val wl = FolderFilterPrefs(
            mode = FolderFilterMode.WHITELIST,
            includedFolders = listOf("/home/user/Music/FLAC"),
        )
        assertTrue(wl.allows("/home/user/Music/FLAC/Album"))
        assertFalse(wl.allows("/home/user/Downloads"))
        assertTrue(wl.isAncestorOfIncluded("/home/user/Music"))
    }

    @Test
    fun `radio station maps to playable live track and podcast detector classifies long form`() {
        val station = RadioStation(
            id = "s1",
            name = "FIP",
            streamUrl = "https://icecast.radiofrance.fr/fip-hifi.aac",
            country = "France",
            tags = listOf("eclectic", "jazz"),
            codec = "AAC",
            bitrateKbps = 192,
        )
        val radioTrack = station.toTrack()
        assertTrue(RadioStation.isLiveRadio(radioTrack))
        assertEquals(station.streamUrl, RadioStation.streamUrlOf(radioTrack))
        assertFalse(PodcastDetector.isPodcast(radioTrack))

        val ep = Track(ProviderId.YOUTUBE_MUSIC, "ep1", "Tech Talk Ep. 42", "Host", durationMs = 42L * 60_000L)
        assertTrue(PodcastDetector.isPodcast(ep))
        val shortSong = Track(ProviderId.YOUTUBE_MUSIC, "s1", "Get Lucky", "Daft Punk", durationMs = 248_000L)
        assertFalse(PodcastDetector.isPodcast(shortSong))
    }

    @Test
    fun `list order sorts by play count, source, and filters by provider`() {
        val a = Track(ProviderId.SOUNDCLOUD, "1", "Alpha", "Band", durationMs = 100_000L)
        val b = Track(ProviderId.YOUTUBE_MUSIC, "2", "Beta", "Band", durationMs = 200_000L)
        val c = Track(ProviderId.LOCAL, "/c.mp3", "Gamma", "Band", durationMs = 150_000L)
        val stats = ListeningStats(ListeningStore.None)
        stats.count(c, 30_000L, null, false)
        stats.count(a, 30_000L, null, false)
        stats.count(c, 30_000L, null, false)

        val byPlays = arrangeSongs(listOf(a, b, c), ListOrder.PlayCount, reversed = true, stats = stats)
        assertEquals(listOf("Gamma", "Alpha", "Beta"), byPlays.map { it.value.title })

        val onlyLocal = arrangeSongs(listOf(a, b, c), ListOrder.Own, providerFilter = ProviderId.LOCAL)
        assertEquals(listOf("Gamma"), onlyLocal.map { it.value.title })
    }

    @Test
    fun `sponsorblock category api mapping works`() {
        assertEquals(SponsorCategory.MUSIC_OFFTOPIC, SponsorCategory.fromApi("music_offtopic"))
        assertEquals(SponsorCategory.SELF_PROMO, SponsorCategory.fromApi("selfpromo"))
        assertNull(SponsorCategory.fromApi("unknown_cat"))
        val seg = SponsorSegment("u1", SponsorCategory.INTRO, 0L, 12_000L)
        assertTrue(seg.contains(5_000L))
        assertFalse(seg.contains(12_000L))
    }
}
