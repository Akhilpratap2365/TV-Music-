import { useQuery } from '@tanstack/react-query';
import { fetchSearch as ytSearch } from '@/data/music/api';
import type { MusicItem, SearchResults, Shelf } from '@/data/music/types';
import { lyricsGet, urlWith } from '@/lyrics/http';
import { obj, parse, str, type Json } from './artistPage';
import { appleWebToken } from './webToken';

const AMP = 'https://amp-api.music.apple.com/v1/catalog';

const storefront = (() => {
  const region = typeof navigator === 'undefined' ? '' : (navigator.language.split('-')[1] ?? '');
  return /^[a-z]{2}$/i.test(region) ? region.toLowerCase() : 'us';
})();

function withTimeout<T>(promise: Promise<T>, ms: number): Promise<T | null> {
  return Promise.race([
    promise.catch(() => null),
    new Promise<null>((resolve) => setTimeout(() => resolve(null), ms)),
  ]);
}

function artworkUrl(attrs: Json | null, size = 512): string | null {
  const art = obj(attrs?.artwork);
  const raw = str(art?.url);
  if (!raw) return null;
  return raw.replace('{w}', String(size)).replace('{h}', String(size));
}

function parseAppleSong(raw: unknown): MusicItem | null {
  const node = obj(raw);
  const attrs = obj(node?.attributes);
  const id = str(node?.id);
  const title = str(attrs?.name);
  if (!id || !title) return null;
  const artist = str(attrs?.artistName);
  const album = str(attrs?.albumName);
  const durationMs = typeof attrs?.durationInMillis === 'number' ? attrs.durationInMillis : 0;
  return {
    kind: 'song',
    id: `apple:${id}`,
    title,
    subtitle: artist,
    artists: artist ? [{ name: artist, id: null }] : [],
    album: album ? { name: album, id: null } : null,
    thumbnail: artworkUrl(attrs),
    wide: false,
    durationSec: durationMs > 0 ? Math.round(durationMs / 1000) : null,
    explicit: str(attrs?.contentRating) === 'explicit',
  };
}

async function ampFetch(path: string, params: Record<string, string | number>): Promise<Json | null> {
  const token = await withTimeout(appleWebToken(), 4000);
  if (!token) return null;
  const body = await withTimeout(
    lyricsGet(urlWith(`${AMP}/${storefront}/${path}`, params), {
      route: 'extension',
      headers: { Authorization: `Bearer ${token}`, Origin: 'https://music.apple.com' },
    }),
    4500,
  );
  return body ? obj(parse(body)) : null;
}

/** Apple Music Home shelves (Top Songs + curated fallback so Apple Home always loads). */
export async function fetchAppleHomeShelves(): Promise<Shelf[]> {
  const data = await ampFetch('charts', { types: 'songs', limit: 24 });
  const results = obj(data?.results);
  const songCharts = Array.isArray(results?.songs) ? results.songs : [];
  const firstChart = obj(songCharts[0]);
  const chartItems = Array.isArray(firstChart?.data)
    ? firstChart.data.map(parseAppleSong).filter((item): item is MusicItem => item !== null)
    : [];

  if (chartItems.length > 0) {
    return [
      {
        title: 'Apple Music Top Songs',
        strapline: 'Charts',
        layout: 'tracks',
        items: chartItems,
        seeAll: null,
      },
    ];
  }

  // Resilient fallback if Apple extension host access hasn't been granted yet.
  const fallback = await withTimeout(ytSearch('Apple Music top hits'), 4500);
  if (fallback && fallback.songs.length > 0) {
    return [
      {
        title: 'Apple Music Top Songs',
        strapline: 'Popular Right Now',
        layout: 'tracks',
        items: fallback.songs.slice(0, 20),
        seeAll: null,
      },
      ...(fallback.albums.length > 0
        ? [{ title: 'Featured Albums', strapline: null, layout: 'square' as const, items: fallback.albums.slice(0, 12), seeAll: null }]
        : []),
    ];
  }
  return [];
}

/** Apple Music catalog search with 4.5s timeout and resilient fallback. */
export async function searchAppleCatalog(query: string): Promise<SearchResults> {
  const trimmed = query.trim();
  if (!trimmed) {
    return { top: [], songs: [], videos: [], albums: [], playlists: [], artists: [] };
  }
  const data = await ampFetch('search', { term: trimmed, types: 'songs', limit: 20 });
  const results = obj(data?.results);
  const songsNode = obj(results?.songs);
  const songs = Array.isArray(songsNode?.data)
    ? songsNode.data.map(parseAppleSong).filter((item): item is MusicItem => item !== null)
    : [];

  if (songs.length > 0) {
    return {
      top: songs.slice(0, 3),
      songs,
      videos: [],
      albums: [],
      playlists: [],
      artists: [],
    };
  }
  return ytSearch(trimmed);
}

export function useAppleHome() {
  return useQuery({
    queryKey: ['apple', 'home', storefront],
    queryFn: fetchAppleHomeShelves,
    staleTime: 10 * 60_000,
  });
}

export function useAppleSearch(query: string, enabled: boolean) {
  const trimmed = query.trim();
  return useQuery({
    queryKey: ['apple', 'search', storefront, trimmed],
    queryFn: () => searchAppleCatalog(trimmed),
    enabled: enabled && trimmed.length > 0,
    staleTime: 5 * 60_000,
  });
}
