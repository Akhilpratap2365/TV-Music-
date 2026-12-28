import { useEffect, useRef } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { Shelves, TrackShelf } from '@/components/music/ShelfView';
import { EmptyState, LoadError, LoadMoreError, NeedsExtension, stateStyles } from '@/components/music/States';
import { useAppleHome } from '@/data/apple/catalog';
import { useHome, useLibrary, useYouTubeReady } from '@/data/music/queries';
import type { MusicItem, Shelf, Track } from '@/data/music/types';
import { useSpotifyPlaylists } from '@/data/spotify/queries';
import { openSpotifySignIn, useRefreshSpotifyAuth, useSetSpotifyConnected, useSpotifyAuth } from '@/extension/useSpotifyAuth';
import { HomeSkeleton } from '@/skeletons/PageSkeletons';
import { ShelfSkeleton } from '@/skeletons/ShelfSkeleton';
import { useMusicSource } from '@/state/source';

const RECENT_TITLE = 'Recently Played';
const RECENT_LIMIT = 20;
const RECENT_SOURCE = { title: RECENT_TITLE, type: 'home' as const };

function useRecentlyPlayed(): Track[] {
  const history = useLibrary('recent');
  const first = history.data?.pages[0]?.data.tracks ?? [];
  const seen = new Set<string>();
  return first.filter((t) => !seen.has(t.videoId) && seen.add(t.videoId)).slice(0, RECENT_LIMIT);
}

function SpotifyHomeFeed({ recent }: { recent: Track[] }) {
  const auth = useSpotifyAuth();
  const playlists = useSpotifyPlaylists();
  const connect = useSetSpotifyConnected();
  const retry = useRefreshSpotifyAuth();

  if (auth.state === 'checking') return <HomeSkeleton />;
  if (auth.state === 'unavailable') {
    return (
      <>
        <PageHeader title="Spotify" />
        <EmptyState title="Update the extension" detail="This version of the Music+ extension doesn’t include Spotify yet." />
      </>
    );
  }
  const state = auth.auth;
  if (!state.signedIn) {
    const [title, detail, action] = !state.browserSignedIn
      ? ['Sign in to Spotify', 'Music+ uses the Spotify account this browser is signed in to, through the extension.', 'Sign In']
      : !state.connected
        ? ['Spotify is disconnected', 'You’re signed in to Spotify in this browser. Connect to load your playlists and play them here.', 'Connect']
        : ['Couldn’t read your Spotify account', state.problem ?? 'Spotify didn’t answer.', 'Try Again'];
    return (
      <>
        <PageHeader title="Spotify" />
        <div className={stateStyles.state}>
          <p className={stateStyles.title}>{title}</p>
          <p className={stateStyles.detail}>{detail}</p>
          <button
            type="button"
            className={stateStyles.button}
            disabled={connect.isPending || retry.isPending}
            onClick={() =>
              !state.browserSignedIn ? openSpotifySignIn() : !state.connected ? connect.mutate(true) : retry.mutate()
            }
          >
            {action}
          </button>
        </div>
      </>
    );
  }
  if (playlists.isError) {
    return (
      <>
        <PageHeader title="Spotify" />
        <LoadError error={playlists.error} onRetry={() => void playlists.refetch()} />
      </>
    );
  }
  if (!playlists.data) return <HomeSkeleton />;

  const playlistItems: MusicItem[] = playlists.data.map((p) => ({
    kind: 'spotify-playlist',
    id: p.id,
    title: p.name,
    subtitle: p.owner ?? 'Spotify',
    artists: [],
    album: null,
    thumbnail: p.imageUrl,
    wide: false,
    durationSec: null,
    explicit: false,
  }));
  const shelves: Shelf[] = playlistItems.length
    ? [{ title: 'Your Spotify Playlists', strapline: 'Tap any playlist to play directly', layout: 'square', items: playlistItems, seeAll: null }]
    : [];

  return (
    <>
      <PageHeader title="Spotify" />
      {recent.length > 0 && <TrackShelf title={RECENT_TITLE} to="/library/recent" tracks={recent} source={RECENT_SOURCE} />}
      {shelves.length > 0 ? (
        <Shelves shelves={shelves} />
      ) : (
        <EmptyState title="No Spotify playlists yet" detail="Playlists saved to your Spotify library will appear here." />
      )}
    </>
  );
}

function AppleMusicHomeFeed({ recent }: { recent: Track[] }) {
  const apple = useAppleHome();
  if (apple.isError && !apple.data) {
    return (
      <>
        <PageHeader title="Apple Music" />
        <LoadError error={apple.error} onRetry={() => void apple.refetch()} />
      </>
    );
  }
  if (!apple.data) return <HomeSkeleton />;
  return (
    <>
      <PageHeader title="Apple Music" />
      {recent.length > 0 && <TrackShelf title={RECENT_TITLE} to="/library/recent" tracks={recent} source={RECENT_SOURCE} />}
      {apple.data.length > 0 ? (
        <Shelves shelves={apple.data} />
      ) : (
        <EmptyState title="Apple Music Charts unavailable" detail="Check your connection or allow Apple Music extension access in Settings." />
      )}
    </>
  );
}

/** Unified Home feed: switches seamlessly between YouTube Music, Spotify, and Apple Music. */
export default function HomePage() {
  const source = useMusicSource((s) => s.source);
  const { missing } = useYouTubeReady();
  const home = useHome();
  const recent = useRecentlyPlayed();
  const sentinel = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const el = sentinel.current;
    if (source !== 'youtube' || !el || !home.hasNextPage || home.isFetchNextPageError) return;
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry?.isIntersecting && !home.isFetchingNextPage) void home.fetchNextPage();
      },
      { root: document.getElementById('scrollable-page'), rootMargin: '600px' },
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, [source, home.hasNextPage, home.isFetchingNextPage, home.isFetchNextPageError, home.fetchNextPage]);

  if (missing) {
    return (
      <>
        <PageHeader title="Home" />
        <NeedsExtension />
      </>
    );
  }

  if (source === 'spotify') return <SpotifyHomeFeed recent={recent} />;
  if (source === 'apple') return <AppleMusicHomeFeed recent={recent} />;

  if (home.isError && !home.data) {
    return (
      <>
        <PageHeader title="Home" />
        <LoadError error={home.error} onRetry={() => void home.refetch()} />
      </>
    );
  }
  if (!home.data) return <HomeSkeleton />;

  const shelves = home.data.pages
    .flatMap((page) => page.data)
    .filter((shelf) => !(recent.length > 0 && shelf.title.trim().toLowerCase() === RECENT_TITLE.toLowerCase()));
  return (
    <>
      <PageHeader title="Home" />
      {recent.length > 0 && <TrackShelf title={RECENT_TITLE} to="/library/recent" tracks={recent} source={RECENT_SOURCE} />}
      <Shelves shelves={shelves} />
      <div ref={sentinel} />
      {home.isFetchingNextPage && <ShelfSkeleton kind="square" />}
      {home.isFetchNextPageError && <LoadMoreError onRetry={() => void home.fetchNextPage()} />}
    </>
  );
}
