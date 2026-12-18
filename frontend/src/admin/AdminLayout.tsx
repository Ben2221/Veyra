import { useState, type ReactNode } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router';
import type { Role } from '../lib/api/types';
import { useAuth } from '../lib/auth';
import { Logo, ThemeToggle } from '../components/brand';
import {
  BoxIcon,
  BuildingIcon,
  CardIcon,
  ChartIcon,
  GridIcon,
  LayersIcon,
  LogoutIcon,
  MailIcon,
  MenuIcon,
  ReceiptIcon,
  ReturnIcon,
  StoreIcon,
  TagIcon,
  TruckIcon,
  UsersIcon,
  XIcon,
} from '../components/icons';
import { cx } from '../components/ui';

interface NavItem {
  to: string;
  label: string;
  icon: ReactNode;
  roles: Role[];
  end?: boolean;
}

const ADMIN: Role[] = ['ADMIN'];
const STAFF: Role[] = ['ADMIN', 'WAREHOUSE_MANAGER'];

/** Each entry lists the roles whose requests the gateway accepts for that page. */
const sections: { title: string; items: NavItem[] }[] = [
  {
    title: 'Insights',
    items: [
      { to: '/admin', label: 'Overview', icon: <GridIcon />, roles: STAFF, end: true },
      { to: '/admin/analytics', label: 'Analytics', icon: <ChartIcon />, roles: ADMIN },
    ],
  },
  {
    title: 'Catalogue',
    items: [
      { to: '/admin/products', label: 'Products', icon: <TagIcon />, roles: ADMIN },
      { to: '/admin/categories', label: 'Categories', icon: <LayersIcon />, roles: ADMIN },
    ],
  },
  {
    title: 'Operations',
    items: [
      { to: '/admin/orders', label: 'Orders', icon: <ReceiptIcon />, roles: ADMIN },
      { to: '/admin/fulfillment', label: 'Fulfillment', icon: <TruckIcon />, roles: STAFF },
      { to: '/admin/inventory', label: 'Inventory', icon: <BoxIcon />, roles: STAFF },
      { to: '/admin/warehouses', label: 'Warehouses', icon: <BuildingIcon />, roles: STAFF },
    ],
  },
  {
    title: 'Money',
    items: [
      { to: '/admin/payments', label: 'Payments', icon: <CardIcon />, roles: ADMIN },
      { to: '/admin/refunds', label: 'Refunds', icon: <ReturnIcon />, roles: ADMIN },
    ],
  },
  {
    title: 'People',
    items: [
      { to: '/admin/customers', label: 'Customers', icon: <UsersIcon />, roles: ADMIN },
      { to: '/admin/notifications', label: 'Emails', icon: <MailIcon />, roles: ADMIN },
    ],
  },
];

function Sidebar({ onNavigate }: { onNavigate?: () => void }) {
  const { hasRole, session, signOut } = useAuth();
  const navigate = useNavigate();
  const name = session.status === 'signed-in' ? (session.account?.fullName ?? 'Staff') : '';
  const role = hasRole('ADMIN') ? 'Administrator' : 'Warehouse manager';

  return (
    <div className="flex h-full flex-col">
      <div className="flex h-16 items-center px-5">
        <Logo to="/admin" suffix="Admin" />
      </div>
      <nav aria-label="Admin" className="flex-1 space-y-6 overflow-y-auto px-3 py-4">
        {sections.map((section) => {
          const items = section.items.filter((item) => hasRole(...item.roles));
          if (items.length === 0) return null;
          return (
            <div key={section.title}>
              <p className="px-2.5 pb-1.5 text-[11px] font-semibold tracking-wider text-ink-faint uppercase">{section.title}</p>
              <ul className="space-y-0.5">
                {items.map((item) => (
                  <li key={item.to}>
                    <NavLink
                      to={item.to}
                      end={item.end}
                      onClick={onNavigate}
                      className={({ isActive }) =>
                        cx(
                          'flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-sm transition-colors',
                          isActive ? 'bg-surface font-medium text-ink shadow-card ring-1 ring-line' : 'text-ink-muted hover:bg-subtle hover:text-ink',
                        )
                      }
                    >
                      <span className="text-ink-faint">{item.icon}</span>
                      {item.label}
                    </NavLink>
                  </li>
                ))}
              </ul>
            </div>
          );
        })}
      </nav>
      <div className="border-t border-line p-3">
        <Link to="/" className="flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-sm text-ink-muted hover:bg-subtle hover:text-ink">
          <StoreIcon className="text-ink-faint" /> View storefront
        </Link>
        <div className="mt-2 flex items-center gap-2.5 px-2.5 py-1.5">
          <span className="grid size-7 shrink-0 place-items-center rounded-full bg-accent-soft text-xs font-semibold text-accent">
            {name.charAt(0).toUpperCase()}
          </span>
          <div className="min-w-0 flex-1">
            <p className="truncate text-[13px] font-medium text-ink">{name}</p>
            <p className="truncate text-[11px] text-ink-muted">{role}</p>
          </div>
          <button
            type="button"
            aria-label="Sign out"
            title="Sign out"
            onClick={async () => {
              await signOut();
              navigate('/');
            }}
            className="grid size-7 place-items-center rounded-md text-ink-faint hover:bg-subtle hover:text-ink"
          >
            <LogoutIcon />
          </button>
        </div>
      </div>
    </div>
  );
}

export function AdminLayout() {
  const location = useLocation();
  // The drawer stays open only on the page where it was opened, so navigating closes it.
  const [openOn, setOpenOn] = useState<string | null>(null);
  const open = openOn === location.pathname;
  const setOpen = (value: boolean) => setOpenOn(value ? location.pathname : null);

  return (
    <div className="min-h-dvh lg:grid lg:grid-cols-[240px_1fr]">
      <aside className="hidden border-r border-line bg-canvas lg:sticky lg:top-0 lg:block lg:h-dvh">
        <Sidebar />
      </aside>

      {open && (
        <div className="fixed inset-0 z-40 lg:hidden" role="dialog" aria-modal="true" aria-label="Navigation">
          <div className="absolute inset-0 bg-black/30" onClick={() => setOpen(false)} />
          <div className="animate-enter absolute inset-y-0 left-0 w-64 border-r border-line bg-canvas">
            <button
              type="button"
              onClick={() => setOpen(false)}
              aria-label="Close navigation"
              className="absolute top-4 right-3 grid size-8 place-items-center rounded-md text-ink-muted hover:bg-subtle"
            >
              <XIcon />
            </button>
            <Sidebar onNavigate={() => setOpen(false)} />
          </div>
        </div>
      )}

      <div className="min-w-0">
        <header className="sticky top-0 z-20 flex h-14 items-center gap-3 border-b border-line bg-canvas/85 px-4 backdrop-blur-md sm:px-8">
          <button
            type="button"
            onClick={() => setOpen(true)}
            aria-label="Open navigation"
            className="grid size-9 place-items-center rounded-lg text-ink-muted hover:bg-subtle lg:hidden"
          >
            <MenuIcon />
          </button>
          <div className="ml-auto flex items-center gap-1">
            <ThemeToggle />
          </div>
        </header>
        <main id="main" className="mx-auto max-w-[1280px] px-4 py-8 sm:px-8">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
