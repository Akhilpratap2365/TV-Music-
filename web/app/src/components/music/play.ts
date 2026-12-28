import { matchToYouTube } from '@/data/spotify/api';
import type { ArtistRef, MusicItem, Track } from '@/data/music/types';
import type { QueueSource } from '@/playback/queue/timeline';
import { usePlayer } from '@/state/player';

/** A shelf or search item as a queue track. */
export function toTrack(item: Track | MusicItem, fallbackArtwork?: string | null): Track {
  if ('videoId' in item) return item.thumbnail || !fallbackArtwork ? item : { ...item, thumbnail: fallbackArtwork };
  return {
    videoId: item.id,
    title: item.title,
    artists: item.artists,
    album: item.album,
    durationSec: item.durationSec,
    explicit: item.explicit,
    thumbnail: item.thumbnail ?? fallbackArtwork ?? null,
    index: null,
    plays: null,
  };
}

/** One song on its own (Search, Home, a shelf): the queue is that song, then AutoPlay. */
export function playTrack(item: Track | MusicItem, fallbackArtwork?: string | null, source?: QueueSource) {
  const track = toTrack(item, fallbackArtwork);
  const queueSource = source ?? { title: track.title, type: 'other' };
  if (track.videoId.startsWith('apple:') || track.videoId.startsWith('spotify:')) {
    void matchToYouTube({
      id: track.videoId,
      title: track.title,
      artist: track.artists.map((a) => a.name).join(', '),
      album: track.album?.name ?? null,
      durationMs: (track.durationSec ?? 0) * 1000,
      imageUrl: track.thumbnail,
    })
      .then((resolved) => {
        if (resolved) {
          usePlayer.getState().playTrack(
            { ...resolved, thumbnail: track.thumbnail ?? resolved.thumbnail },
            queueSource,
          );
        }
      })
      .catch(() => undefined);
    return;
  }
  usePlayer.getState().playTrack(track, queueSource);
}

export interface ListContext {
  source: QueueSource;
  /** Album artwork, for tracks that have none of their own. */
  fallbackArtwork?: string | null | undefined;
  /** The album's artists, for tracks credited to nobody. */
  fallbackArtists?: ArtistRef[] | undefined;
}

function prepared(tracks: Track[], { fallbackArtwork, fallbackArtists }: ListContext): Track[] {
  return tracks.map((t) => {
    const withArt = toTrack(t, fallbackArtwork);
    return withArt.artists.length || !fallbackArtists ? withArt : { ...withArt, artists: fallbackArtists };
  });
}

/** An album, playlist or list of songs, from [startIndex]: the list becomes the queue's context. */
export function playList(tracks: Track[], startIndex: number, context: ListContext) {
  usePlayer.getState().playTracks(prepared(tracks, context), startIndex, context.source);
}

/** The header's Shuffle: shuffle on, and the list from a random track. */
export function shuffleList(tracks: Track[], context: ListContext) {
  if (!tracks.length) return;
  const player = usePlayer.getState();
  if (!player.shuffle) player.toggleShuffle();
  player.playTracks(prepared(tracks, context), Math.floor(Math.random() * tracks.length), context.source);
}
