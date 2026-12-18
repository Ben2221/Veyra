import {
  forwardRef,
  useId,
  type ButtonHTMLAttributes,
  type HTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
  type SelectHTMLAttributes,
  type TextareaHTMLAttributes,
} from 'react';
import { Link, type LinkProps } from 'react-router';
import { ApiError } from '../lib/api/client';
import { AlertIcon, ChevronLeftIcon, ChevronRightIcon, InfoIcon, RefreshIcon } from './icons';

export function cx(...classes: (string | false | null | undefined)[]): string {
  return classes.filter(Boolean).join(' ');
}

// Buttons

type Variant = 'primary' | 'secondary' | 'ghost' | 'danger';
type Size = 'sm' | 'md' | 'lg';

const variantClasses: Record<Variant, string> = {
  primary: 'bg-accent text-on-accent hover:bg-accent-hover shadow-sm',
  secondary: 'bg-surface text-ink border border-line-strong hover:bg-subtle',
  ghost: 'text-ink-muted hover:text-ink hover:bg-subtle',
  danger: 'bg-surface text-negative border border-line-strong hover:bg-negative-soft hover:border-negative/40',
};

const sizeClasses: Record<Size, string> = {
  sm: 'h-8 px-3 text-[13px] gap-1.5',
  md: 'h-9 px-4 text-sm gap-2',
  lg: 'h-11 px-5 text-[15px] gap-2',
};

export function buttonClasses(variant: Variant = 'secondary', size: Size = 'md', className?: string): string {
  return cx(
    'inline-flex items-center justify-center rounded-lg font-medium whitespace-nowrap transition-colors duration-150',
    'disabled:opacity-50 disabled:pointer-events-none select-none',
    variantClasses[variant],
    sizeClasses[size],
    className,
  );
}

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: Variant;
  size?: Size;
  loading?: boolean;
}

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'secondary', size = 'md', loading = false, className, children, disabled, type = 'button', ...props },
  ref,
) {
  return (
    <button
      ref={ref}
      type={type}
      className={buttonClasses(variant, size, className)}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      {...props}
    >
      {loading && <Spinner className="size-3.5" />}
      {children}
    </button>
  );
});

export function ButtonLink({
  variant = 'secondary',
  size = 'md',
  className,
  ...props
}: LinkProps & { variant?: Variant; size?: Size }) {
  return <Link className={buttonClasses(variant, size, className)} {...props} />;
}

// Form controls

/** Full width unless the caller sets a width, since two width classes would fight. */
function width(className: string | undefined): string {
  return className && /(^|\s)(w-|max-w-|flex-)/.test(className) ? '' : 'w-full';
}

const controlClasses =
  'rounded-lg border border-line-strong bg-surface px-3 text-sm text-ink placeholder:text-ink-faint ' +
  'transition-colors hover:border-ink-faint focus:border-accent focus:outline-none focus:ring-2 focus:ring-accent/20 ' +
  'disabled:opacity-60 aria-[invalid=true]:border-negative aria-[invalid=true]:focus:ring-negative/20';

interface FieldProps {
  label: string;
  error?: string;
  hint?: string;
  className?: string;
  children: (props: { id: string; 'aria-invalid'?: boolean; 'aria-describedby'?: string }) => ReactNode;
}

/** Labels a control and connects its hint and error for screen readers. */
export function Field({ label, error, hint, className, children }: FieldProps) {
  const id = useId();
  const describedBy = error ? `${id}-error` : hint ? `${id}-hint` : undefined;
  return (
    <div className={cx('flex flex-col gap-1.5', className)}>
      <label htmlFor={id} className="text-[13px] font-medium text-ink">
        {label}
      </label>
      {children({ id, 'aria-invalid': error ? true : undefined, 'aria-describedby': describedBy })}
      {error ? (
        <p id={`${id}-error`} className="text-[13px] text-negative">
          {error}
        </p>
      ) : hint ? (
        <p id={`${id}-hint`} className="text-[13px] text-ink-faint">
          {hint}
        </p>
      ) : null}
    </div>
  );
}

