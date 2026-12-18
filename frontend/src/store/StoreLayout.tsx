import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, NavLink, Outlet, ScrollRestoration, useLocation, useNavigate, useSearchParams } from 'react-router';
import { Logo, ThemeToggle } from '../components/brand';
import { BagIcon, LogoutIcon, ReceiptIcon, SearchIcon, UserIcon, GridIcon } from '../components/icons';
import { cx } from '../components/ui';
import { useAuth } from '../lib/auth';
import { cartCount, useCart } from './cart';
import { useCategories } from './catalog';

function SearchBox() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const location = useLocation();
  // The layout gives this box a new key when the page changes, which clears it after a search.
  const [text, setText] = useState(location.pathname === '/search' ? (params.get('q') ?? '') : '');

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const q = text.trim();
    if (q) navigate(`/search?q=${encodeURIComponent(q)}`);
  };

  return (
    <form role="search" onSubmit={submit} className="relative w-full max-w-sm">
      <SearchIcon className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-ink-faint" />
      <input
        type="search"
        value={text}
        onChange={(event) => setText(event.target.value)}
        placeholder="Search products"
        aria-label="Search products"
        maxLength={200}
        className="h-9 w-full rounded-lg border border-line bg-subtle pr-3 pl-9 text-sm text-ink placeholder:text-ink-faint focus:border-accent focus:bg-surface focus:ring-2 focus:ring-accent/20 focus:outline-none"
      />
    </form>
  );
}

