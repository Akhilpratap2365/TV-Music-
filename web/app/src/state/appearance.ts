import { create } from 'zustand';
import { persist } from 'zustand/middleware';

export function applyLiquidGlass(enabled: boolean) {
  if (typeof document === 'undefined') return;
  document.documentElement.dataset.liquidGlass = enabled ? 'max' : 'standard';
}

interface AppearanceState {
  /** Max Liquid Glass frosted surfaces & luminous rims — ON by default. */
  liquidGlass: boolean;
  setLiquidGlass: (enabled: boolean) => void;
}

export const useAppearance = create<AppearanceState>()(
  persist(
    (set) => ({
      liquidGlass: true,
      setLiquidGlass: (liquidGlass) => {
        applyLiquidGlass(liquidGlass);
        set({ liquidGlass });
      },
    }),
    {
      name: 'musicplus:appearance',
      version: 1,
      onRehydrateStorage: () => (state) => {
        applyLiquidGlass(state?.liquidGlass ?? true);
      },
    },
  ),
);
