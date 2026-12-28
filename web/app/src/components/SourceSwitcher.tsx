import { SiApplemusic, SiSpotify, SiYoutubemusic } from 'react-icons/si';
import { SOURCE_ORDER, sourceLabel, useMusicSource, type MusicSource } from '@/state/source';

const SOURCE_META: Record<MusicSource, { short: string; color: string }> = {
  youtube: { short: 'YT Music', color: '#ff0033' },
  spotify: { short: 'Spotify', color: '#1ed760' },
  apple: { short: 'Apple', color: '#fa2d48' },
};

function SourceIcon({ source, size = 14 }: { source: MusicSource; size?: number }) {
  const color = SOURCE_META[source].color;
  switch (source) {
    case 'youtube':
      return <SiYoutubemusic size={size} style={{ color }} aria-hidden="true" />;
    case 'spotify':
      return <SiSpotify size={size} style={{ color }} aria-hidden="true" />;
    case 'apple':
      return <SiApplemusic size={size} style={{ color }} aria-hidden="true" />;
  }
}

/**
 * Compact 3-source Liquid Glass pill switcher (YouTube Music · Spotify · Apple Music)
 * with official brand icons for the desktop sidebar and mobile top bar.
 */
export function SourceSwitcher({ compact = false }: { compact?: boolean }) {
  const source = useMusicSource((s) => s.source);
  const setSource = useMusicSource((s) => s.setSource);

  return (
    <div
      role="tablist"
      aria-label="Music source"
      className={
        compact
          ? 'inline-flex items-center gap-0.5 rounded-pill border border-white/15 bg-quinary p-0.5 [backdrop-filter:saturate(200%)_blur(18px)]'
          : 'mx-5 mb-3 grid grid-cols-3 gap-1 rounded-[12px] border border-white/15 bg-quinary p-1 shadow-[inset_0_1px_0_rgba(255,255,255,0.14)] [backdrop-filter:saturate(200%)_blur(18px)]'
      }
    >
      {SOURCE_ORDER.map((item) => {
        const active = item === source;
        return (
          <button
            key={item}
            type="button"
            role="tab"
            aria-selected={active}
            aria-label={sourceLabel(item)}
            title={sourceLabel(item)}
            onClick={() => setSource(item)}
            className={
              compact
                ? `grid size-7 place-items-center rounded-pill transition-all ${
                    active
                      ? 'bg-page/90 shadow-[0_2px_10px_rgba(0,0,0,0.22),inset_0_1px_0_rgba(255,255,255,0.24)]'
                      : 'opacity-65 hover:opacity-100'
                  }`
                : `flex h-7 items-center justify-center gap-1.5 rounded-[9px] px-1.5 type-caption-2 transition-all ${
                    active
                      ? 'bg-page/90 text-primary shadow-[0_2px_10px_rgba(0,0,0,0.24),inset_0_1px_0_rgba(255,255,255,0.22)]'
                      : 'text-secondary hover:bg-quaternary/60 hover:text-primary'
                  }`
            }
          >
            <SourceIcon source={item} size={compact ? 14 : 13} />
            {!compact && <span className="truncate">{SOURCE_META[item].short}</span>}
          </button>
        );
      })}
    </div>
  );
}
