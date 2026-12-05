package io.github.lumine.melux.source.script

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds `.meisource` bytes for tests without shipping binary fixtures. */
object PluginPackageFixtures {
    fun packageOf(
        manifest: String,
        script: String,
        assets: Map<String, ByteArray> = emptyMap(),
        extraEntries: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("manifest.json", manifest.toByteArray(Charsets.UTF_8))
            put("index.js", script.toByteArray(Charsets.UTF_8))
            assets.forEach { (name, bytes) -> put("assets/$name", bytes) }
            extraEntries.forEach { (name, bytes) -> put(name, bytes) }
        }
        return output.toByteArray()
    }

    val apiOneManifest = """
        {
          "id": "org.melux.test.mock",
          "name": "MeluX Test Mock",
          "author": "MeluX",
          "version": "1.0.0",
          "apiVersion": 1,
          "capabilities": ["catalog.search", "catalog.track", "lyrics.get"],
          "permissions": {"storage": true}
        }
    """.trimIndent()

    val apiOneScript = """
        (function () {
          'use strict';
          const track = Object.freeze({
            trackId: 'demo:offline/中文 1',
            title: 'Mock Recording',
            artists: ['MeluX SDK'],
            album: 'Offline Fixtures',
            durationMs: 1000,
            explicit: false,
            version: 'studio'
          });
          globalThis.sourcePlugin = Object.freeze({
            'catalog.search': function (params) {
              const matches = String(params.query).toLowerCase().includes('mock');
              return { items: matches && params.offset === 0 ? [track] : [], hasMore: false };
            },
            'catalog.track': function (params) {
              return params.trackId === track.trackId ? track : null;
            },
            'lyrics.get': function (params) {
              return params.trackId === track.trackId ? { text: '[00:00.00]Offline SDK fixture' } : null;
            }
          });
        })();
    """.trimIndent()

    val apiTwoManifest = """
        {
          "id": "org.melux.test.typed",
          "name": "MeluX Typed Test",
          "author": "MeluX",
          "version": "2.1.0",
          "apiVersion": 2,
          "capabilities": ["catalog.search", "catalog.track", "playlist.get", "playlist.tracks", "account.get", "feature.invoke"],
          "permissions": {"network": ["api.example.com"], "storage": true},
          "searchTypes": ["track", "playlist"],
          "features": {"login": ["sessionState"]},
          "sessionKeys": ["cookie"],
          "sessionCookieNames": {"cookie": ["MUSIC_U"]}
        }
    """.trimIndent()

    val apiTwoScript = """
        (function () {
          'use strict';
          const track = { trackId: '1', title: 'First', artists: ['A'], album: { title: 'Album', albumId: '9' }, durationMs: 1000 };
          const playlist = { playlistId: 'p1', title: 'Playlist', trackCount: 1, creatorName: 'Owner' };
          globalThis.sourcePlugin = {
            'catalog.search': function (params) {
              if (params.type === 'playlist') return { items: [{ type: 'playlist', playlist: playlist }], hasMore: false };
              return { items: [{ type: 'track', track: track }], hasMore: params.offset === 0, nextCursor: '1' };
            },
            'catalog.track': function (params) { return params.trackId === '1' ? track : null; },
            'playlist.get': function (params) { return params.playlistId === 'p1' ? playlist : { error: 'NOT_FOUND' }; },
            'playlist.tracks': function () { return { items: [track], hasMore: false }; },
            'account.get': function (params, context) {
              return context.storage.cookie ? { accountId: '42', displayName: 'Tester' } : null;
            },
            'feature.invoke': function (request, context) {
              if (request.action !== 'sessionState') return { error: 'UNSUPPORTED' };
              return { result: { authenticated: !!context.storage.cookie, kind: context.storage.cookie ? 'web' : null },
                       storage: { cookie: context.storage.cookie || 'MUSIC_U=fresh' } };
            }
          };
        })();
    """.trimIndent()
}
