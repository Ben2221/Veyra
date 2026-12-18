import { Link } from 'react-router';
import { useTheme } from '../lib/theme';
import { MoonIcon, SunIcon } from './icons';

export function Logo({ to = '/', suffix }: { to?: string; suffix?: string }) {
  return (
    <Link to={to} className="group inline-flex items-center gap-2.5" aria-label={suffix ? `Veyra ${suffix}` : 'Veyra home'}>
      <svg viewBox="0 0 32 32" className="size-7" aria-hidden="true">
        <rect width="32" height="32" rx="8" className="fill-accent" />
        <path
          d="M9 10l7 13 7-13"
          fill="none"
          className="stroke-on-accent"
          strokeWidth="3"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      <span className="text-[17px] font-semibold tracking-tight text-ink">Veyra</span>
      {suffix && <span className="rounded-md bg-subtle px-1.5 py-0.5 text-xs font-medium text-ink-muted">{suffix}</span>}
    </Link>
  );
}

export function ThemeToggle() {
  const [theme, toggle] = useTheme();
  const label = theme === 'dark' ? 'Use light theme' : 'Use dark theme';
  return (
    <button
      type="button"
      onClick={toggle}
      aria-label={label}
      title={label}
      className="grid size-9 place-items-center rounded-lg text-ink-muted transition-colors hover:bg-subtle hover:text-ink"
    >
      {theme === 'dark' ? <SunIcon /> : <MoonIcon />}
    </button>
  );
}
