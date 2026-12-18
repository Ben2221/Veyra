import type { Money, OrderStatus } from './api/types';

const currencyFormats = new Map<string, Intl.NumberFormat>();

/** Formats minor units, so that no amount ever passes through a floating-point price. */
export function formatMoney(money: Money | null | undefined): string {
  if (!money) return '—';
  return formatMinor(money.amountMinor, money.currency);
}

export function formatMinor(amountMinor: number, currency: string): string {
  let format = currencyFormats.get(currency);
  if (!format) {
    format = new Intl.NumberFormat('en-US', { style: 'currency', currency });
    currencyFormats.set(currency, format);
  }
  const digits = format.resolvedOptions().maximumFractionDigits ?? 2;
  return format.format(amountMinor / 10 ** digits);
}

/** Turns a price typed by a person into minor units, or null if it is not a price. */
export function parseMinor(text: string): number | null {
  const trimmed = text.trim();
  if (!/^\d+(\.\d{1,2})?$/.test(trimmed)) return null;
  const [whole = '0', fraction = ''] = trimmed.split('.');
  return Number(whole) * 100 + Number(fraction.padEnd(2, '0'));
}

export function minorToText(amountMinor: number): string {
  return (amountMinor / 100).toFixed(2);
}

const dateTime = new Intl.DateTimeFormat('en-US', { dateStyle: 'medium', timeStyle: 'short' });
const dateOnly = new Intl.DateTimeFormat('en-US', { dateStyle: 'medium' });
const number = new Intl.NumberFormat('en-US');

export function formatDateTime(iso: string | null | undefined): string {
  return iso ? dateTime.format(new Date(iso)) : '—';
}

export function formatDate(iso: string | null | undefined): string {
  return iso ? dateOnly.format(new Date(iso)) : '—';
}

export function formatNumber(value: number): string {
  return number.format(value);
}

/** "3 minutes ago", for times that are recent. */
export function formatRelative(iso: string, now = Date.now()): string {
  const seconds = Math.round((new Date(iso).getTime() - now) / 1000);
  const units: [Intl.RelativeTimeFormatUnit, number][] = [
    ['day', 86_400],
    ['hour', 3_600],
    ['minute', 60],
  ];
  const relative = new Intl.RelativeTimeFormat('en-US', { numeric: 'auto' });
  for (const [unit, size] of units) {
    if (Math.abs(seconds) >= size) return relative.format(Math.round(seconds / size), unit);
  }
  return 'just now';
}

const statusLabels: Record<OrderStatus, string> = {
  PENDING: 'Placed',
  INVENTORY_RESERVED: 'Stock reserved',
  PAYMENT_PENDING: 'Awaiting payment',
  CONFIRMED: 'Confirmed',
  PROCESSING: 'Being prepared',
  SHIPPED: 'Shipped',
  DELIVERED: 'Delivered',
  CANCELLATION_PENDING: 'Cancelling',
  CANCELLED: 'Cancelled',
  FAILED: 'Not completed',
  REFUND_PENDING: 'Refund in progress',
  REFUNDED: 'Refunded',
};

export function orderStatusLabel(status: OrderStatus): string {
  return statusLabels[status] ?? status;
}

/** "PAYMENT_NOT_READY" to "Payment not ready", for enum values that have no label of their own. */
export function humanize(value: string): string {
  const text = value.toLowerCase().replace(/_/g, ' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** The UTC day, as the analytics endpoints count days. */
export function isoDay(date: Date): string {
  return date.toISOString().slice(0, 10);
}

export function daysAgo(days: number, from = new Date()): Date {
  const date = new Date(from);
  date.setUTCDate(date.getUTCDate() - days);
  return date;
}
