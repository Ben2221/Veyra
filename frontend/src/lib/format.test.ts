import { describe, expect, it } from 'vitest';
import { formatMinor, formatMoney, humanize, parseMinor } from './format';

describe('money', () => {
  it('formats minor units without floating-point drift', () => {
    expect(formatMoney({ amountMinor: 1800, currency: 'USD' })).toBe('$18.00');
    expect(formatMinor(1, 'USD')).toBe('$0.01');
    expect(formatMinor(123456789, 'USD')).toBe('$1,234,567.89');
  });

  it('respects currencies without minor units', () => {
    expect(formatMinor(1500, 'JPY')).toBe('¥1,500');
  });

  it('shows a dash when there is no amount', () => {
    expect(formatMoney(null)).toBe('—');
  });

  it('reads prices that people type', () => {
    expect(parseMinor('18')).toBe(1800);
    expect(parseMinor('18.5')).toBe(1850);
    expect(parseMinor(' 0.07 ')).toBe(7);
    expect(parseMinor('18.505')).toBeNull();
    expect(parseMinor('-3')).toBeNull();
    expect(parseMinor('abc')).toBeNull();
    expect(parseMinor('')).toBeNull();
  });
});

describe('humanize', () => {
  it('turns enum values into sentences', () => {
    expect(humanize('INVENTORY_UNAVAILABLE')).toBe('Inventory unavailable');
  });
});