export const Input = forwardRef<HTMLInputElement, InputHTMLAttributes<HTMLInputElement>>(function Input(
  { className, ...props },
  ref,
) {
  return <input ref={ref} className={cx(controlClasses, width(className), 'h-9', className)} {...props} />;
});

export const Textarea = forwardRef<HTMLTextAreaElement, TextareaHTMLAttributes<HTMLTextAreaElement>>(
  function Textarea({ className, ...props }, ref) {
    return <textarea ref={ref} className={cx(controlClasses, width(className), 'min-h-24 py-2 leading-6', className)} {...props} />;
  },
);

export const Select = forwardRef<HTMLSelectElement, SelectHTMLAttributes<HTMLSelectElement>>(function Select(
  { className, children, ...props },
  ref,
) {
  return (
    <select ref={ref} className={cx(controlClasses, width(className), 'h-9 pr-8 appearance-none bg-no-repeat select-chevron', className)} {...props}>
      {children}
    </select>
  );
});

export function Checkbox({ label, ...props }: InputHTMLAttributes<HTMLInputElement> & { label: string }) {
  return (
    <label className="inline-flex items-center gap-2 text-sm text-ink cursor-pointer select-none">
      <input type="checkbox" className="size-4 rounded border-line-strong accent-[var(--accent)]" {...props} />
      {label}
    </label>
  );
}

// Surfaces

export function Card({ className, children, ...props }: { className?: string; children: ReactNode } & HTMLAttributes<HTMLElement>) {
  return (
    <section className={cx('min-w-0 rounded-xl border border-line bg-surface shadow-card', className)} {...props}>
      {children}
    </section>
  );
}

export function CardHeader({ title, description, actions }: { title: ReactNode; description?: ReactNode; actions?: ReactNode }) {
  return (
    <header className="flex flex-wrap items-start justify-between gap-3 border-b border-line px-5 py-4">
      <div className="min-w-0">
        <h2 className="text-[15px] font-semibold tracking-tight text-ink">{title}</h2>
        {description && <p className="mt-0.5 text-[13px] text-ink-muted">{description}</p>}
      </div>
      {actions && <div className="flex items-center gap-2">{actions}</div>}
    </header>
  );
}

export function PageHeader({
  title,
  description,
  actions,
  eyebrow,
}: {
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  eyebrow?: ReactNode;
}) {
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
      <div className="min-w-0">
        {eyebrow && <div className="mb-1 text-[13px] text-ink-muted">{eyebrow}</div>}
        <h1 className="text-2xl font-semibold tracking-tight text-ink">{title}</h1>
        {description && <p className="mt-1 max-w-2xl text-sm text-ink-muted">{description}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}

// Badges

export type Tone = 'neutral' | 'accent' | 'positive' | 'warning' | 'negative' | 'info';

const toneClasses: Record<Tone, string> = {
  neutral: 'bg-subtle text-ink-muted border-line',
  accent: 'bg-accent-soft text-accent border-accent/20',
  positive: 'bg-positive-soft text-positive border-positive/20',
  warning: 'bg-warning-soft text-warning border-warning/25',
  negative: 'bg-negative-soft text-negative border-negative/20',
  info: 'bg-info-soft text-info border-info/20',
};

export function Badge({ tone = 'neutral', children, className }: { tone?: Tone; children: ReactNode; className?: string }) {
  return (
    <span
      className={cx(
        'inline-flex items-center gap-1.5 rounded-md border px-2 py-0.5 text-xs font-medium whitespace-nowrap',
        toneClasses[tone],
        className,
      )}
    >
      {children}
    </span>
  );
}

export function Dot({ tone }: { tone: Tone }) {
  const color: Record<Tone, string> = {
    neutral: 'bg-ink-faint',
    accent: 'bg-accent',
    positive: 'bg-positive',
    warning: 'bg-warning',
    negative: 'bg-negative',
    info: 'bg-info',
  };
  return <span className={cx('inline-block size-1.5 rounded-full', color[tone])} aria-hidden="true" />;
}

// Feedback

export function Spinner({ className }: { className?: string }) {
  return (
    <svg className={cx('animate-spin', className ?? 'size-4')} viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <circle cx="12" cy="12" r="9" stroke="currentColor" strokeOpacity="0.2" strokeWidth="3" />
      <path d="M21 12a9 9 0 0 0-9-9" stroke="currentColor" strokeWidth="3" strokeLinecap="round" />
    </svg>
  );
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cx('animate-pulse rounded-md bg-subtle', className)} aria-hidden="true" />;
}

