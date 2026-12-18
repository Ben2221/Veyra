import { describe, expect, it } from 'vitest';
import { lastDays, percent, summariseRevenue } from './analytics';

describe('revenue summary', () => {
  const range = { from: '2026-12-01', to: '2026-12-05' };

  it('fills days without sales with zeros, so the chart has no gaps', () => {
    const summary = summariseRevenue(
      [
        { date: '2026-12-02', currency: 'USD', orders: 2, grossMinor: 5000, refundedMinor: 0, netMinor: 5000 },
        { date: '2026-12-04', currency: 'USD', orders: 1, grossMinor: 1800, refundedMinor: 1800, netMinor: 0 },
      ],
      range,
    );
    expect(summary.days.map((day) => day.date)).toEqual(['2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04', '2026-12-05']);
    expect(summary.days.map((day) => day.netMinor)).toEqual([0, 5000, 0, 0, 0]);
    expect(summary).toMatchObject({ orders: 3, grossMinor: 6800, refundedMinor: 1800, netMinor: 5000 });
  });

  it('never adds amounts in different currencies together', () => {
    const summary = summariseRevenue(
      [
        { date: '2026-12-01', currency: 'USD', orders: 3, grossMinor: 9000, refundedMinor: 0, netMinor: 9000 },
        { date: '2026-12-01', currency: 'EUR', orders: 1, grossMinor: 2000, refundedMinor: 0, netMinor: 2000 },
      ],
      range,
    );
    expect(summary.currency).toBe('USD');
    expect(summary.grossMinor).toBe(9000);
    expect(summary.otherCurrencies).toEqual(['EUR']);
  });

  it('counts the range in UTC days, today included', () => {
    expect(lastDays(7, new Date('2026-12-18T23:30:00Z'))).toEqual({ from: '2026-12-12', to: '2026-12-18' });
  });

  it('shows no percentage of nothing', () => {
    expect(percent(0, 0)).toBe('—');
    expect(percent(1, 3)).toBe('33.3%');
    expect(percent(3, 3)).toBe('100%');
  });
});
