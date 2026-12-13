import type { ReactNode } from "react";

/** 18px line icons: 1.4 stroke, no fill. */
function Icon({ children, size = 18 }: { children: ReactNode; size?: number }) {
  return (
    <svg
      viewBox="0 0 18 18"
      width={size}
      height={size}
      fill="none"
      stroke="currentColor"
      strokeWidth={1.4}
      aria-hidden="true"
      focusable="false"
    >
      {children}
    </svg>
  );
}

export const MocksIcon = () => <Icon><path d="M3 4h12v3H3zM3 9.5h12v4.5H3z" /></Icon>;
export const TrafficIcon = () => <Icon><path d="M2 13l4-5 3 3 3-6 4 8" /></Icon>;
export const FaultsIcon = () => <Icon><path d="M10 2 4 10h4l-1 6 7-9h-4z" /></Icon>;
export const ActivityIcon = () => <Icon><path d="M3 5h12M3 9h12M3 13h8" /></Icon>;
export const SettingsIcon = () => (
  <Icon>
    <circle cx="9" cy="9" r="2.5" />
    <path d="M9 2v2.5M9 13.5V16M2 9h2.5M13.5 9H16M4 4l1.8 1.8M12.2 12.2 14 14M14 4l-1.8 1.8M5.8 12.2 4 14" />
  </Icon>
);
export const AgentIcon = () => <Icon size={17}><path d="M3 4h12v8H8l-3 3v-3H3z" /></Icon>;
export const CodeIcon = () => <Icon size={17}><path d="M6 5 2.5 9 6 13M12 5l3.5 4-3.5 4" /></Icon>;
export const InfoIcon = () => (
  <Icon size={17}>
    <circle cx="9" cy="9" r="6.5" />
    <path d="M9 8v4.5M9 5.5v.5" />
  </Icon>
);

/** The Rift Slash mark (img/mark.svg). Fixed brand colors: it reads the same on both themes. */
export function RiftMark({ size = 18 }: { size?: number }) {
  return (
    <svg viewBox="0 0 48 48" width={size} height={size} aria-hidden="true" focusable="false" className="shrink-0">
      <rect x="0.5" y="0.5" width="47" height="47" rx="8" fill="#262626" stroke="#353535" />
      <polygon points="10,11 27.31,11 14.6,33 10,33" fill="#e6e6e6" />
      <polygon points="33.4,15 38,15 38,37 20.69,37" fill="#e6e6e6" />
      <line x1="34.39" y1="6" x2="13.61" y2="42" stroke="#e8b84a" strokeWidth="3" />
    </svg>
  );
}

/** The mark, then `mock` and `rift` joined by a short slanted amber stroke. */
export function Wordmark() {
  return (
    <span className="inline-flex items-center gap-2 text-[14px] font-semibold tracking-[-0.01em]" aria-label="mockrift">
      <RiftMark />
      <span aria-hidden="true">
        mock
        <i className="mx-px mb-1 inline-block h-[2px] w-2 -skew-x-[30deg] bg-accent" />
        rift
      </span>
    </span>
  );
}