export function LoadingBlock({ label = 'Loading', rows = 4 }: { label?: string; rows?: number }) {
  return (
    <div role="status" aria-label={label} className="space-y-3 p-5">
      {Array.from({ length: rows }, (_, index) => (
        <Skeleton key={index} className={cx('h-4', index % 3 === 2 ? 'w-2/3' : 'w-full')} />
      ))}
      <span className="sr-only">{label}…</span>
    </div>
  );
}

export function EmptyState({
  title,
  description,
  action,
  icon,
}: {
  title: string;
  description?: ReactNode;
  action?: ReactNode;
  icon?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center justify-center px-6 py-14 text-center">
      {icon && <div className="mb-3 grid size-10 place-items-center rounded-full bg-subtle text-ink-muted">{icon}</div>}
      <p className="text-[15px] font-medium text-ink">{title}</p>
      {description && <p className="mt-1 max-w-sm text-sm text-ink-muted">{description}</p>}
      {action && <div className="mt-5">{action}</div>}
    </div>
  );
}

export function ErrorState({ error, onRetry, title }: { error: unknown; onRetry?: () => void; title?: string }) {
  const problem = error instanceof ApiError ? error : null;
  return (
    <div role="alert" className="flex flex-col items-center justify-center px-6 py-12 text-center">
      <div className="mb-3 grid size-10 place-items-center rounded-full bg-negative-soft text-negative">
        <AlertIcon />
      </div>
      <p className="text-[15px] font-medium text-ink">{title ?? 'This could not be loaded'}</p>
      <p className="mt-1 max-w-md text-sm text-ink-muted">{problem?.detail ?? 'Something went wrong. Try again.'}</p>
      {problem?.correlationId && (
        <p className="mt-2 font-mono text-xs text-ink-faint">Reference {problem.correlationId}</p>
      )}
      {onRetry && (
        <Button className="mt-5" size="sm" onClick={onRetry}>
          <RefreshIcon /> Try again
        </Button>
      )}
    </div>
  );
}

export function Alert({ tone = 'info', title, children }: { tone?: 'info' | 'warning' | 'negative' | 'positive'; title?: string; children?: ReactNode }) {
  const classes = {
    info: 'border-info/25 bg-info-soft text-info',
    warning: 'border-warning/30 bg-warning-soft text-warning',
    negative: 'border-negative/25 bg-negative-soft text-negative',
    positive: 'border-positive/25 bg-positive-soft text-positive',
  }[tone];
  return (
    <div role={tone === 'negative' ? 'alert' : 'status'} className={cx('flex gap-3 rounded-lg border px-4 py-3 text-sm', classes)}>
      <span className="mt-0.5 shrink-0">{tone === 'info' ? <InfoIcon /> : <AlertIcon />}</span>
      <div className="min-w-0 text-ink">
        {title && <p className="font-medium">{title}</p>}
        {children && <div className={cx(title && 'mt-0.5', 'text-ink-muted')}>{children}</div>}
      </div>
    </div>
  );
}

