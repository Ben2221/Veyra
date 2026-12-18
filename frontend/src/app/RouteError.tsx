import { isRouteErrorResponse, useRouteError } from 'react-router';
import { ButtonLink } from '../components/ui';

/** Shown when a page fails to render or its code fails to load, for example after a new release. */
export function RouteError() {
  const error = useRouteError();
  const notFound = isRouteErrorResponse(error) && error.status === 404;
  return (
    <main className="mx-auto max-w-md px-6 py-24 text-center">
      <p className="font-mono text-sm text-ink-faint">{notFound ? '404' : 'Error'}</p>
      <h1 className="mt-2 text-xl font-semibold text-ink">
        {notFound ? 'This page does not exist' : 'This page could not be shown'}
      </h1>
      <p className="mt-2 text-sm text-ink-muted">
        {notFound ? 'Check the address, or start again from the shop.' : 'Reload the page. If it happens again, try later.'}
      </p>
      <div className="mt-6 flex justify-center gap-2">
        <ButtonLink to="/" variant="primary">
          Go to the shop
        </ButtonLink>
      </div>
    </main>
  );
}
