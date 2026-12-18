import { NavLink } from 'react-router';
import { cx } from '../components/ui';

export function AccountTabs() {
  const tab = ({ isActive }: { isActive: boolean }) =>
    cx(
      '-mb-px border-b-2 px-1 pb-3 text-sm transition-colors',
      isActive ? 'border-accent font-medium text-ink' : 'border-transparent text-ink-muted hover:text-ink',
    );
  return (
    <nav aria-label="Account" className="mt-6 flex gap-6 border-b border-line">
      <NavLink to="/account/orders" className={tab}>
        Orders
      </NavLink>
      <NavLink to="/account" end className={tab}>
        Profile
      </NavLink>
    </nav>
  );
}
