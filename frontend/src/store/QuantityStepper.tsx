import { MinusIcon, PlusIcon } from '../components/icons';
import { cx } from '../components/ui';

/** The cart holds at most 99 of one item. */
export const MAX_QUANTITY = 99;

export function QuantityStepper({
  value,
  onChange,
  disabled,
  label,
  size = 'lg',
}: {
  value: number;
  onChange: (value: number) => void;
  disabled?: boolean;
  label: string;
  size?: 'sm' | 'lg';
}) {
  const button = cx(
    'grid place-items-center text-ink-muted hover:text-ink disabled:opacity-40 disabled:pointer-events-none',
    size === 'lg' ? 'size-11' : 'size-8',
  );
  return (
    <div
      role="group"
      aria-label={label}
      className={cx('inline-flex items-center rounded-lg border border-line-strong bg-surface', disabled && 'opacity-60')}
    >
      <button type="button" className={button} onClick={() => onChange(value - 1)} disabled={disabled || value <= 1} aria-label="Decrease quantity">
        <MinusIcon />
      </button>
      <span className={cx('text-center text-sm text-ink tabular', size === 'lg' ? 'w-8' : 'w-6')} aria-live="polite">
        {value}
      </span>
      <button
        type="button"
        className={button}
        onClick={() => onChange(value + 1)}
        disabled={disabled || value >= MAX_QUANTITY}
        aria-label="Increase quantity"
      >
        <PlusIcon />
      </button>
    </div>
  );
}
