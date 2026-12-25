/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * RpcImage.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  * permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

package com.my.kizzy.rpc

/**
 * Modified by Zion Huang
 */
sealed class RpcImage {
    abstract suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String?

    class DiscordImage(val image: String) : RpcImage() {
        override suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String {
            return if (image.startsWith("http")) image else "mp:$image"
        }
    }

    class ExternalImage(
        val image: String,
        private val fallbackDiscordAsset: String? = null,
    ) : RpcImage() {
        override suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String? {
            val asset = ArtworkCache.getOrFetch(image) { resolveExternalImage(image) }
            return when {
                asset != null -> if (asset.startsWith("http") || asset.startsWith("mp:")) asset else "mp:$asset"
                // Discord clients do not render raw https:// URLs in assets.large_image;
                // fall back to a Discord asset key or null (app icon) rather than a broken box.
                else -> fallbackDiscordAsset?.let { if (it.startsWith("http") || it.startsWith("mp:")) it else "mp:$it" }
            }
        }
    }

    /**
     * Resolves external artwork from an ordered list of candidate URLs, only
     * invoking [lazyFallbacks] if every eager candidate fails to mirror onto
     * Discord's media proxy.
     */
    class FallbackExternalImages(
        val candidates: List<String>,
        private val lazyFallbacks: suspend () -> List<String> = { emptyList() },
    ) : RpcImage() {
        override suspend fun resolveImage(resolveExternalImage: suspend (String) -> String?): String? {
            val tried = LinkedHashSet<String>()
            suspend fun tryCandidates(urls: List<String>): String? {
                for (raw in urls) {
                    val url = raw.trim()
                    if (url.isEmpty() || !tried.add(url)) continue
                    val asset = ArtworkCache.getOrFetch(url) { resolveExternalImage(url) }
                    if (asset != null) {
                        return if (asset.startsWith("http") || asset.startsWith("mp:")) asset else "mp:$asset"
                    }
                }
                return null
            }
            tryCandidates(candidates)?.let { return it }
            return tryCandidates(lazyFallbacks())
        }
    }
}
