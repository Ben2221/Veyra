import type { ColumnDatum } from '../components/charts';
import type { Range } from '../lib/api/endpoints';
import type { RevenueDay } from '../lib/api/types';
import { daysAgo, formatMinor, formatNumber, isoDay } from '../lib/format';

/** The last `days` UTC days, today included. */
export function lastDays(days: number, today = new Date()): Range {
  return { from: isoDay(daysAgo(days - 1, today)), to: isoDay(today) };
}

export interface RevenueSummary {
  currency: string;
  orders: number;
  grossMinor: number;
  refundedMinor: number;
  netMinor: number;
  /** One entry per day of the range, including days without orders. */
  days: RevenueDay[];
  otherCurrencies: string[];
}

/**
 * Totals the report for its main currency. Amounts in different currencies are never added
 * together; the others are named so that nobody mistakes the total for all sales.
 */
export function summariseRevenue(rows: RevenueDay[], range: Range): RevenueSummary {
  const byCurrency = new Map<string, number>();
  rows.forEach((row) => byCurrency.set(row.currency, (byCurrency.get(row.currency) ?? 0) + row.orders));
  const currency = [...byCurrency.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] ?? 'USD';
  const mine = rows.filter((row) => row.currency === currency);
  const byDate = new Map(mine.map((row) => [row.date, row]));
  const days: RevenueDay[] = [];
  for (let day = new Date(`${range.from}T00:00:00Z`); isoDay(day) <= range.to; day.setUTCDate(day.getUTCDate() + 1)) {
    const date = isoDay(day);
    days.push(byDate.get(date) ?? { date, currency, orders: 0, grossMinor: 0, refundedMinor: 0, netMinor: 0 });
  }
  const sum = (key: 'orders' | 'grossMinor' | 'refundedMinor' | 'netMinor') => mine.reduce((total, row) => total + row[key], 0);
  return {
    currency,
    orders: sum('orders'),
    grossMinor: sum('grossMinor'),
    refundedMinor: sum('refundedMinor'),
    netMinor: sum('netMinor'),
    days,
    otherCurrencies: [...byCurrency.keys()].filter((code) => code !== currency),
  };
}

const shortDay = new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' });

export function revenueColumns(summary: RevenueSummary): ColumnDatum[] {
  return summary.days.map((day) => ({
    key: day.date,
    label: shortDay.format(new Date(`${day.date}T00:00:00Z`)),
    value: day.netMinor,
    details: [
      ['Orders', formatNumber(day.orders)],
      ['Gross', formatMinor(day.grossMinor, day.currency)],
      ['Refunded', formatMinor(day.refundedMinor, day.currency)],
      ['Net', formatMinor(day.netMinor, day.currency)],
    ],
  }));
}

/** Axis labels in whole currency units: $0, $500, $1K. */
export function compactMoneyTick(currency: string) {
  const format = new Intl.NumberFormat('en-US', { style: 'currency', currency, notation: 'compact', maximumFractionDigits: 1 });
  return (minor: number) => format.format(minor / 100);
}

export function percent(part: number, whole: number): string {
  if (whole === 0) return '—';
  return `${((part / whole) * 100).toFixed(part === whole || part === 0 ? 0 : 1)}%`;
}
