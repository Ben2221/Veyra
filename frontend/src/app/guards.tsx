import { Navigate, Outlet, useLocation } from 'react-router';
import type { Role } from '../lib/api/types';
import { useAuth } from '../lib/auth';
import { ButtonLink, Spinner } from '../components/ui';

function SessionLoading() {
  return (
    <div role="status" className="grid min-h-[50vh] place-items-center text-ink-muted">
      <Spinner className="size-5" />
      <span className="sr-only">Restoring your session…</span>
    </div>
  );
}

/** Sends visitors to sign in, and back here afterwards. */
export function RequireAuth() {
  const { session } = useAuth();
  const location = useLocation();
  if (session.status === 'loading') return <SessionLoading />;
  if (session.status === 'anonymous') {
    const next = encodeURIComponent(location.pathname + location.search);
    return <Navigate to={`/sign-in?next=${next}`} replace />;
  }
  return <Outlet />;
}

/**
 * Hides the admin area from other roles. The gateway and each service check the role again, so
 * this only spares people pages they could not use.
 */
export function RequireRole({ roles }: { roles: Role[] }) {
  const { session, hasRole } = useAuth();
  const location = useLocation();
  if (session.status === 'loading') return <SessionLoading />;
  if (session.status === 'anonymous') {
    return <Navigate to={`/sign-in?next=${encodeURIComponent(location.pathname)}`} replace />;
  }
  if (!hasRole(...roles)) {
    return (
      <div className="mx-auto max-w-md px-6 py-24 text-center">
        <h1 className="text-xl font-semibold text-ink">This area is for staff</h1>
        <p className="mt-2 text-sm text-ink-muted">Your account does not have a role that can open it.</p>
        <ButtonLink to="/" className="mt-6">
          Back to the shop
        </ButtonLink>
      </div>
    );
  }
  return <Outlet />;
}
