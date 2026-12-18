import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { cx } from './ui';

// Hand-drawn SVG charts: Veyra needs columns and horizontal bars, not a charting library.
// Marks follow one spec: bars at most 24 px thick with a 4 px rounded end and a square base,
// hairline solid gridlines, text in text colours, and a hover tooltip on every mark. Each chart
// can also be read as a table.

function useWidth<T extends HTMLElement>(): [RefObject<T | null>, number] {
  const ref = useRef<T>(null);
  const [width, setWidth] = useState(640);
  useEffect(() => {
    const element = ref.current;
    if (!element || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(([entry]) => {
      if (entry) setWidth(Math.max(240, Math.floor(entry.contentRect.width)));
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  return [ref, width];
}

/** Rounds an axis maximum up to 1, 2, 2.5 or 5 times a power of ten. */
export function niceMax(value: number): number {
  if (value <= 0) return 1;
  const power = 10 ** Math.floor(Math.log10(value));
  for (const step of [1, 2, 2.5, 5, 10]) {
    if (value <= step * power) return step * power;
  }
  return 10 * power;
}

/** A bar with a 4 px rounded data end and a square base. */
function columnPath(x: number, y: number, width: number, height: number): string {
  const r = Math.min(4, width / 2, height);
  return `M${x},${y + height}V${y + r}Q${x},${y} ${x + r},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${y + height}Z`;
}

function barPath(x: number, y: number, width: number, height: number): string {
  const r = Math.min(4, height / 2, width);
  return `M${x},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${y + height - r}Q${x + width},${y + height} ${x + width - r},${y + height}H${x}Z`;
}

export interface ColumnDatum {
  key: string;
  label: string;
  value: number;
  details: [string, string][];
}

export function ColumnChart({
  data,
  formatValue,
  formatTick,
  label,
  height = 220,
}: {
  data: ColumnDatum[];
  formatValue: (value: number) => string;
  formatTick: (value: number) => string;
  label: string;
  height?: number;
}) {
  const [ref, width] = useWidth<HTMLDivElement>();
  const [active, setActive] = useState<number | null>(null);
  const margin = { top: 12, right: 8, bottom: 26, left: 56 };
  const plotWidth = width - margin.left - margin.right;
  const plotHeight = height - margin.top - margin.bottom;
  const max = niceMax(Math.max(0, ...data.map((datum) => datum.value)));
  const ticks = [0, max / 2, max];
  const band = plotWidth / Math.max(1, data.length);
  const barWidth = Math.max(2, Math.min(24, band - 2));
  const labelEvery = Math.max(1, Math.ceil(data.length / Math.max(1, Math.floor(plotWidth / 64))));
  const y = (value: number) => margin.top + plotHeight - (Math.max(0, value) / max) * plotHeight;
  const activeDatum = active === null ? null : data[active];

  return (
    <div ref={ref} className="relative" onMouseLeave={() => setActive(null)}>
      <svg width={width} height={height} role="img" aria-label={label} className="block overflow-visible">
        {ticks.map((tick) => (
          <g key={tick}>
            <line
              x1={margin.left}
              x2={width - margin.right}
              y1={y(tick)}
              y2={y(tick)}
              className={tick === 0 ? 'stroke-line-strong' : 'stroke-line'}
              strokeWidth={1}
            />
            <text x={margin.left - 8} y={y(tick)} dy="0.32em" textAnchor="end" className="fill-ink-muted text-[11px] tabular">
              {formatTick(tick)}
            </text>
          </g>
        ))}
        {data.map((datum, index) => {
          const x = margin.left + index * band + (band - barWidth) / 2;
          const top = y(datum.value);
          const barHeight = margin.top + plotHeight - top;
          return (
            <g key={datum.key}>
              {barHeight > 0 && (
                <path
                  d={columnPath(x, top, barWidth, barHeight)}
                  className={cx('fill-chart-1 transition-opacity', active !== null && active !== index && 'opacity-40')}
                />
              )}
              {index % labelEvery === 0 && (
                <text
                  x={margin.left + index * band + band / 2}
                  y={height - 8}
                  textAnchor="middle"
                  className="fill-ink-muted text-[11px]"
                >
                  {datum.label}
                </text>
              )}
              {/* The hit area is the whole band, wider and taller than the bar. */}
              <rect
                x={margin.left + index * band}
                y={margin.top}
                width={band}
                height={plotHeight}
                fill="transparent"
                onMouseEnter={() => setActive(index)}
                onFocus={() => setActive(index)}
                onBlur={() => setActive(null)}
                tabIndex={0}
                aria-label={`${datum.label}: ${formatValue(datum.value)}`}
              />
            </g>
          );
        })}
      </svg>
      {activeDatum && active !== null && (
        <Tooltip
          left={Math.min(width - 180, Math.max(0, margin.left + active * band + band / 2 - 90))}
          title={activeDatum.label}
          rows={activeDatum.details}
        />
      )}
    </div>
  );
}

export interface BarDatum {
  key: string;
  label: string;
  value: number;
  details?: [string, string][];
}

/** Horizontal bars for ranked or staged values, with the value at each bar's tip. */
export function BarList({
  data,
  formatValue,
  label,
}: {
  data: BarDatum[];
  formatValue: (value: number) => string;
  label: string;
}) {
  const [ref, width] = useWidth<HTMLDivElement>();
  const [active, setActive] = useState<number | null>(null);
  const labelWidth = Math.min(180, Math.floor(width * 0.36));
  const valueWidth = 72;
  const plotWidth = Math.max(40, width - labelWidth - valueWidth - 12);
  const rowHeight = 32;
  const barHeight = 14;
  const max = Math.max(1, ...data.map((datum) => datum.value));
  const height = data.length * rowHeight;
  const activeDatum = active === null ? null : data[active];

  return (
    <div ref={ref} className="relative" onMouseLeave={() => setActive(null)}>
      <svg width={width} height={height} role="img" aria-label={label} className="block">
        {data.map((datum, index) => {
          const top = index * rowHeight;
          const barWidth = (datum.value / max) * plotWidth;
          return (
            <g key={datum.key}>
              <text x={0} y={top + rowHeight / 2} dy="0.32em" className="fill-ink text-[13px]">
                {truncate(datum.label, Math.floor(labelWidth / 7))}
              </text>
              <line
                x1={labelWidth}
                x2={labelWidth}
                y1={top + 4}
                y2={top + rowHeight - 4}
                className="stroke-line-strong"
                strokeWidth={1}
              />
              {barWidth > 0 && (
                <path
                  d={barPath(labelWidth, top + (rowHeight - barHeight) / 2, barWidth, barHeight)}
                  className={cx('fill-chart-1 transition-opacity', active !== null && active !== index && 'opacity-40')}
                />
              )}
              <text
                x={labelWidth + barWidth + 8}
                y={top + rowHeight / 2}
                dy="0.32em"
                className="fill-ink-muted text-[12px] tabular"
              >
                {formatValue(datum.value)}
              </text>
              <rect
                x={0}
                y={top}
                width={width}
                height={rowHeight}
                fill="transparent"
                onMouseEnter={() => setActive(index)}
              />
            </g>
          );
        })}
      </svg>
      {activeDatum?.details && active !== null && (
        <Tooltip
          left={Math.min(width - 180, labelWidth + 16)}
          top={(active + 1) * rowHeight + 4}
          title={activeDatum.label}
          rows={activeDatum.details}
        />
      )}
    </div>
  );
}

function truncate(text: string, length: number): string {
  return text.length > length ? `${text.slice(0, Math.max(1, length - 1))}…` : text;
}

function Tooltip({ left, top = 0, title, rows }: { left: number; top?: number; title: string; rows: [string, string][] }) {
  return (
    <div
      className="pointer-events-none absolute z-10 w-[180px] rounded-lg border border-line bg-surface px-3 py-2 text-xs shadow-lg"
      style={{ left, top }}
    >
      <p className="mb-1 font-medium text-ink">{title}</p>
      {rows.map(([name, value]) => (
        <p key={name} className="flex justify-between gap-3 text-ink-muted">
          <span>{name}</span>
          <span className="text-ink tabular">{value}</span>
        </p>
      ))}
    </div>
  );
}

/** A chart with a switch to the same numbers as a table, for screen readers and exact values. */
export function ChartFrame({ chart, table }: { chart: ReactNode; table: ReactNode }) {
  const [asTable, setAsTable] = useState(false);
  return (
    <div>
      <div className="mb-2 flex justify-end">
        <button
          type="button"
          onClick={() => setAsTable((value) => !value)}
          className="text-xs text-ink-muted underline-offset-4 hover:text-ink hover:underline"
          aria-pressed={asTable}
        >
          {asTable ? 'Show chart' : 'Show table'}
        </button>
      </div>
      {asTable ? table : chart}
    </div>
  );
}
