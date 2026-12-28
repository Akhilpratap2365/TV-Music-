import { create } from 'zustand';
import { persist } from 'zustand/middleware';

export type MusicSource = 'youtube' | 'spotify' | 'apple';

export const SOURCE_ORDER: readonly MusicSource[] = ['youtube', 'spotify', 'apple'];

export function sourceLabel(source: MusicSource): string {
  switch (source) {
    case 'youtube':
      return 'YouTube Music';
    case 'spotify':
      return 'Spotify';
    case 'apple':
      return 'Apple Music';
  }
}

interface MusicSourceState {
  source: MusicSource;
  setSource: (source: MusicSource) => void;
  cycleSource: () => MusicSource;
}

export const useMusicSource = create<MusicSourceState>()(
  persist(
    (set, get) => ({
      source: 'youtube',
      setSource: (source) => set({ source }),
      cycleSource: () => {
        const current = get().source;
        const idx = SOURCE_ORDER.indexOf(current);
        const next = SOURCE_ORDER[(idx + 1) % SOURCE_ORDER.length] ?? 'youtube';
        set({ source: next });
        return next;
      },
    }),
    { name: 'musicplus:source', version: 1 },
  ),
);