function AccountMenu() {
  const { session, signOut, hasRole } = useAuth();
  const ref = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();
  const location = useLocation();
  // Open only on the page where it was opened, so following a link closes it.
  const [openOn, setOpenOn] = useState<string | null>(null);
  const open = openOn === location.pathname;
  const setOpen = (value: boolean | ((current: boolean) => boolean)) =>
    setOpenOn((current) => {
      const next = typeof value === 'function' ? value(current === location.pathname) : value;
      return next ? location.pathname : null;
    });
  useEffect(() => {
    if (!open) return;
    const close = (event: MouseEvent | KeyboardEvent) => {
      if (event instanceof KeyboardEvent ? event.key === 'Escape' : !ref.current?.contains(event.target as Node)) {
        setOpenOn(null);
      }
    };
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', close);
    return () => {
      document.removeEventListener('mousedown', close);
      document.removeEventListener('keydown', close);
    };
  }, [open]);

  if (session.status !== 'signed-in') {
    return (
      <Link
        to={session.status === 'loading' ? '#' : `/sign-in?next=${encodeURIComponent(location.pathname + location.search)}`}
        className="inline-flex h-9 items-center rounded-lg px-3 text-sm font-medium text-ink-muted hover:bg-subtle hover:text-ink"
      >
        Sign in
      </Link>
    );
  }

  const name = session.account?.fullName ?? 'Account';
  const itemClass = 'flex w-full items-center gap-2.5 rounded-md px-2.5 py-2 text-sm text-ink hover:bg-subtle';
  return (
    <div ref={ref} className="relative">
      <button
        type="button"
        onClick={() => setOpen((value) => !value)}
        aria-expanded={open}
        aria-haspopup="menu"
        className="inline-flex h-9 items-center gap-2 rounded-lg px-2.5 text-sm font-medium text-ink-muted hover:bg-subtle hover:text-ink"
      >
        <span className="grid size-6 place-items-center rounded-full bg-accent-soft text-xs font-semibold text-accent">
          {name.charAt(0).toUpperCase()}
        </span>
        <span className="hidden max-w-32 truncate sm:inline">{name.split(' ')[0]}</span>
      </button>
      {open && (
        <div
          role="menu"
          className="animate-enter absolute right-0 z-30 mt-2 w-60 rounded-xl border border-line bg-surface p-1.5 shadow-lg"
        >
          <div className="border-b border-line px-2.5 pt-1.5 pb-2.5">
            <p className="truncate text-sm font-medium text-ink">{name}</p>
            {session.account && <p className="truncate text-xs text-ink-muted">{session.account.email}</p>}
          </div>
          <div className="pt-1.5">
            <Link role="menuitem" to="/account/orders" className={itemClass}>
              <ReceiptIcon className="text-ink-muted" /> Orders
            </Link>
            <Link role="menuitem" to="/account" className={itemClass}>
              <UserIcon className="text-ink-muted" /> Profile
            </Link>
            {hasRole('ADMIN', 'WAREHOUSE_MANAGER') && (
              <Link role="menuitem" to="/admin" className={itemClass}>
                <GridIcon className="text-ink-muted" /> Admin
              </Link>
            )}
            <button
              role="menuitem"
              type="button"
              className={itemClass}
              onClick={async () => {
                await signOut();
                navigate('/');
              }}
            >
              <LogoutIcon className="text-ink-muted" /> Sign out
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

function CartLink() {
  const { data } = useCart();
  const count = cartCount(data);
  return (
    <Link
      to="/cart"
      className="relative grid size-9 place-items-center rounded-lg text-ink-muted hover:bg-subtle hover:text-ink"
      aria-label={count ? `Cart, ${count} ${count === 1 ? 'item' : 'items'}` : 'Cart'}
    >
      <BagIcon width={18} height={18} />
      {count > 0 && (
        <span className="absolute -top-0.5 -right-0.5 grid min-w-4.5 place-items-center rounded-full bg-accent px-1 text-[10px] leading-4.5 font-semibold text-on-accent tabular">
          {count > 99 ? '99+' : count}
        </span>
      )}
    </Link>
  );
}

export function StoreLayout() {
  const categories = useCategories();
  const location = useLocation();
  const searchKey = location.pathname === '/search' ? 'search' : location.pathname;
  const activeCategory = location.pathname === '/products' ? new URLSearchParams(location.search).get('category') : null;
  const navClass = ({ isActive }: { isActive: boolean }) =>
    cx('text-sm transition-colors', isActive ? 'text-ink font-medium' : 'text-ink-muted hover:text-ink');
  return (
    <div className="flex min-h-dvh flex-col">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-surface focus:px-3 focus:py-2">
        Skip to content
      </a>
      <header className="sticky top-0 z-20 border-b border-line bg-canvas/85 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-7xl items-center gap-6 px-4 sm:px-6">
          <Logo />
          <nav aria-label="Shop" className="hidden items-center gap-5 md:flex">
            <NavLink to="/products" end className={() => navClass({ isActive: location.pathname === '/products' && !activeCategory })}>
              Shop all
            </NavLink>
            {categories.data?.slice(0, 4).map((category) => (
              <Link
                key={category.id}
                to={`/products?category=${category.slug}`}
                className={navClass({ isActive: activeCategory === category.slug })}
              >
                {category.name}
              </Link>
            ))}
          </nav>
          <div className="ml-auto flex flex-1 items-center justify-end gap-1.5">
            <div className="hidden flex-1 justify-end sm:flex">
              <SearchBox key={searchKey} />
            </div>
            <ThemeToggle />
            <CartLink />
            <AccountMenu />
          </div>
        </div>
        <div className="border-t border-line px-4 py-2 sm:hidden">
          <SearchBox key={searchKey} />
        </div>
      </header>
      <main id="main" className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-line">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-4 px-4 py-8 text-[13px] text-ink-muted sm:px-6">
          <div className="flex items-center gap-3">
            <Logo />
            <span>Everyday goods, carefully made.</span>
          </div>
          <nav aria-label="Footer" className="flex gap-5">
            <Link to="/products" className="hover:text-ink">
              Shop
            </Link>
            <Link to="/account/orders" className="hover:text-ink">
              Orders
            </Link>
            <Link to="/account" className="hover:text-ink">
              Account
            </Link>
          </nav>
        </div>
      </footer>
      <ScrollRestoration />
    </div>
  );
}
