/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * A service that can offer personalized recommendations, home picks, or track/artist radio from
 * the signed-in account. Implementations must return `emptyList()` immediately when signed out
 * and never wake a browser or WebView to answer for a signed-out service.
 */
interface RecommendationCatalog {
    val provider: ProviderId

    /** Personalized tracks for the signed-in user ("Made for you", home picks, top tracks). */
    suspend fun forYou(limit: Int = 30): List<Track> = emptyList()

    /** Radio tracks seeded from [track] on this service. */
    suspend fun trackRadio(track: Track, limit: Int = 25): List<Track> = emptyList()

    /** Radio tracks seeded from [artistId] on this service. */
    suspend fun artistRadio(artistId: String, limit: Int = 25): List<Track> = emptyList()
}