/** Shows what went wrong with a form submission, with the reference support would ask for. */
export function FormError({ error }: { error: unknown }) {
  if (!error) return null;
  const problem = error instanceof ApiError ? error : null;
  return (
    <Alert tone="negative" title={problem?.detail ?? 'Something went wrong. Try again.'}>
      {problem?.correlationId ? <span className="font-mono text-xs">Reference {problem.correlationId}</span> : null}
    </Alert>
  );
}

// Tables

export function Table({ children, label }: { children: ReactNode; label: string }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-sm" aria-label={label}>
        {children}
      </table>
    </div>
  );
}

export function Th({ children, align = 'left', className }: { children?: ReactNode; align?: 'left' | 'right'; className?: string }) {
  return (
    <th
      scope="col"
      className={cx(
        'border-b border-line bg-subtle/60 px-4 py-2.5 text-xs font-medium tracking-wide text-ink-muted whitespace-nowrap first:pl-5 last:pr-5',
        align === 'right' ? 'text-right' : 'text-left',
        className,
      )}
    >
      {children}
    </th>
  );
}

export function Td({ children, align = 'left', className }: { children?: ReactNode; align?: 'left' | 'right'; className?: string }) {
  return (
    <td
      className={cx(
        'border-b border-line px-4 py-3 align-middle first:pl-5 last:pr-5',
        align === 'right' && 'text-right tabular',
        className,
      )}
    >
      {children}
    </td>
  );
}

export function Pagination({
  page,
  totalPages,
  totalItems,
  onChange,
  noun = 'results',
}: {
  page: number;
  totalPages: number;
  totalItems: number;
  onChange: (page: number) => void;
  noun?: string;
}) {
  if (totalItems === 0) return null;
  return (
    <nav aria-label="Pagination" className="flex items-center justify-between gap-4 px-5 py-3 text-[13px] text-ink-muted">
      <span className="tabular">
        {totalItems.toLocaleString('en-US')} {noun}
        {totalPages > 1 && (
          <>
            {' '}
            · page {page + 1} of {totalPages}
          </>
        )}
      </span>
      {totalPages > 1 && (
        <div className="flex gap-1">
          <Button size="sm" variant="ghost" disabled={page === 0} onClick={() => onChange(page - 1)} aria-label="Previous page">
            <ChevronLeftIcon />
          </Button>
          <Button
            size="sm"
            variant="ghost"
            disabled={page + 1 >= totalPages}
            onClick={() => onChange(page + 1)}
            aria-label="Next page"
          >
            <ChevronRightIcon />
          </Button>
        </div>
      )}
    </nav>
  );
}

export function Stat({
  label,
  value,
  detail,
  tone,
}: {
  label: string;
  value: ReactNode;
  detail?: ReactNode;
  tone?: Tone;
}) {
  return (
    <div className="rounded-xl border border-line bg-surface p-5 shadow-card">
      <p className="flex items-center gap-2 text-[13px] text-ink-muted">
        {tone && <Dot tone={tone} />}
        {label}
      </p>
      <p className="mt-2 text-2xl font-semibold tracking-tight text-ink tabular">{value}</p>
      {detail && <p className="mt-1 text-[13px] text-ink-faint">{detail}</p>}
    </div>
  );
}

export function DescriptionList({ items }: { items: [string, ReactNode][] }) {
  return (
    <dl className="grid grid-cols-[minmax(7rem,auto)_1fr] gap-x-6 gap-y-2.5 text-sm">
      {items.map(([term, value]) => (
        <div key={term} className="contents">
          <dt className="text-ink-muted">{term}</dt>
          <dd className="min-w-0 break-words text-ink">{value}</dd>
        </div>
      ))}
    </dl>
  );
}

export function Mono({ children, className }: { children: ReactNode; className?: string }) {
  return <span className={cx('whitespace-nowrap font-mono text-[13px] tracking-tight', className)}>{children}</span>;
}

/** The first eight characters of an identifier, with the whole one on hover. */
export function ShortId({ id }: { id: string }) {
  return (
    <span title={id} className="font-mono text-[13px] text-ink-muted">
      {id.slice(0, 8)}
    </span>
  );
}
